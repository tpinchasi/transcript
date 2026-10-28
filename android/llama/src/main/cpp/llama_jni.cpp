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

#include <algorithm>
#include <atomic>
#include <cmath>
#include <map>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define LOG_TAG "llamajni"

namespace {

struct Model {
    llama_model *model;
    common_chat_templates_ptr templates;
    std::atomic<bool> cancel{false};
    mtmd_context *vision = nullptr;  // see nativeLoadVision
    bool hebrew_only = false;        // see nativeSetHebrewOnly
    std::vector<llama_logit_bias> foreign;  // its tokens, worked out once
    std::map<std::string, std::vector<llama_token>> starting;  // see starting_with
};

// The vocabulary's tokens that begin with `prefix`, spaces before it aside
// ("כן", " כן", "כן,"), worked out once per prefix.
const std::vector<llama_token> &starting_with(Model *m, const std::string &prefix) {
    auto it = m->starting.find(prefix);
    if (it != m->starting.end()) return it->second;
    std::vector<llama_token> found;
    const llama_vocab *vocab = llama_model_get_vocab(m->model);
    char buf[256];
    for (llama_token t = 0; t < llama_vocab_n_tokens(vocab); ++t) {
        const int n = llama_token_to_piece(vocab, t, buf, sizeof buf, 0, false);
        if (n <= 0) continue;
        std::string piece(buf, static_cast<size_t>(n));
        const size_t start = piece.find_first_not_of(' ');
        if (start != std::string::npos && piece.compare(start, prefix.size(), prefix) == 0) found.push_back(t);
    }
    return m->starting.emplace(prefix, std::move(found)).first->second;
}

// A letter of a script other than Hebrew and Latin: Greek, Cyrillic,
// Armenian, Arabic and its neighbours, the Indic scripts, Thai, CJK, Hangul.
bool foreign_letter(uint32_t c) {
    return (c >= 0x0370 && c <= 0x058F) || (c >= 0x0600 && c <= 0x08FF) || (c >= 0x0900 && c <= 0x0DFF) ||
           (c >= 0x0E00 && c <= 0x0EFF) || (c >= 0x1100 && c <= 0x11FF) || (c >= 0x3040 && c <= 0x30FF) ||
           (c >= 0x3400 && c <= 0x9FFF) || (c >= 0xAC00 && c <= 0xD7AF) || (c >= 0xFB50 && c <= 0xFDFF) ||
           (c >= 0xFE70 && c <= 0xFEFC);
}

// The vocabulary's tokens with such a letter, each with a bias that rules it out.
const std::vector<llama_logit_bias> &foreign_tokens(Model *m) {
    if (!m->foreign.empty()) return m->foreign;
    const llama_vocab *vocab = llama_model_get_vocab(m->model);
    char buf[256];
    for (llama_token t = 0; t < llama_vocab_n_tokens(vocab); ++t) {
        const int n = llama_token_to_piece(vocab, t, buf, sizeof buf, 0, false);
        // A lone byte (byte fallback) that starts such a letter: Greek to
        // Armenian, Arabic to Thai, CJK to Hangul.
        if (n == 1) {
            const auto b = static_cast<unsigned char>(buf[0]);
            if ((b >= 0xCD && b <= 0xD5) || (b >= 0xD8 && b <= 0xE0) || (b >= 0xE3 && b <= 0xED)) m->foreign.push_back({t, -INFINITY});
            continue;
        }
        for (int i = 0; i < n;) {
            // UTF-8: a lead byte and its continuation bytes.
            const auto b = static_cast<unsigned char>(buf[i]);
            const int len = b < 0x80 ? 1 : (b >> 5) == 0x6 ? 2 : (b >> 4) == 0xE ? 3 : (b >> 3) == 0x1E ? 4 : 1;
            uint32_t c = len == 1 ? b : b & (0xFF >> (len + 1));
            for (int k = 1; k < len && i + k < n; ++k) c = (c << 6) | (static_cast<unsigned char>(buf[i + k]) & 0x3F);
            if (foreign_letter(c)) {
                m->foreign.push_back({t, -INFINITY});
                break;
            }
            i += len;
        }
    }
    return m->foreign;
}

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

// One chat turn, of text (rgb == nullptr) or of text and a picture
// (`user` holds the media marker where the picture goes). progress(phase,
// done, total): phase 0 = reading the prompt (done/total tokens), phase 1 =
// writing (tokens so far, max). Returns the reply as UTF-8 bytes, or null
// if cancelled.
static jbyteArray chat(JNIEnv *env, Model *m, jbyteArray system, jbyteArray user,
                       int nx, int ny, jbyteArray rgb,
                       jint max_tokens, jint n_ctx, jint threads, jfloat temperature, jobject listener) {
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

    // The prompt: text tokens, or text and picture chunks.
    std::vector<llama_token> tokens;
    mtmd_input_chunks *chunks = nullptr;
    size_t n_prompt;
    if (rgb) {
        if (!m->vision) {
            throw_java(env, "the vision model isn't loaded");
            return nullptr;
        }
        std::vector<unsigned char> pixels(static_cast<size_t>(env->GetArrayLength(rgb)));
        env->GetByteArrayRegion(rgb, 0, static_cast<jsize>(pixels.size()), reinterpret_cast<jbyte *>(pixels.data()));
        mtmd_bitmap *bitmap = mtmd_bitmap_init(nx, ny, pixels.data());
        chunks = mtmd_input_chunks_init();
        // By name: llama.cpp added text_len to this struct, and positional
        // values then shifted into it unnoticed (only "<" was read: no marker).
        mtmd_input_text text{};
        text.text = chat.prompt.c_str();
        text.text_len = chat.prompt.size();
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
        n_prompt = mtmd_helper_get_n_tokens(chunks);
    } else {
        tokens = common_tokenize(vocab, chat.prompt, false, true);
        if (llama_vocab_get_add_bos(vocab) && (tokens.empty() || tokens[0] != llama_vocab_bos(vocab))) {
            tokens.insert(tokens.begin(), llama_vocab_bos(vocab));
        }
        n_prompt = tokens.size();
    }
    if (static_cast<int>(n_prompt) + max_tokens > n_ctx) {
        if (chunks) mtmd_input_chunks_free(chunks);
        throw_java(env, "prompt too long: " + std::to_string(n_prompt) + " tokens");
        return nullptr;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = n_ctx;
    cparams.n_batch = 512;
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;
    llama_context *ctx = llama_init_from_model(m->model, cparams);
    if (!ctx) {
        if (chunks) mtmd_input_chunks_free(chunks);
        throw_java(env, "couldn't create a llama context (out of memory?)");
        return nullptr;
    }

    llama_sampler *sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    // Hebrew (and Latin) only: Gemma slipped Arabic words into Hebrew summaries
    // ("מواعד רכבת"), however the prompt asked, and into Hebrew text it copied
    // from pictures with the 8-bit vision part.
    if (m->hebrew_only) {
        const auto &foreign = foreign_tokens(m);
        llama_sampler_chain_add(sampler, llama_sampler_init_logit_bias(
            llama_vocab_n_tokens(vocab), static_cast<int32_t>(foreign.size()), foreign.data()));
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string out;
    bool ok = true;
    if (chunks) {
        // Picture and text together (mtmd encodes the picture, then decodes).
        progress(0, 0, static_cast<int>(n_prompt));
        llama_pos n_past = 0;
        if (mtmd_helper_eval_chunks(m->vision, ctx, chunks, 0, 0, cparams.n_batch, true, &n_past) != 0) ok = false;
        mtmd_input_chunks_free(chunks);
        progress(0, static_cast<int>(n_prompt), static_cast<int>(n_prompt));
    } else {
        // Read the prompt in batches.
        for (size_t i = 0; i < tokens.size() && ok; i += cparams.n_batch) {
            if (m->cancel) { ok = false; break; }
            const int n = std::min<int>(cparams.n_batch, static_cast<int>(tokens.size() - i));
            if (llama_decode(ctx, llama_batch_get_one(tokens.data() + i, n)) != 0) ok = false;
            progress(0, static_cast<int>(i + n), static_cast<int>(tokens.size()));
        }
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

JNIEXPORT jbyteArray JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeChat(
        JNIEnv *env, jclass, jlong handle, jbyteArray system, jbyteArray user,
        jint max_tokens, jint n_ctx, jint threads, jfloat temperature, jobject listener) {
    return chat(env, reinterpret_cast<Model *>(handle), system, user, 0, 0, nullptr, max_tokens, n_ctx, threads, temperature, listener);
}

// How sure the model is of a one-word answer: the chance, 0..1, that its
// reply to one system+user turn begins with `prefix` ("כן"), the next
// token's probabilities summed over the tokens that begin with it. The
// prompt is read and nothing is written. -1 if cancelled.
JNIEXPORT jfloat JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeFirstTokenProbability(
        JNIEnv *env, jclass, jlong handle, jbyteArray system, jbyteArray user, jbyteArray prefix, jint n_ctx, jint threads) {
    auto *m = reinterpret_cast<Model *>(handle);
    m->cancel = false;
    const llama_vocab *vocab = llama_model_get_vocab(m->model);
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
        return -1;
    }
    std::vector<llama_token> tokens = common_tokenize(vocab, chat.prompt, false, true);
    if (llama_vocab_get_add_bos(vocab) && (tokens.empty() || tokens[0] != llama_vocab_bos(vocab))) {
        tokens.insert(tokens.begin(), llama_vocab_bos(vocab));
    }
    if (static_cast<int>(tokens.size()) + 1 > n_ctx) {
        throw_java(env, "prompt too long: " + std::to_string(tokens.size()) + " tokens");
        return -1;
    }
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = n_ctx;
    cparams.n_batch = 512;
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;
    llama_context *ctx = llama_init_from_model(m->model, cparams);
    if (!ctx) {
        throw_java(env, "couldn't create a llama context (out of memory?)");
        return -1;
    }
    bool ok = true;
    for (size_t i = 0; i < tokens.size() && ok; i += cparams.n_batch) {
        if (m->cancel) { ok = false; break; }
        const int n = std::min<int>(cparams.n_batch, static_cast<int>(tokens.size() - i));
        if (llama_decode(ctx, llama_batch_get_one(tokens.data() + i, n)) != 0) ok = false;
    }
    float p = -1;
    if (ok) {
        const float *logits = llama_get_logits_ith(ctx, -1);
        const int n_vocab = llama_vocab_n_tokens(vocab);
        float top = -INFINITY;
        for (int i = 0; i < n_vocab; ++i) top = std::max(top, logits[i]);
        double all = 0, these = 0;
        for (int i = 0; i < n_vocab; ++i) all += std::exp(static_cast<double>(logits[i] - top));
        for (llama_token t : starting_with(m, to_string(env, prefix))) these += std::exp(static_cast<double>(logits[t] - top));
        p = static_cast<float>(these / all);
    }
    llama_free(ctx);
    if (!ok && !m->cancel) throw_java(env, "reading the prompt failed");
    return p;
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
    params.use_gpu = false;
    params.print_timings = false;
    params.n_threads = threads;
    params.warmup = false;
    m->vision = mtmd_init_from_file(p, m->model, params);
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
    return chat(env, reinterpret_cast<Model *>(handle), system, user, nx, ny, rgb, max_tokens, n_ctx, threads, temperature, listener);
}

}  // extern "C"
