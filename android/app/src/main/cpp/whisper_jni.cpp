// JNI bridge to whisper.cpp for WhisperLib.kt.
//
// nativeTranscribe() returns its result as UTF-8 JSON *bytes*, not a Java
// string: a whisper token can hold half of a multi-byte (e.g. Hebrew)
// character, and handing invalid UTF-8 to NewStringUTF aborts the app.
// Kotlin decodes the bytes leniently instead. Token texts aren't sent at
// all — only their timings and whether they start a new word, which is
// what speaker assignment needs (same as -ojf on the desktop).

#include <jni.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <numeric>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "whisper.h"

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

whisper_context_params context_params() {
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;  // CPU only (see CMakeLists.txt)
    return cparams;
}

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

JNIEXPORT jlong JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeInit(JNIEnv *env, jclass, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context *ctx = whisper_init_from_file_with_params(p, context_params());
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
        JNIEnv *env, jclass, jobject asset_manager, jstring path) {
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
    whisper_context *ctx = whisper_init_with_params(&loader, context_params());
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
// call audio doesn't alias when brought down to 16kHz. In C++ because it's
// ~250M multiply-adds for a 5-minute call.
JNIEXPORT jfloatArray JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeResample(
        JNIEnv *env, jclass, jfloatArray input, jint in_rate, jint out_rate) {
    const jsize n_in = env->GetArrayLength(input);
    const int g = std::gcd(in_rate, out_rate);
    const long up = out_rate / g, down = in_rate / g;
    const double cutoff = 0.95 * std::min(1.0, double(out_rate) / in_rate);  // of input Nyquist
    const int half = int(8 / cutoff) + 1;  // taps each side
    const int taps = 2 * half;
    std::vector<float> table(up * taps);  // [phase][tap]
    for (long p = 0; p < up; ++p) {
        const double frac = double(p) / up;
        for (int k = 0; k < taps; ++k) {
            const double d = frac - (k - half + 1);
            const double x = M_PI * cutoff * d;
            const double sinc = d == 0 ? 1.0 : std::sin(x) / x;
            const double window = 0.5 + 0.5 * std::cos(M_PI * d / half);
            table[p * taps + k] = float(cutoff * sinc * window);
        }
    }
    const long n_out = long(n_in) * up / down;
    std::vector<float> out(n_out);
    jfloat *x = env->GetFloatArrayElements(input, nullptr);
    for (long i = 0; i < n_out; ++i) {
        const long pos = i * down;
        const long start = pos / up - half + 1;
        const float *h = &table[(pos % up) * taps];
        float acc = 0;
        for (int k = 0; k < taps; ++k) {
            const long j = start + k;
            if (j >= 0 && j < n_in) acc += x[j] * h[k];
        }
        out[i] = acc;
    }
    env->ReleaseFloatArrayElements(input, x, JNI_ABORT);
    jfloatArray result = env->NewFloatArray(jsize(n_out));
    env->SetFloatArrayRegion(result, 0, jsize(n_out), out.data());
    return result;
}

JNIEXPORT jstring JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeSystemInfo(JNIEnv *env, jclass) {
    return env->NewStringUTF(whisper_print_system_info());
}

// Returns JSON: [{"t0":ms,"t1":ms,"text":"...","tokens":[[t0ms,t1ms,startsWord],...]}, ...]
// or null on failure/cancel.
JNIEXPORT jbyteArray JNICALL
Java_io_github_tpinchasi_calltranscripts_WhisperLib_nativeTranscribe(
        JNIEnv *env, jclass, jlong handle, jfloatArray samples, jstring language,
        jint threads, jint beam_size, jobject listener) {
    auto *c = reinterpret_cast<Context *>(handle);
    c->cancel = false;

    whisper_full_params params = whisper_full_default_params(
            beam_size > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
    if (beam_size > 1) params.beam_search.beam_size = beam_size;
    params.n_threads = threads;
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
    const int rc = whisper_full(c->ctx, params, data, n);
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

}  // extern "C"
