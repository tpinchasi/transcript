package io.github.tpinchasi.perfectspouse.agents

import org.json.JSONArray
import org.json.JSONObject

/*
 * The A2A (Agent2Agent) protocol's objects, used in-process (the user's
 * choice, 5.11.2026): an agent is described by its card, gets a task, and
 * leaves artifacts. Nothing goes over a network; the shapes are A2A's so a
 * remote agent (the spouse's phone, a desktop) can be added later without
 * reshaping the code. An agent needn't be a model: the Checker is today's
 * code-only checks behind the same objects.
 */

/** What may be spent on one task before it's given up (and today's chain runs instead). */
data class Budget(val turns: Int, val outputTokens: Int, val seconds: Int)

data class Skill(val id: String, val description: String)

data class AgentCard(
    val name: String,
    val version: String,
    val skills: List<Skill>,
    val tools: List<String>,
    val budget: Budget,
) {
    fun json(): JSONObject = JSONObject()
        .put("name", name).put("version", version)
        .put("skills", JSONArray(skills.map { JSONObject().put("id", it.id).put("description", it.description) }))
        .put("tools", JSONArray(tools))
        .put("budget", JSONObject().put("turns", budget.turns).put("outputTokens", budget.outputTokens).put("seconds", budget.seconds))
}

enum class TaskState { SUBMITTED, WORKING, INPUT_REQUIRED, COMPLETED, FAILED }

sealed class Part {
    data class Text(val text: String) : Part()
    data class Data(val data: Any) : Part()

    fun json(): JSONObject = when (this) {
        is Text -> JSONObject().put("kind", "text").put("text", text)
        is Data -> JSONObject().put("kind", "data").put("data", data)
    }
}

data class Artifact(val name: String, val parts: List<Part>) {
    fun json(): JSONObject = JSONObject().put("name", name).put("parts", JSONArray(parts.map { it.json() }))
}

/** One unit of work: `contextId` ties together every step about the same call or chat. */
class A2aTask(val id: String, val contextId: String, val agent: String) {
    var state: TaskState = TaskState.SUBMITTED
        private set
    /** Why it failed, if it did. */
    var reason: String? = null
        private set
    val artifacts = mutableListOf<Artifact>()
    /** Each state change, in order, with the time since the task began (for the trail). */
    val steps = mutableListOf<String>()
    private val start = System.nanoTime()

    fun to(state: TaskState, note: String = "") {
        this.state = state
        steps += "${"%.1f".format((System.nanoTime() - start) / 1e9)}s ${state.name.lowercase()}" + if (note.isEmpty()) "" else ": $note"
    }

    fun fail(why: String) {
        reason = why
        to(TaskState.FAILED, why)
    }

    fun json(): JSONObject = JSONObject()
        .put("id", id).put("contextId", contextId).put("agent", agent).put("state", state.name.lowercase())
        .put("artifacts", JSONArray(artifacts.map { it.json() }))
}
