package io.github.tpinchasi.perfectspouse.agents

import org.json.JSONArray
import org.json.JSONObject

/** A model that takes a conversation and tools and answers one turn: Gemma
 *  on the phone (LlamaLib.nativeChatTools), or llama-server on the Mac. */
interface ToolModel {
    data class Call(val id: String, val name: String, val arguments: String)
    data class Reply(val content: String, val calls: List<Call>)

    /** `keep`: another turn follows, starting the same (its context can be kept). */
    fun turn(messages: JSONArray, tools: JSONArray, maxTokens: Int, keep: Boolean): Reply

    companion object {
        /** A reply as nativeChatTools and llama-server's OpenAI format give it. */
        fun reply(json: JSONObject): Reply {
            val calls = json.optJSONArray("tool_calls") ?: JSONArray()
            return Reply(
                json.optString("content", "").let { if (json.isNull("content")) "" else it },
                (0 until calls.length()).map { i ->
                    val c = calls.getJSONObject(i)
                    val f = c.optJSONObject("function") ?: c
                    Call(c.optString("id", "c$i").ifEmpty { "c$i" }, f.getString("name"), f.optString("arguments", "{}"))
                },
            )
        }
    }
}

/**
 * Runs an agent: the model's turn, its tool calls checked against their
 * schemas and run, their results added, and again, until it answers without
 * calling a tool or its [Budget] is spent. Over budget, or two calls in a row
 * that don't fit their schemas: failed, and the caller runs today's chain
 * instead (A2A design, 5.11.2026).
 */
class AgentRuntime(
    private val model: ToolModel,
    private val card: AgentCard,
    private val tools: List<Tool>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** A call the model made and what it was told; `ok` false: refused (by its schema or the tool). */
    data class Done(val tool: String, val args: JSONObject, val result: String, val ok: Boolean)

    data class Outcome(val task: A2aTask, val text: String, val calls: List<Done>, val turns: Int, val ms: Long) {
        val ok get() = task.state == TaskState.COMPLETED
    }

    private val byName = tools.associateBy { it.name }
    private val schemas = Tool.schemas(tools)

    /** `untilText` false: done once a turn's calls are all PROPOSE tools that
     *  went through (nothing more is needed from the model; a voice request's). */
    fun run(task: A2aTask, system: String, user: String, untilText: Boolean = true): Outcome {
        val t0 = clock()
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", user))
        val done = mutableListOf<Done>()
        var invalidInARow = 0
        // Text written with calls, in case the last turn has none (it wrote the summary first).
        var written = ""
        task.to(TaskState.WORKING)
        for (turn in 1..card.budget.turns) {
            val reply = model.turn(messages, schemas, card.budget.outputTokens, keep = turn < card.budget.turns)
            if (reply.content.isNotBlank()) written = reply.content
            if (reply.calls.isEmpty() && reply.content.isBlank() && written.isBlank() && done.isEmpty()) {
                // Nothing at all: out of tokens before a call was whole (it explained first), on the Mac, 6.11.2026.
                task.fail("an empty reply")
                return Outcome(task, "", done, turn, clock() - t0)
            }
            if (reply.calls.isEmpty()) {
                task.to(TaskState.COMPLETED, "turn $turn, ${done.count { it.ok }} call(s)")
                return Outcome(task, reply.content.ifBlank { written }.trim(), done, turn, clock() - t0)
            }
            messages.put(
                JSONObject().put("role", "assistant").put("content", reply.content).put(
                    "tool_calls",
                    JSONArray(reply.calls.map { c ->
                        JSONObject().put("id", c.id).put("type", "function")
                            .put("function", JSONObject().put("name", c.name).put("arguments", c.arguments))
                    }),
                ),
            )
            var invalid = 0
            for (c in reply.calls) {
                val tool = byName[c.name]
                val args = runCatching { JSONObject(c.arguments.ifBlank { "{}" }) }.getOrNull()
                val problem = when {
                    tool == null -> "no tool named ${c.name}"
                    args == null -> "the arguments aren't JSON"
                    else -> tool.validate(args)
                }
                val result = if (problem != null) "error: $problem" else runCatching { tool!!.run(args!!) }.getOrElse { "error: ${it.message}" }
                val ok = problem == null && !result.startsWith("error:")
                if (!ok) invalid++
                done += Done(c.name, args ?: JSONObject(), result, ok)
                messages.put(JSONObject().put("role", "tool").put("tool_call_id", c.id).put("name", c.name).put("content", result))
            }
            if (!untilText && invalid == 0 && reply.calls.all { byName[it.name]?.kind == Tool.Kind.PROPOSE }) {
                task.to(TaskState.COMPLETED, "turn $turn, ${done.size} proposal(s)")
                return Outcome(task, written.trim(), done, turn, clock() - t0)
            }
            invalidInARow = if (invalid == reply.calls.size) invalidInARow + 1 else 0
            if (invalidInARow >= 2) {
                task.fail("two turns of calls that don't fit their tools")
                return Outcome(task, "", done, turn, clock() - t0)
            }
            if (clock() - t0 > card.budget.seconds * 1000L) {
                task.fail("over ${card.budget.seconds}s")
                return Outcome(task, "", done, turn, clock() - t0)
            }
        }
        task.fail("no answer in ${card.budget.turns} turns")
        return Outcome(task, "", done, card.budget.turns, clock() - t0)
    }
}
