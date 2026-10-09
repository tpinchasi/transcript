// JNI bridge to llama.cpp for LlamaLib.kt: load a chat model, count
// tokens, and run one system+user turn.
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

#include <algorithm>
#include <atomic>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "llama.h"

#define LOG_TAG "llamajni"

namespace {

struct Model {
    llama_model *model;
    common_chat_templates_ptr templates;
    std::atomic<bool> cancel{false};
};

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

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeInit(JNIEnv *, jclass) {
    llama_log_set([](ggml_log_level level, const char *text, void *) {
        if (level >= GGML_LOG_LEVEL_WARN) __android_log_write(ANDROID_LOG_WARN, LOG_TAG, text);
    }, nullptr);
    llama_backend_init();
}

JNIEXPORT jlong JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeLoad(JNIEnv *env, jclass, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    llama_model_params params = llama_model_default_params();
    params.n_gpu_layers = 0;  // CPU only (the default load mode maps the file, so the OS pages it in)
    llama_model *model = llama_model_load_from_file(p, params);
    env->ReleaseStringUTFChars(path, p);
    if (!model) return 0;
    auto *m = new Model{model, common_chat_templates_init(model, "")};
    return reinterpret_cast<jlong>(m);
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeFree(JNIEnv *, jclass, jlong handle) {
    auto *m = reinterpret_cast<Model *>(handle);
    m->templates.reset();
    llama_model_free(m->model);
    delete m;
}

JNIEXPORT void JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeCancel(JNIEnv *, jclass, jlong handle) {
    reinterpret_cast<Model *>(handle)->cancel = true;
}

JNIEXPORT jint JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeCountTokens(
        JNIEnv *env, jclass, jlong handle, jbyteArray text) {
    auto *m = reinterpret_cast<Model *>(handle);
    return static_cast<jint>(common_tokenize(llama_model_get_vocab(m->model), to_string(env, text), false, true).size());
}

// One chat turn. progress(phase, done, total): phase 0 = reading the
// prompt (done/total tokens), phase 1 = writing (tokens so far, max).
// Returns the reply as UTF-8 bytes, or null if cancelled.
JNIEXPORT jbyteArray JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeChat(
        JNIEnv *env, jclass, jlong handle, jbyteArray system, jbyteArray user,
        jint max_tokens, jint n_ctx, jint threads, jfloat temperature, jobject listener) {
    auto *m = reinterpret_cast<Model *>(handle);
    m->cancel = false;
    const llama_vocab *vocab = llama_model_get_vocab(m->model);

    jmethodID on_progress = nullptr;
    if (listener) on_progress = env->GetMethodID(env->GetObjectClass(listener), "onProgress", "(III)V");
    auto progress = [&](int phase, int done, int total) {
        if (on_progress) env->CallVoidMethod(listener, on_progress, phase, done, total);
    };

    common_chat_templates_inputs inputs;
    inputs.messages.push_back({"system", to_string(env, system)});
    inputs.messages.push_back({"user", to_string(env, user)});
    inputs.add_generation_prompt = true;
    inputs.use_jinja = true;
    inputs.enable_thinking = false;
    common_chat_params chat;
    try {
        chat = common_chat_templates_apply(m->templates.get(), inputs);
    } catch (const std::exception &e) {
        throw_java(env, std::string("chat template failed: ") + e.what());
        return nullptr;
    }

    std::vector<llama_token> tokens = common_tokenize(vocab, chat.prompt, false, true);
    if (llama_vocab_get_add_bos(vocab) && (tokens.empty() || tokens[0] != llama_vocab_bos(vocab))) {
        tokens.insert(tokens.begin(), llama_vocab_bos(vocab));
    }
    if (static_cast<int>(tokens.size()) + max_tokens > n_ctx) {
        throw_java(env, "prompt too long: " + std::to_string(tokens.size()) + " tokens");
        return nullptr;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = n_ctx;
    cparams.n_batch = 512;
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;
    llama_context *ctx = llama_init_from_model(m->model, cparams);
    if (!ctx) {
        throw_java(env, "couldn't create a llama context (out of memory?)");
        return nullptr;
    }

    llama_sampler *sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string out;
    bool ok = true;
    // Read the prompt in batches.
    for (size_t i = 0; i < tokens.size() && ok; i += cparams.n_batch) {
        if (m->cancel) { ok = false; break; }
        const int n = std::min<int>(cparams.n_batch, static_cast<int>(tokens.size() - i));
        if (llama_decode(ctx, llama_batch_get_one(tokens.data() + i, n)) != 0) ok = false;
        progress(0, static_cast<int>(i + n), static_cast<int>(tokens.size()));
    }
    // Write the reply token by token.
    for (int i = 0; ok && i < max_tokens; ++i) {
        if (m->cancel) { ok = false; break; }
        llama_token tok = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;
        out += common_token_to_piece(ctx, tok, false);
        bool stop = false;
        for (const auto &s : chat.additional_stops) {
            if (!s.empty() && out.size() >= s.size() && out.compare(out.size() - s.size(), s.size(), s) == 0) {
                out.resize(out.size() - s.size());
                stop = true;
            }
        }
        if (stop) break;
        if (llama_decode(ctx, llama_batch_get_one(&tok, 1)) != 0) ok = false;
        if (i % 8 == 0) progress(1, i, max_tokens);
    }
    llama_sampler_free(sampler);
    llama_free(ctx);
    if (!ok) {
        if (!m->cancel) throw_java(env, "generation failed");
        return nullptr;
    }

    // Strip template-specific markup from the reply, like llama-server does.
    try {
        common_chat_parser_params pp(chat);
        if (!chat.parser.empty()) pp.parser.load(chat.parser);
        out = common_chat_parse(out, false, pp).content;
    } catch (const std::exception &e) {
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "reply parsing failed, using raw text: %s", e.what());
    }
    return to_bytes(env, out);
}

}  // extern "C"
