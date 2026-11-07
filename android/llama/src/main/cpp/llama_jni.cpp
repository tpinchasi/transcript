// JNI bridge to llama.cpp for LlamaLib.kt: load a chat model, count
// tokens, and run one system+user turn — of text, or of text and a picture
// (with the model's vision part, mtmd, loaded too).
//
// Text crosses the boundary as UTF-8 byte arrays rather than Java strings:
// JNI's "modified UTF-8" mangles characters outside the BMP (e.g. emoji),
// and a half-generated multi-byte character would abort NewStringUTF.
//
// Prompt formatting and reply parsing go through llama.cpp's `common`
// chat-template code, the same path llama-server uses, so the model sees
// exactly the format it was trained on.

#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdlib>
#include <functional>
#include <map>
#include <mutex>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "ggml-backend.h"
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#include "chat_tools.h"
#include "llama_core.h"

#define LOG_TAG "llamajni"

using namespace llamajni;

namespace {

std::string to_string(JNIEnv *env, jbyteArray bytes) {
    const jsize n = env->GetArrayLength(bytes);
    std::string s(n, '\0');
    env->GetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte *>(s.data()));
    return s;
}

jbyteArray to_bytes(JNIEnv *env, const std::string &s) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(s.size()));
    env->SetByteArrayRegion(out, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
    return out;
}

void throw_java(JNIEnv *env, const std::string &message) {
    env->ThrowNew(env->FindClass("java/lang/RuntimeException"), message.c_str());
}

// A step the engine threw on, as EngineFailure: the NPU's backend throws
// where the NPU can't take a step ("ggml-hex: fastrpc_mmap failed", an S25
// Ultra, 7.11.2026), and uncaught it stopped the app. The caller loads the
// model again (SummaryModel.reload).
template <typename T, typename F>
T guarded(JNIEnv *env, T failed, F step) {
    try {
        return step();
    } catch (const std::exception &e) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "a step failed: %s", e.what());
        env->ThrowNew(env->FindClass("io/github/tpinchasi/calltranscripts/llama/EngineFailure"), e.what());
    } catch (...) {
        __android_log_write(ANDROID_LOG_ERROR, LOG_TAG, "a step failed");
        env->ThrowNew(env->FindClass("io/github/tpinchasi/calltranscripts/llama/EngineFailure"), "the engine failed");
    }
    return failed;
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeInit(JNIEnv *, jclass) {
    llama_log_set([](ggml_log_level level, const char *text, void *) {
        if (level >= GGML_LOG_LEVEL_WARN) __android_log_write(ANDROID_LOG_WARN, LOG_TAG, text);
    }, nullptr);
    // Read as the NPU's backend starts (with the first use of ggml's backends):
    // where the NPU finds its side of it (libggml-htp-v*.so, packaged beside
    // this library), and how hard it works — "balanced" read as fast as
    // full power on the S25 Ultra and wrote 17% slower (4.11.2026). Already
    // set: left as it is.
    Dl_info self{};
    if (dladdr(reinterpret_cast<void *>(&Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeInit), &self) && self.dli_fname) {
        std::string dir = self.dli_fname;
        dir = dir.substr(0, dir.find_last_of('/'));
        setenv("ADSP_LIBRARY_PATH", dir.c_str(), 0);
    }
    setenv("GGML_HEXAGON_POWER_MODE", "balanced", 0);
    llama_backend_init();
}

// The NPU's name ("HTP0", a Snapdragon's Hexagon) if the phone has one this
// app may use; null if not (no NPU backend, another maker's chip, or the
// phone won't let apps reach it).
JNIEXPORT jstring JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeNpu(JNIEnv *env, jclass) {
    ggml_backend_dev_t dev = ggml_backend_dev_by_name("HTP0");
    return dev ? env->NewStringUTF(ggml_backend_dev_name(dev)) : nullptr;
}

constexpr int ALL_LAYERS = 99;  // more than any model here has: all of them

// `npu_layers`: how many of its layers go on the NPU (nativeNpu), ALL_LAYERS
// for all; 0, the CPU only (the default load mode maps the file, so the OS
// pages it in), as when there's no NPU. Some but not all (a phone short of
// memory): the rest are used from the mapped file, as nativeLoadCopying's
// beyond what it copies.
JNIEXPORT jlong JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeLoad(JNIEnv *env, jclass, jstring path, jint npu_layers) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    llama_model_params params = llama_model_default_params();
    params.n_gpu_layers = 0;
    // No devices but the CPU unless asked: by default llama.cpp takes every
    // device it finds, and the CPU path shouldn't touch the NPU.
    static ggml_backend_dev_t cpu_only[] = {nullptr};
    params.devices = cpu_only;
    ggml_backend_dev_t npu[] = {npu_layers > 0 ? ggml_backend_dev_by_name("HTP0") : nullptr, nullptr};
    const bool on_npu = npu[0] != nullptr;
    if (on_npu) {
        params.devices = npu;
        params.n_gpu_layers = npu_layers;
        if (npu_layers < ALL_LAYERS) params.use_extra_bufts = false;
    }
    llama_model *model = llama_model_load_from_file(p, params);
    env->ReleaseStringUTFChars(path, p);
    if (!model) return 0;
    auto *m = new Model{model, common_chat_templates_init(model, "")};
    m->npu = on_npu;
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, on_npu ? "loaded, %d layers on the NPU" : "loaded on the CPU", npu_layers);
    return reinterpret_cast<jlong>(m);
}

// Like nativeLoad, but only the first `copy_layers` layers' weights are
// copied into the CPU's own layout (its first extra buffer type, as a
// default load picks: KleidiAI's here); the rest are used from the mapped
// file, which Android can drop and read again rather than kill other apps.
// For phones too short of memory for the whole copy (perfect-spouse
// ROADMAP.md §8). The names are Gemma 4's matrices.
JNIEXPORT jlong JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeLoadCopying(JNIEnv *env, jclass, jstring path, jint copy_layers) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    llama_model_params params = llama_model_default_params();
    params.n_gpu_layers = 0;
    static ggml_backend_dev_t cpu_only[] = {nullptr};  // as nativeLoad's
    params.devices = cpu_only;
    params.use_extra_bufts = false;  // nothing copied but what's below

    ggml_backend_buffer_type_t copy = nullptr;
    if (ggml_backend_dev_t cpu = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU)) {
        auto get = reinterpret_cast<ggml_backend_dev_get_extra_bufts_t>(
                ggml_backend_reg_get_proc_address(ggml_backend_dev_backend_reg(cpu), "ggml_backend_dev_get_extra_bufts"));
        if (ggml_backend_buffer_type_t *bufts = get ? get(cpu) : nullptr) copy = bufts[0];
    }
    std::string pattern;
    std::vector<llama_model_tensor_buft_override> overrides;
    if (copy && copy_layers > 0) {
        std::string layers;
        for (int i = 0; i < copy_layers; i++) layers += (i ? "|" : "") + std::to_string(i);
        pattern = "^blk\\.(" + layers + ")\\.(attn_(q|k|v|output)|ffn_(gate|up|down)|inp_gate|proj)\\.weight$";
        overrides.push_back({pattern.c_str(), copy});
        overrides.push_back({nullptr, nullptr});
        params.tensor_buft_overrides = overrides.data();
    }
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "loading with %d layers copied (%s)",
                        copy ? std::max(0, static_cast<int>(copy_layers)) : 0, copy ? ggml_backend_buft_name(copy) : "nothing to copy into");
    llama_model *model = llama_model_load_from_file(p, params);
    env->ReleaseStringUTFChars(path, p);
    if (!model) return 0;
    auto *m = new Model{model, common_chat_templates_init(model, "")};
    return reinterpret_cast<jlong>(m);
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeFree(JNIEnv *, jclass, jlong handle) {
    auto *m = reinterpret_cast<Model *>(handle);
    drop_kept(m);
    if (m->vision) mtmd_free(m->vision);
    m->templates.reset();
    llama_model_free(m->model);
    delete m;
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeCancel(JNIEnv *, jclass, jlong handle) {
    reinterpret_cast<Model *>(handle)->cancel = true;
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeSetHebrewOnly(JNIEnv *, jclass, jlong handle, jboolean on) {
    reinterpret_cast<Model *>(handle)->hebrew_only = on;
}

JNIEXPORT jint JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeCountTokens(
        JNIEnv *env, jclass, jlong handle, jbyteArray text) {
    auto *m = reinterpret_cast<Model *>(handle);
    return static_cast<jint>(common_tokenize(llama_model_get_vocab(m->model), to_string(env, text), false, true).size());
}

// A turn of text (rgb == nullptr) or of text and a picture (`user` holds
// the media marker where the picture goes); see chat_text. Returns the
// reply as UTF-8 bytes, or null if cancelled.
static jbyteArray chat(JNIEnv *env, Model *m, jbyteArray system, jbyteArray user,
                       int nx, int ny, jbyteArray rgb,
                       jint max_tokens, jint n_ctx, jint threads, jfloat temperature, jobject listener) {
    jmethodID on_progress = nullptr;
    if (listener) on_progress = env->GetMethodID(env->GetObjectClass(listener), "onProgress", "(III)V");
    std::function<void(int, int, int)> progress = [&](int phase, int done, int total) {
        if (on_progress) env->CallVoidMethod(listener, on_progress, phase, done, total);
    };
    std::string out, error;
    if (!rgb) {
        if (chat_text(m, to_string(env, system), to_string(env, user), max_tokens, n_ctx, threads, temperature, progress, &out, &error)) {
            return to_bytes(env, out);
        }
        if (!error.empty()) throw_java(env, error);
        return nullptr;
    }

    // Text and a picture: mtmd encodes the picture, then decodes. In a context of its own.
    m->cancel = false;
    common_chat_params chat;
    if (!templated(m, to_string(env, system), to_string(env, user), &chat, &error)) {
        throw_java(env, error);
        return nullptr;
    }
    if (!m->vision) {
        throw_java(env, "the vision model isn't loaded");
        return nullptr;
    }
    std::vector<unsigned char> pixels(static_cast<size_t>(env->GetArrayLength(rgb)));
    env->GetByteArrayRegion(rgb, 0, static_cast<jsize>(pixels.size()), reinterpret_cast<jbyte *>(pixels.data()));
    mtmd_bitmap *bitmap = mtmd_bitmap_init(nx, ny, pixels.data());
    mtmd_input_chunks *chunks = mtmd_input_chunks_init();
    // By name: llama.cpp added text_len to this struct, and positional
    // values then shifted into it unnoticed (only "<" was read: no marker).
    mtmd_input_text text{};
    const std::string prompt = chat.prompt.str();
    text.text = prompt.c_str();
    text.text_len = prompt.size();
    text.add_special = true;
    text.parse_special = true;
    const mtmd_bitmap *bitmaps[] = {bitmap};
    int32_t r = mtmd_tokenize(m->vision, chunks, &text, bitmaps, 1);
    mtmd_bitmap_free(bitmap);
    if (r != 0) {
        mtmd_input_chunks_free(chunks);
        throw_java(env, "couldn't read the picture (" + std::to_string(r) + ")");
        return nullptr;
    }
    const size_t n_prompt = mtmd_helper_get_n_tokens(chunks);
    if (static_cast<int>(n_prompt) + max_tokens > n_ctx) {
        mtmd_input_chunks_free(chunks);
        throw_java(env, "prompt too long: " + std::to_string(n_prompt) + " tokens");
        return nullptr;
    }
    llama_context_params cparams = context_params(m, n_ctx, threads);
    llama_context *ctx = llama_init_from_model(m->model, cparams);
    if (!ctx) {
        mtmd_input_chunks_free(chunks);
        throw_java(env, "couldn't create a llama context (out of memory?)");
        return nullptr;
    }
    llama_sampler *sampler = sampler_for(m, temperature);
    progress(0, 0, static_cast<int>(n_prompt));
    llama_pos n_past = 0;
    std::vector<llama_token> read;  // not kept: its context goes
    std::string reply;
    bool ok;
    try {
        ok = mtmd_helper_eval_chunks(m->vision, ctx, chunks, 0, 0, cparams.n_batch, true, &n_past) == 0;
        mtmd_input_chunks_free(chunks);
        chunks = nullptr;
        progress(0, static_cast<int>(n_prompt), static_cast<int>(n_prompt));
        if (ok) ok = write_reply(m, ctx, sampler, chat, max_tokens, progress, &read, &reply);
    } catch (...) {
        if (chunks) mtmd_input_chunks_free(chunks);
        llama_sampler_free(sampler);
        llama_free(ctx);
        throw;
    }
    llama_sampler_free(sampler);
    llama_free(ctx);
    if (!ok) {
        if (!m->cancel) throw_java(env, "generation failed");
        return nullptr;
    }
    return to_bytes(env, parsed(chat, reply));
}

JNIEXPORT jbyteArray JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeChat(
        JNIEnv *env, jclass, jlong handle, jbyteArray system, jbyteArray user,
        jint max_tokens, jint n_ctx, jint threads, jfloat temperature, jobject listener) {
    return guarded<jbyteArray>(env, nullptr, [&] {
        return chat(env, reinterpret_cast<Model *>(handle), system, user, 0, 0, nullptr, max_tokens, n_ctx, threads, temperature, listener);
    });
}

// A turn of a conversation with tools (chat_tools.cpp): messages and tools
// as OpenAI's JSON in, {"content", "tool_calls"} JSON out, as UTF-8 bytes;
// null if cancelled.
JNIEXPORT jbyteArray JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeChatTools(
        JNIEnv *env, jclass, jlong handle, jbyteArray messages, jbyteArray tools,
        jint max_tokens, jint n_ctx, jint threads, jfloat temperature, jboolean keep, jobject listener) {
    jmethodID on_progress = nullptr;
    if (listener) on_progress = env->GetMethodID(env->GetObjectClass(listener), "onProgress", "(III)V");
    std::function<void(int, int, int)> progress = [&](int phase, int done, int total) {
        if (on_progress) env->CallVoidMethod(listener, on_progress, phase, done, total);
    };
    return guarded<jbyteArray>(env, nullptr, [&]() -> jbyteArray {
        std::string out, error;
        if (chat_tools_turn(reinterpret_cast<Model *>(handle), to_string(env, messages), to_string(env, tools), max_tokens, n_ctx,
                            threads, temperature, keep == JNI_TRUE, progress, &out, &error)) {
            return to_bytes(env, out);
        }
        if (!error.empty()) throw_java(env, error);
        return nullptr;
    });
}

JNIEXPORT jfloat JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeFirstTokenProbability(
        JNIEnv *env, jclass, jlong handle, jbyteArray system, jbyteArray user, jbyteArray prefix, jint n_ctx, jint threads) {
    return guarded<jfloat>(env, -1.0f, [&] {
        std::string error;
        float p = first_token_probability(reinterpret_cast<Model *>(handle), to_string(env, system), to_string(env, user),
                                          to_string(env, prefix), n_ctx, threads, &error);
        if (!error.empty()) throw_java(env, error);
        return p;
    });
}

// Keeps a context between turns of up to `up_to` tokens of context, so a
// turn that starts as the one before reads only the rest (Misheard asks
// a dozen questions that differ in a word); 0: none kept (the default).
JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeKeepContext(JNIEnv *, jclass, jlong handle, jint up_to) {
    auto *m = reinterpret_cast<Model *>(handle);
    {
        std::lock_guard<std::mutex> lock(m->kept_lock);
        m->keep_up_to = up_to;
    }
    drop_kept(m);
}

// Loads the model's vision part (an mmproj file) for nativeChatImage;
// freed with the model, or by nativeFreeVision. Returns false on failure.
JNIEXPORT jboolean JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeLoadVision(
        JNIEnv *env, jclass, jlong handle, jstring path, jint threads) {
    auto *m = reinterpret_cast<Model *>(handle);
    if (m->vision) return JNI_TRUE;
    const char *p = env->GetStringUTFChars(path, nullptr);
    mtmd_context_params params = mtmd_context_params_default();
    params.use_gpu = m->npu;  // the NPU too, with the model (20x faster on the S25 Ultra)
    params.print_timings = false;
    params.n_threads = threads;
    params.warmup = false;
    m->vision = mtmd_init_from_file(p, m->model, params);
    if (!m->vision && params.use_gpu) {
        __android_log_write(ANDROID_LOG_WARN, LOG_TAG, "vision part: not on the NPU, on the CPU");
        params.use_gpu = false;
        m->vision = mtmd_init_from_file(p, m->model, params);
    }
    env->ReleaseStringUTFChars(path, p);
    return m->vision ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeFreeVision(JNIEnv *, jclass, jlong handle) {
    auto *m = reinterpret_cast<Model *>(handle);
    if (m->vision) mtmd_free(m->vision);
    m->vision = nullptr;
}

// The marker for where the picture goes in nativeChatImage's `user`.
JNIEXPORT jstring JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeMediaMarker(JNIEnv *env, jclass) {
    return env->NewStringUTF(mtmd_default_marker());
}

// A chat turn about a picture: `rgb` is nx*ny pixels, RGBRGB...
JNIEXPORT jbyteArray JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeChatImage(
        JNIEnv *env, jclass, jlong handle, jbyteArray system, jbyteArray user, jint nx, jint ny, jbyteArray rgb,
        jint max_tokens, jint n_ctx, jint threads, jfloat temperature, jobject listener) {
    return guarded<jbyteArray>(env, nullptr, [&] {
        return chat(env, reinterpret_cast<Model *>(handle), system, user, nx, ny, rgb, max_tokens, n_ctx, threads, temperature, listener);
    });
}

}  // extern "C"
