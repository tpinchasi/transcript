// llama_jni.cpp's core: contexts kept between turns, prompts read, replies
// written and parsed (see llama_core.h).

#include "llama_core.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>

namespace llamajni {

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
// are kept (or `force`: an agent's turn with more to come) and the turn went
// well; otherwise freed.
void done(Model *m, llama_context *ctx, int n_ctx, std::vector<llama_token> read, bool ok, bool force) {
    std::lock_guard<std::mutex> lock(m->kept_lock);
    if (ok && (force || n_ctx <= m->keep_up_to)) {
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
        LLAMAJNI_LOGW("reply parsing failed, using raw text: %s", e.what());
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
    bool ok;
    try {
        ok = read_prompt(m, ctx, tokens, from, progress) && write_reply(m, ctx, sampler, chat, max_tokens, progress, &read, &reply);
    } catch (...) {
        // The NPU's backend threw (llama_jni passes it on): this turn's context goes with it.
        llama_sampler_free(sampler);
        llama_free(ctx);
        throw;
    }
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
    bool ok;
    try {
        ok = read_prompt(m, ctx, tokens, from, [](int, int, int) {});
    } catch (...) {
        llama_free(ctx);  // as chat_text's
        throw;
    }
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

}  // namespace llamajni
