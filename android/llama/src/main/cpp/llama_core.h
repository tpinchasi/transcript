// The model and its turns, without JNI types: llama_jni.cpp's core, also
// compiled on the Mac to try turns out (chat_tools.cpp's tool turns too).
#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <map>
#include <mutex>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "llama.h"
#include "mtmd.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LLAMAJNI_LOGW(...) __android_log_print(ANDROID_LOG_WARN, "llamajni", __VA_ARGS__)
#else
#include <cstdio>
#define LLAMAJNI_LOGW(...) (std::fprintf(stderr, __VA_ARGS__), std::fputc('\n', stderr))
#endif

namespace llamajni {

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

int batch(const Model *m);
llama_context_params context_params(const Model *m, int n_ctx, int threads);
llama_context *context_for(Model *m, int n_ctx, int threads, const std::vector<llama_token> &tokens, size_t *from);
void done(Model *m, llama_context *ctx, int n_ctx, std::vector<llama_token> read, bool ok, bool force = false);
void drop_kept(Model *m);
const std::vector<llama_token> &starting_with(Model *m, const std::string &prefix);
const std::vector<llama_logit_bias> &foreign_tokens(Model *m);
bool templated(Model *m, const std::string &system, const std::string &user, common_chat_params *chat, std::string *error);
std::vector<llama_token> prompt_tokens(Model *m, const std::string &prompt);
bool read_prompt(Model *m, llama_context *ctx, const std::vector<llama_token> &tokens, size_t from,
                 const std::function<void(int, int, int)> &progress);
llama_sampler *sampler_for(Model *m, float temperature);
bool write_reply(Model *m, llama_context *ctx, llama_sampler *sampler, const common_chat_params &chat, int max_tokens,
                 const std::function<void(int, int, int)> &progress, std::vector<llama_token> *read, std::string *out);
std::string parsed(const common_chat_params &chat, const std::string &out);
bool chat_text(Model *m, const std::string &system, const std::string &user, int max_tokens, int n_ctx, int threads,
               float temperature, const std::function<void(int, int, int)> &progress, std::string *out, std::string *error);
float first_token_probability(Model *m, const std::string &system, const std::string &user, const std::string &prefix,
                              int n_ctx, int threads, std::string *error);

}  // namespace llamajni
