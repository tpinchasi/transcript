// A turn with tools: the template renders the tools (Gemma 4's <|tool>
// declarations), the reply is held to the tool-call grammar once it starts a
// call (lazy, as llama-server does), and it's parsed into text and calls.

#include "chat_tools.h"

#include <set>

#include "json.h"
#include "sampling.h"

namespace llamajni {

namespace {

// The sampling of nativeChat's turns (sampler_for: top-k 40, top-p 0.95,
// the temperature, the Hebrew-only bias), with the template's grammar for
// tool calls, its triggers and the tokens it keeps whole.
common_params_sampling sampling_for(Model *m, const common_chat_params &chat, float temperature) {
    const llama_vocab *vocab = llama_model_get_vocab(m->model);
    common_params_sampling p;
    p.samplers = {COMMON_SAMPLER_TYPE_TOP_K, COMMON_SAMPLER_TYPE_TOP_P, COMMON_SAMPLER_TYPE_TEMPERATURE};
    p.top_k = 40;
    p.top_p = 0.95f;
    p.min_p = 0.0f;
    p.temp = temperature;
    if (m->hebrew_only) p.logit_bias = foreign_tokens(m);
    if (!chat.grammar.empty()) {
        p.grammar = {COMMON_GRAMMAR_TYPE_TOOL_CALLS, chat.grammar};
        p.grammar_lazy = chat.grammar_lazy;
    }
    common_sampling_add_preserved_tokens(p, vocab, chat.preserved_tokens);
    common_sampling_add_grammar_triggers(p, vocab, chat.grammar_triggers);
    p.generation_prompt = chat.generation_prompt;
    return p;
}

}  // namespace

bool chat_tools_turn(Model *m, const std::string &messages_json, const std::string &tools_json, int max_tokens, int n_ctx,
                     int threads, float temperature, bool keep, const std::function<void(int, int, int)> &progress,
                     std::string *out_json, std::string *error, ToolTurnStats *stats) {
    m->cancel = false;
    common_chat_templates_inputs inputs;
    common_chat_params chat;
    try {
        inputs.messages = common_chat_msgs_parse_oaicompat(common_json::parse(messages_json));
        inputs.tools = common_chat_tools_parse_oaicompat(common_json::parse(tools_json.empty() ? "[]" : tools_json));
        inputs.tool_choice = COMMON_CHAT_TOOL_CHOICE_AUTO;
        inputs.parallel_tool_calls = true;
        inputs.add_generation_prompt = true;
        inputs.use_jinja = true;
        inputs.enable_thinking = false;
        chat = common_chat_templates_apply(m->templates.get(), inputs);
    } catch (const std::exception &e) {
        *error = std::string("chat template failed: ") + e.what();
        return false;
    }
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
    if (stats) {
        stats->prompt_tokens = tokens.size();
        stats->reused = from;
    }
    common_params_sampling params;
    common_sampler *sampler = nullptr;
    try {
        params = sampling_for(m, chat, temperature);
        sampler = common_sampler_init(m->model, params);
    } catch (const std::exception &e) {
        *error = std::string("sampler failed: ") + e.what();
    }
    if (!sampler) {
        if (error->empty()) *error = "sampler failed";
        done(m, ctx, n_ctx, tokens, false);
        return false;
    }

    std::vector<llama_token> read = tokens;
    std::string reply;
    const llama_vocab *vocab = llama_model_get_vocab(m->model);
    int written = 0;
    bool ok;
    try {
    ok = read_prompt(m, ctx, tokens, from, progress);
    for (int i = 0; ok && i < max_tokens; ++i) {
        if (m->cancel) {
            ok = false;
            break;
        }
        const llama_token tok = common_sampler_sample(sampler, ctx, -1);
        common_sampler_accept(sampler, tok, true);
        if (llama_vocab_is_eog(vocab, tok)) break;
        written++;
        // The tool-call markup (<|tool_call>, <|"|>) is special tokens: kept
        // in the text, for the parser, as llama-server keeps them.
        reply += common_token_to_piece(ctx, tok, params.preserved_tokens.count(tok) > 0);
        bool stop = false;
        for (const auto &s : chat.additional_stops) {
            if (!s.empty() && reply.size() >= s.size() && reply.compare(reply.size() - s.size(), s.size(), s) == 0) {
                reply.resize(reply.size() - s.size());
                stop = true;
            }
        }
        if (stop) break;
        if (llama_decode(ctx, llama_batch_get_one(const_cast<llama_token *>(&tok), 1)) != 0) {
            ok = false;
            break;
        }
        read.push_back(tok);
        if (i % 8 == 0) progress(1, i, max_tokens);
    }
    } catch (...) {
        // The NPU's backend threw (llama_jni passes it on): this turn's context goes with it.
        common_sampler_free(sampler);
        llama_free(ctx);
        throw;
    }
    common_sampler_free(sampler);
    done(m, ctx, n_ctx, std::move(read), ok, keep);
    if (stats) stats->written = written;
    if (!ok) {
        if (!m->cancel) *error = "generation failed";
        return false;
    }

    common_json out = common_json::object();
    common_json calls = common_json::array();
    try {
        common_chat_parser_params pp(chat);
        pp.parser = chat.parser;
        const common_chat_msg msg = common_chat_parse(common_chat_input(reply), false, pp);
        out["content"] = msg.content;
        for (size_t i = 0; i < msg.tool_calls.size(); ++i) {
            const auto &c = msg.tool_calls[i];
            common_json call = common_json::object();
            call["id"] = c.id.empty() ? "call_" + std::to_string(i + 1) : c.id;
            call["name"] = c.name;
            call["arguments"] = c.arguments;
            calls.push_back(call);
        }
    } catch (const std::exception &e) {
        LLAMAJNI_LOGW("tool reply parsing failed, using raw text: %s", e.what());
        out["content"] = reply;
        calls = common_json::array();
    }
    out["tool_calls"] = calls;
    *out_json = out.dump_safe();
    return true;
}

}  // namespace llamajni
