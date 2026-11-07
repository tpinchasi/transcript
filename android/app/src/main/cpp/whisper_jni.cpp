// JNI bridge to whisper.cpp for WhisperLib.kt.
//
// nativeTranscribe() returns its result as UTF-8 JSON *bytes*, not a Java
// string: a whisper token can hold half of a multi-byte (e.g. Hebrew)
// character, and handing invalid UTF-8 to NewStringUTF aborts the app.
// Kotlin decodes the bytes leniently instead. Token texts aren't sent at
// all — only their timings and whether they start a new word, which is
// what speaker assignment needs (same as -ojf on the desktop).

#include <jni.h>
#include <stdexcept>
#include <android/asset_manager_jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <numeric>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "whisper.h"

#include "aac_growing.h"

#define LOG_TAG "whisperjni"

namespace {

struct Context {
    whisper_context *ctx;
    std::atomic<bool> cancel{false};
};

struct Progress {
    JNIEnv *env;
    jobject listener;
    jmethodID method;
};

void append_escaped(std::string &out, const char *s) {
    for (; *s; ++s) {
        const auto c = static_cast<unsigned char>(*s);
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof buf, "\\u%04x", c);
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
        }
    }
}

// `npu`: the encoder on the Snapdragon NPU (when the phone has one: see
// nativeNpu), with flash attention, which its backend runs; the decoder
// stays on the CPU (patches/whisper-npu.patch). Otherwise the CPU only.
whisper_context_params context_params(bool npu) {
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = npu;
    cparams.flash_attn = npu;
    return cparams;
}

jfloatArray to_java(JNIEnv *env, const float *data, size_t n) {
    jfloatArray a = env->NewFloatArray(jsize(n));
    if (a && n) env->SetFloatArrayRegion(a, 0, jsize(n), data);
    return a;
}

class Resampler {
public:
    Resampler(int in_rate, int out_rate) {
        const int g = std::gcd(in_rate, out_rate);
        up_ = out_rate / g;
        down_ = in_rate / g;
        const double cutoff = 0.95 * std::min(1.0, double(out_rate) / in_rate);  // of input Nyquist
        half_ = int(8 / cutoff) + 1;  // taps each side
        taps_ = 2 * half_;
        table_.resize(up_ * taps_);  // [phase][tap]
        for (int64_t p = 0; p < up_; ++p) {
            const double frac = double(p) / up_;
            for (int k = 0; k < taps_; ++k) {
                const double d = frac - (k - half_ + 1);
                const double x = M_PI * cutoff * d;
                const double sinc = d == 0 ? 1.0 : std::sin(x) / x;
                const double window = 0.5 + 0.5 * std::cos(M_PI * d / half_);
                table_[p * taps_ + k] = float(cutoff * sinc * window);
            }
        }
    }

    std::vector<float> process(const float *x, size_t n, bool last) {
        buf_.insert(buf_.end(), x, x + n);
        const int64_t end = buf_start_ + int64_t(buf_.size());  // input seen so far
        const int64_t n_out_total = end * up_ / down_;
        std::vector<float> out;
        for (;; ++next_) {
            const int64_t pos = next_ * down_;
            const int64_t start = pos / up_ - half_ + 1;
            // Wait for all the input this output needs, except at the end.
            if (last ? next_ >= n_out_total : start + taps_ > end) break;
            const float *h = &table_[(pos % up_) * taps_];
            float acc = 0;
            for (int k = 0; k < taps_; ++k) {
                const int64_t j = start + k;
                if (j >= 0 && j < end) acc += buf_[j - buf_start_] * h[k];
            }
            out.push_back(acc);
        }
        // Drop the input that no later output needs.
        const int64_t keep = std::clamp<int64_t>(next_ * down_ / up_ - half_ + 1, buf_start_, end);
        buf_.erase(buf_.begin(), buf_.begin() + (keep - buf_start_));
        buf_start_ = keep;
        return out;
    }

private:
    int64_t up_, down_;
    int half_, taps_;
    std::vector<float> table_;
    std::vector<float> buf_;  // input from buf_start_ on
    int64_t buf_start_ = 0;
    int64_t next_ = 0;  // index of the next output sample
};

}  // namespace

extern "C" {

// Loads ggml's CPU backend — the build best matching this phone's chip —
// from the app's native library folder. Call once, before anything else.
JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeLoadBackends(JNIEnv *env, jclass, jstring dir) {
    whisper_log_set([](ggml_log_level level, const char *text, void *) {
        __android_log_write(level >= GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, LOG_TAG, text);
    }, nullptr);
    const char *d = env->GetStringUTFChars(dir, nullptr);
    ggml_backend_load_all_from_path(d);
    env->ReleaseStringUTFChars(dir, d);
}

// Loads the Snapdragon NPU's backend (libwhisper-npu.so, built with the NPU
// kit) from the same folder, once; true if the NPU is then there to use
// (nativeNpu). Not part of nativeLoadBackends: only where it's to be used.
JNIEXPORT jboolean JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeLoadNpu(JNIEnv *env, jclass, jstring dir) {
    static std::atomic<bool> loaded{false};
    if (!loaded.exchange(true)) {
        const char *d = env->GetStringUTFChars(dir, nullptr);
        // Read as it loads: where the NPU finds its side of it
        // (libwhisper-htp-v*.so, in the same folder), and how hard it works.
        setenv("ADSP_LIBRARY_PATH", d, 0);
        setenv("GGML_HEXAGON_POWER_MODE", "balanced", 0);
        const std::string path = std::string(d) + "/libwhisper-npu.so";
        env->ReleaseStringUTFChars(dir, d);
        if (!ggml_backend_load(path.c_str())) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "no NPU backend (%s)", path.c_str());
    }
    return ggml_backend_dev_by_name("HTP0") ? JNI_TRUE : JNI_FALSE;
}

// The NPU's name ("HTP0") if its backend loaded (nativeLoadBackends) and the
// phone lets the app use it; null if not.
JNIEXPORT jstring JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeNpu(JNIEnv *env, jclass) {
    ggml_backend_dev_t dev = ggml_backend_dev_by_name("HTP0");
    return dev ? env->NewStringUTF(ggml_backend_dev_name(dev)) : nullptr;
}

JNIEXPORT jlong JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeInit(JNIEnv *env, jclass, jstring path, jboolean npu) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context *ctx = whisper_init_from_file_with_params(p, context_params(npu));
    env->ReleaseStringUTFChars(path, p);
    if (!ctx) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "failed to load model");
        return 0;
    }
    return reinterpret_cast<jlong>(new Context{ctx});
}

// Loads a model bundled in the APK's assets, streaming it straight from the
// APK so it isn't stored on the phone twice.
JNIEXPORT jlong JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeInitFromAsset(
        JNIEnv *env, jclass, jobject asset_manager, jstring path, jboolean npu) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    AAsset *asset = AAssetManager_open(AAssetManager_fromJava(env, asset_manager), p, AASSET_MODE_STREAMING);
    env->ReleaseStringUTFChars(path, p);
    if (!asset) return 0;
    whisper_model_loader loader{};
    loader.context = asset;
    loader.read = [](void *ctx, void *out, size_t n) -> size_t {
        const int r = AAsset_read(static_cast<AAsset *>(ctx), out, n);
        return r > 0 ? size_t(r) : 0;
    };
    loader.eof = [](void *ctx) { return AAsset_getRemainingLength64(static_cast<AAsset *>(ctx)) <= 0; };
    loader.close = [](void *ctx) { AAsset_close(static_cast<AAsset *>(ctx)); };  // called by whisper
    whisper_context *ctx = whisper_init_with_params(&loader, context_params(npu));
    if (!ctx) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "failed to load bundled model");
        return 0;
    }
    return reinterpret_cast<jlong>(new Context{ctx});
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeFree(JNIEnv *, jclass, jlong handle) {
    auto *c = reinterpret_cast<Context *>(handle);
    whisper_free(c->ctx);
    delete c;
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeCancel(JNIEnv *, jclass, jlong handle) {
    reinterpret_cast<Context *>(handle)->cancel = true;
}

// Polyphase windowed-sinc resampler: low-passes before decimating, so 48kHz
// call audio doesn't alias when brought down to 16kHz. Streams: audio goes
// in a block at a time and it keeps only the input still needed, so a long
// call never has to be in memory at once. In C++ because it's ~250M
// multiply-adds for a 5-minute call.
JNIEXPORT jlong JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeResamplerOpen(JNIEnv *, jclass, jint in_rate, jint out_rate) {
    return reinterpret_cast<jlong>(new Resampler(in_rate, out_rate));
}

// Returns the output for the input so far (all of it if `last`).
JNIEXPORT jfloatArray JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeResample(
        JNIEnv *env, jclass, jlong handle, jfloatArray input, jboolean last) {
    const jsize n = env->GetArrayLength(input);
    jfloat *x = env->GetFloatArrayElements(input, nullptr);
    const std::vector<float> out = reinterpret_cast<Resampler *>(handle)->process(x, n, last);
    env->ReleaseFloatArrayElements(input, x, JNI_ABORT);
    return to_java(env, out.data(), out.size());
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeResamplerFree(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Resampler *>(handle);
}

// Decoding of a call recording that's still being written (aac_growing.c).
// asc: the AAC AudioSpecificConfig (the recorder's fixed settings, read from
// an earlier finished recording).
JNIEXPORT jlong JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeGrowingOpen(JNIEnv *env, jclass, jbyteArray jasc) {
    std::vector<uint8_t> asc(env->GetArrayLength(jasc));
    env->GetByteArrayRegion(jasc, 0, jsize(asc.size()), reinterpret_cast<jbyte *>(asc.data()));
    return reinterpret_cast<jlong>(growing_aac_open(asc.data(), int(asc.size())));
}

// Mono float PCM, at the stream's sample rate, of the audio written since
// the last call; null if the file can't be opened.
JNIEXPORT jfloatArray JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeGrowingDecode(
        JNIEnv *env, jclass, jlong handle, jstring jpath, jboolean final) {
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    float *samples = nullptr;
    int64_t n = 0;
    const int rc = growing_aac_decode(reinterpret_cast<GrowingAac *>(handle), path, final, &samples, &n);
    env->ReleaseStringUTFChars(jpath, path);
    if (rc != 0) return nullptr;
    jfloatArray result = to_java(env, samples, size_t(n));
    free(samples);
    return result;
}

JNIEXPORT jlong JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeGrowingOffset(JNIEnv *, jclass, jlong handle) {
    return growing_aac_offset(reinterpret_cast<GrowingAac *>(handle));
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeGrowingResumeAt(JNIEnv *, jclass, jlong handle, jlong offset) {
    growing_aac_resume_at(reinterpret_cast<GrowingAac *>(handle), offset);
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeGrowingFree(JNIEnv *, jclass, jlong handle) {
    growing_aac_free(reinterpret_cast<GrowingAac *>(handle));
}

JNIEXPORT jstring JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeSystemInfo(JNIEnv *env, jclass) {
    return env->NewStringUTF(whisper_print_system_info());
}

// A step the engine threw on, as EngineFailure (the llama module's; a plain
// RuntimeException in an app without it).
static void throw_failure(JNIEnv *env, const char *what) {
    jclass cls = env->FindClass("io/github/tpinchasi/calltranscripts/llama/EngineFailure");
    if (!cls) {
        env->ExceptionClear();
        cls = env->FindClass("java/lang/RuntimeException");
    }
    env->ThrowNew(cls, what);
}

// Returns JSON: [{"t0":ms,"t1":ms,"text":"...","tokens":[[t0ms,t1ms,startsWord],...]}, ...]
// or null on failure/cancel. `audio_ctx`: the encoder's window, 50 per
// second of audio; 0 is the whole 30 seconds whisper always takes.
static jbyteArray transcribe(
        JNIEnv *env, jlong handle, jfloatArray samples, jstring language,
        jint threads, jint beam_size, jint audio_ctx, jobject listener) {
    auto *c = reinterpret_cast<Context *>(handle);
    c->cancel = false;

    whisper_full_params params = whisper_full_default_params(
            beam_size > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
    if (beam_size > 1) params.beam_search.beam_size = beam_size;
    params.n_threads = threads;
    if (audio_ctx > 0) params.audio_ctx = audio_ctx;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.translate = false;
    params.token_timestamps = true;
    params.entropy_thold = 2.4f;  // same as the desktop app

    std::string lang = "auto";
    if (language) {
        const char *l = env->GetStringUTFChars(language, nullptr);
        lang = l;
        env->ReleaseStringUTFChars(language, l);
    }
    params.language = lang.c_str();

    Progress progress{env, listener, nullptr};
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        progress.method = env->GetMethodID(cls, "onProgress", "(I)V");
    }
    // whisper_full calls this on the calling thread, so `env` is valid.
    params.progress_callback = [](whisper_context *, whisper_state *, int pct, void *ud) {
        auto *p = static_cast<Progress *>(ud);
        if (p->method) p->env->CallVoidMethod(p->listener, p->method, pct);
    };
    params.progress_callback_user_data = &progress;
    params.abort_callback = [](void *ud) {
        return static_cast<Context *>(ud)->cancel.load();
    };
    params.abort_callback_user_data = c;

    const jsize n = env->GetArrayLength(samples);
    jfloat *data = env->GetFloatArrayElements(samples, nullptr);
    int rc;
    try {
        rc = whisper_full(c->ctx, params, data, n);
    } catch (const std::exception &e) {
        // The NPU's backend throws where the NPU couldn't take a step
        // ("ggml-hex: fastrpc_mmap failed", an S25 Ultra, 7.11.2026):
        // passed on, not the app stopped; the caller opens the model again.
        env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);
        throw_failure(env, e.what());
        return nullptr;
    }
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);
    if (rc != 0 || c->cancel) return nullptr;

    const whisper_token eot = whisper_token_eot(c->ctx);
    std::string out = "[";
    const int n_segments = whisper_full_n_segments(c->ctx);
    for (int i = 0; i < n_segments; ++i) {
        if (i) out += ',';
        out += "{\"t0\":" + std::to_string(whisper_full_get_segment_t0(c->ctx, i) * 10);
        out += ",\"t1\":" + std::to_string(whisper_full_get_segment_t1(c->ctx, i) * 10);
        out += ",\"text\":\"";
        append_escaped(out, whisper_full_get_segment_text(c->ctx, i));
        out += "\",\"tokens\":[";
        bool first = true;
        const int n_tokens = whisper_full_n_tokens(c->ctx, i);
        for (int j = 0; j < n_tokens; ++j) {
            const whisper_token_data td = whisper_full_get_token_data(c->ctx, i, j);
            if (td.id >= eot) continue;  // special and timestamp tokens
            const char *text = whisper_full_get_token_text(c->ctx, i, j);
            if (!first) out += ',';
            first = false;
            out += '[' + std::to_string(td.t0 * 10) + ',' + std::to_string(td.t1 * 10) + ',' +
                   (text[0] == ' ' ? '1' : '0') + ']';
        }
        out += "]}";
    }
    out += ']';

    jbyteArray result = env->NewByteArray(static_cast<jsize>(out.size()));
    env->SetByteArrayRegion(result, 0, static_cast<jsize>(out.size()),
                            reinterpret_cast<const jbyte *>(out.data()));
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeTranscribe(
        JNIEnv *env, jclass, jlong handle, jfloatArray samples, jstring language,
        jint threads, jint beam_size, jobject listener) {
    return transcribe(env, handle, samples, language, threads, beam_size, 0, listener);
}

// A short recording (a voice reminder): the encoder only over `audio_ctx`,
// not the whole 30 seconds. On a phone, 2.4–3.6x faster for 2–10 seconds.
JNIEXPORT jbyteArray JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeTranscribeWindow(
        JNIEnv *env, jclass, jlong handle, jfloatArray samples, jstring language,
        jint threads, jint beam_size, jint audio_ctx, jobject listener) {
    return transcribe(env, handle, samples, language, threads, beam_size, audio_ctx, listener);
}

}  // extern "C"
