// A turn of a conversation with tools (LlamaLib.nativeChatTools), without
// JNI types, so it's also compiled on the Mac to be tried out.
#pragma once

#include <functional>
#include <string>

#include "llama_core.h"

namespace llamajni {

// What a tool turn read and wrote: the prompt's tokens, how many of them
// a kept context held already, and the tokens written.
struct ToolTurnStats {
    size_t prompt_tokens = 0;
    size_t reused = 0;
    int written = 0;
};

// One turn: `messages` a JSON array in OpenAI's chat format (system, user,
// assistant with tool_calls, tool results), `tools` a JSON array of
// {type: "function", function: {name, description, parameters}} ("[]" for
// none). The model's reply in `out_json`: {"content": "...", "tool_calls":
// [{"id", "name", "arguments" (a JSON string)}]}. `keep`: the context is kept
// for the next turn whatever its size (an agent's next turn starts the same,
// and reads only what was added). False if it failed (`error`) or was
// cancelled (no error). progress as chat_text's.
bool chat_tools_turn(Model *m, const std::string &messages_json, const std::string &tools_json, int max_tokens, int n_ctx,
                     int threads, float temperature, bool keep, const std::function<void(int, int, int)> &progress,
                     std::string *out_json, std::string *error, ToolTurnStats *stats = nullptr);

}  // namespace llamajni
