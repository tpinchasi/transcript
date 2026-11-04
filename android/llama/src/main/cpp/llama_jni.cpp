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

#define LOG_TAG "llamajni"

namespace {

struct Model {
    llama_model *model;
    common_chat_templates_ptr templates;
    std::atomic<bool> cancel{false};
    mtmd_context *vision = nullptr;  // see nativeLoadVision
    bool npu = false;                // on the NPU (see nativeLoad)
    bool hebrew_only = false;        // see nativeSetHebrewOnly
    std::vector<llama_logit_bias> foreign;  // its tokens, worked out once
    std::map<std::string, std::vector<llama_token>> starting;  // see starting_with
    // A context kept between turns of up to `keep_up_to` tokens (see
    // nativeKeepContext), and the tokens it holds: a turn that starts the
    // same reads only the rest.
    std::mutex kept_lock;
    llama_context *kept = nullptr;
    int kept_n_ctx = 0;
    std::vector<llama_token> kept_tokens;
    int keep_up_to = 0;
};

constexpr int BATCH = 512;
// On the NPU: read 1024 at a time (as llama.cpp's Snapdragon scripts do), with
// flash attention, which its backend runs.
constexpr int NPU_BATCH = 1024;

int batch(const Model *m) { return m->npu ? NPU_BATCH : BATCH; }

llama_context_params context_params(const Model *m, int n_ctx, int threads) {
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = n_ctx;
    cparams.n_batch = batch(m);
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;
    if (m->npu) {
        cparams.n_ubatch = NPU_BATCH;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    }
    return cparams;
}

// A context for a turn of `tokens`: the kept one if it's of this size,
// trimmed to the longest start of `tokens` it holds (`*from` of them, read
// already), or a new one (`*from` 0). Null if none could be made. Give it
// back with done().
llama_context *context_for(Model *m, int n_ctx, int threads, const std::vector<llama_token> &tokens, size_t *from) {
    *from = 0;
    {
        std::lock_guard<std::mutex> lock(m->kept_lock);
        llama_context *ctx = m->kept;
        m->kept = nullptr;
        if (ctx && m->kept_n_ctx == n_ctx) {
            size_t same = 0;
            while (same < m->kept_tokens.size() && same < tokens.size() && m->kept_tokens[same] == tokens[same]) same++;
            // The last one is read again, for what comes after it.
            if (same > 0 && same == tokens.size()) same--;
            if (llama_memory_seq_rm(llama_get_memory(ctx), 0, static_cast<llama_pos>(same), -1)) {
                llama_set_n_threads(ctx, threads, threads);
                *from = same;
                return ctx;
            }
        }
        if (ctx) llama_free(ctx);
        m->kept_tokens.clear();
    }
    return llama_init_from_model(m->model, context_params(m, n_ctx, threads));
}

// A turn is over: its context kept, holding `read`, if contexts of its size
// are kept and the turn went well; otherwise freed.
void done(Model *m, llama_context *ctx, int n_ctx, std::vector<llama_token> read, bool ok) {
    std::lock_guard<std::mutex> lock(m->kept_lock);
    if (ok && n_ctx <= m->keep_up_to) {
        if (m->kept) llama_free(m->kept);
        m->kept = ctx;
        m->kept_n_ctx = n_ctx;
        m->kept_tokens = std::move(read);
    } else {
        llama_free(ctx);
    }
}

void drop_kept(Model *m) {
    std::lock_guard<std::mutex> lock(m->kept_lock);
    if (m->kept) llama_free(m->kept);
    m->kept = nullptr;
    m->kept_tokens.clear();
}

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

// One system+user turn through the model's chat template. False (`error`) if it failed.
bool templated(Model *m, const std::string &system, const std::string &user, common_chat_params *chat, std::string *error) {
    common_chat_templates_inputs inputs;
    inputs.messages.push_back({"system", system});
    inputs.messages.push_back({"user", user});
    inputs.add_generation_prompt = true;
    inputs.use_jinja = true;
    inputs.enable_thinking = false;
    try {
        *chat = common_chat_templates_apply(m->templates.get(), inputs);
        return true;
    } catch (const std::exception &e) {
        *error = std::string("chat template failed: ") + e.what();
        return false;
    }
}

// A text prompt's tokens, starting with BOS where the model wants one.
std::vector<llama_token> prompt_tokens(Model *m, const std::string &prompt) {
    const llama_vocab *vocab = llama_model_get_vocab(m->model);
    std::vector<llama_token> tokens = common_tokenize(vocab, prompt, false, true);
    if (llama_vocab_get_add_bos(vocab) && (tokens.empty() || tokens[0] != llama_vocab_bos(vocab))) {
        tokens.insert(tokens.begin(), llama_vocab_bos(vocab));
    }
    return tokens;
}

// Reads `tokens` from `from` on into `ctx`, in batches. False if cancelled or failed.
bool read_prompt(Model *m, llama_context *ctx, const std::vector<llama_token> &tokens, size_t from,
                 const std::function<void(int, int, int)> &progress) {
    const int b = batch(m);
    for (size_t i = from; i < tokens.size(); i += b) {
        if (m->cancel) return false;
        const int n = std::min<int>(b, static_cast<int>(tokens.size() - i));
        if (llama_decode(ctx, llama_batch_get_one(const_cast<llama_token *>(tokens.data()) + i, n)) != 0) return false;
        progress(0, static_cast<int>(i + n), static_cast<int>(tokens.size()));
    }
    return true;
}

llama_sampler *sampler_for(Model *m, float temperature) {
    const llama_vocab *vocab = llama_model_get_vocab(m->model);
    llama_sampler *sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    // Hebrew (and Latin) only: Gemma slipped Arabic words into Hebrew summaries
    // ("מواعد רכבת"), however the prompt asked, and into Hebrew text it copied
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
    return sampler;
}

// Writes the reply after what `ctx` has read, token by token, each one read
// in turn and added to `read`. False if cancelled or failed.
bool write_reply(Model *m, llama_context *ctx, llama_sampler *sampler, const common_chat_params &chat, int max_tokens,
                 const std::function<void(int, int, int)> &progress, std::vector<llama_token> *read, std::string *out) {
    const llama_vocab *vocab = llama_model_get_vocab(m->model);
    for (int i = 0; i < max_tokens; ++i) {
        if (m->cancel) return false;
        llama_token tok = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;
        *out += common_token_to_piece(ctx, tok, false);
        bool stop = false;
        for (const auto &s : chat.additional_stops) {
            if (!s.empty() && out->size() >= s.size() && out->compare(out->size() - s.size(), s.size(), s) == 0) {
                out->resize(out->size() - s.size());
                stop = true;
            }
        }
        if (stop) break;
        if (llama_decode(ctx, llama_batch_get_one(&tok, 1)) != 0) return false;
        read->push_back(tok);
        if (i % 8 == 0) progress(1, i, max_tokens);
    }
    return true;
}

// The reply without the template's own markup, as llama-server strips it.
std::string parsed(const common_chat_params &chat, const std::string &out) {
    try {
        common_chat_parser_params pp(chat);
        pp.parser = chat.parser;
        return common_chat_parse(common_chat_input(out), false, pp).content;
    } catch (const std::exception &e) {
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "reply parsing failed, using raw text: %s", e.what());
        return out;
    }
}

// One text turn (nativeChat): the reply in `out`; false if it failed
// (`error`) or was cancelled (no error). progress(phase, done, total): phase
// 0 = reading the prompt (done/total tokens), phase 1 = writing (tokens so
// far, max).
bool chat_text(Model *m, const std::string &system, const std::string &user, int max_tokens, int n_ctx, int threads,
               float temperature, const std::function<void(int, int, int)> &progress, std::string *out, std::string *error) {
    m->cancel = false;
    common_chat_params chat;
    if (!templated(m, system, user, &chat, error)) return false;
    std::vector<llama_token> tokens = prompt_tokens(m, chat.prompt.str());
    if (static_cast<int>(tokens.size()) + max_tokens > n_ctx) {
        *error = "prompt too long: " + std::to_string(tokens.size()) + " tokens";
        return false;
    }
    size_t from = 0;
    llama_context *ctx = context_for(m, n_ctx, threads, tokens, &from);
    if (!ctx) {
        *error = "couldn't create a llama context (out of memory?)";
        return false;
    }
    llama_sampler *sampler = sampler_for(m, temperature);
    std::vector<llama_token> read = tokens;
    std::string reply;
    bool ok = read_prompt(m, ctx, tokens, from, progress) && write_reply(m, ctx, sampler, chat, max_tokens, progress, &read, &reply);
    llama_sampler_free(sampler);
    done(m, ctx, n_ctx, std::move(read), ok);
    if (!ok) {
        if (!m->cancel) *error = "generation failed";
        return false;
    }
    *out = parsed(chat, reply);
    return true;
}

// How sure the model is of a one-word answer (nativeFirstTokenProbability):
// the chance, 0..1, that its reply to one system+user turn begins with
// `prefix` ("כן"), the next token's probabilities summed over the tokens
// that begin with it. The prompt is read and nothing is written. -1 if
// cancelled, or if it failed (`error`).
float first_token_probability(Model *m, const std::string &system, const std::string &user, const std::string &prefix,
                              int n_ctx, int threads, std::string *error) {
    m->cancel = false;
    const llama_vocab *vocab = llama_model_get_vocab(m->model);
    common_chat_params chat;
    if (!templated(m, system, user, &chat, error)) return -1;
    std::vector<llama_token> tokens = prompt_tokens(m, chat.prompt.str());
    if (static_cast<int>(tokens.size()) + 1 > n_ctx) {
        *error = "prompt too long: " + std::to_string(tokens.size()) + " tokens";
        return -1;
    }
    size_t from = 0;
    llama_context *ctx = context_for(m, n_ctx, threads, tokens, &from);
    if (!ctx) {
        *error = "couldn't create a llama context (out of memory?)";
        return -1;
    }
    bool ok = read_prompt(m, ctx, tokens, from, [](int, int, int) {});
    float p = -1;
    if (ok) {
        const float *logits = llama_get_logits_ith(ctx, -1);
        const int n_vocab = llama_vocab_n_tokens(vocab);
        float top = -INFINITY;
        for (int i = 0; i < n_vocab; ++i) top = std::max(top, logits[i]);
        double all = 0, these = 0;
        for (int i = 0; i < n_vocab; ++i) all += std::exp(static_cast<double>(logits[i] - top));
        for (llama_token t : starting_with(m, prefix)) these += std::exp(static_cast<double>(logits[t] - top));
        p = static_cast<float>(these / all);
    }
    done(m, ctx, n_ctx, tokens, ok);
    if (!ok && !m->cancel) *error = "reading the prompt failed";
    return p;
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
    bool ok = mtmd_helper_eval_chunks(m->vision, ctx, chunks, 0, 0, cparams.n_batch, true, &n_past) == 0;
    mtmd_input_chunks_free(chunks);
    progress(0, static_cast<int>(n_prompt), static_cast<int>(n_prompt));
    std::vector<llama_token> read;  // not kept: its context goes
    std::string reply;
    if (ok) ok = write_reply(m, ctx, sampler, chat, max_tokens, progress, &read, &reply);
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
    return chat(env, reinterpret_cast<Model *>(handle), system, user, 0, 0, nullptr, max_tokens, n_ctx, threads, temperature, listener);
}

JNIEXPORT jfloat JNICALL
Java_io_github_tpinchasi_calltranscripts_llama_LlamaLib_nativeFirstTokenProbability(
        JNIEnv *env, jclass, jlong handle, jbyteArray system, jbyteArray user, jbyteArray prefix, jint n_ctx, jint threads) {
    std::string error;
    float p = first_token_probability(reinterpret_cast<Model *>(handle), to_string(env, system), to_string(env, user),
                                      to_string(env, prefix), n_ctx, threads, &error);
    if (!error.empty()) throw_java(env, error);
    return p;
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
    return chat(env, reinterpret_cast<Model *>(handle), system, user, nx, ny, rgb, max_tokens, n_ctx, threads, temperature, listener);
}

}  // extern "C"
