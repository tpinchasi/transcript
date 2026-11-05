package io.github.tpinchasi.perfectspouse.agents

import org.json.JSONArray
import org.json.JSONObject

/**
 * A tool a model may call: its name, what it's for, its arguments as a JSON
 * schema, and the Kotlin that runs it. `PROPOSE` tools only record what the
 * model suggests; nothing a model calls writes to the user's reminders,
 * calendar or lists: the host saves, after the Checker (A2A design, 5.11.2026).
 * Rules a model mustn't break are enforced here, in [validate] and `run`,
 * not left to the prompt.
 */
class Tool(
    val name: String,
    val description: String,
    val parameters: JSONObject,
    val kind: Kind,
    /** The arguments, valid by [validate]; what the model is told back. */
    val run: (JSONObject) -> String,
) {
    enum class Kind { READ, PROPOSE }

    fun schema(): JSONObject = JSONObject().put("type", "function").put(
        "function",
        JSONObject().put("name", name).put("description", description).put("parameters", parameters),
    )

    /** What's wrong with `args` by the schema, for the model to try again; null if nothing. */
    fun validate(args: JSONObject): String? {
        val props = parameters.optJSONObject("properties") ?: JSONObject()
        val required = parameters.optJSONArray("required") ?: JSONArray()
        for (i in 0 until required.length()) {
            val k = required.getString(i)
            if (!args.has(k) || args.isNull(k) || (args.opt(k) as? String)?.isBlank() == true) return "missing \"$k\""
        }
        for (k in args.keys().asSequence().toList()) {
            val p = props.optJSONObject(k) ?: return "unknown argument \"$k\""
            val v = args.get(k)
            if (v == JSONObject.NULL) continue
            val ok = when (p.optString("type")) {
                "string" -> v is String && (p.optJSONArray("enum")?.let { e -> (0 until e.length()).any { e.getString(it) == v } } ?: true)
                "integer" -> v is Int || v is Long || (v is String && v.trim().toIntOrNull() != null)
                "array" -> v is JSONArray
                "boolean" -> v is Boolean
                else -> true
            }
            if (!ok) return "\"$k\" should be ${p.optString("type")}" + (p.optJSONArray("enum")?.let { " ($it)" } ?: "")
            (p.optString("pattern").takeIf { it.isNotEmpty() && v is String && v.isNotBlank() })?.let { re ->
                if (!Regex(re).matches((v as String).trim())) return "\"$k\" should match $re"
            }
        }
        return null
    }

    companion object {
        fun schemas(tools: List<Tool>): JSONArray = JSONArray(tools.map { it.schema() })

        /** A schema of named properties, `required` among them. */
        fun params(required: List<String>, vararg props: Pair<String, JSONObject>): JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
            .put("required", JSONArray(required))

        fun string(description: String, pattern: String? = null, enum: List<String>? = null): JSONObject =
            JSONObject().put("type", "string").put("description", description)
                .apply { pattern?.let { put("pattern", it) }; enum?.let { put("enum", JSONArray(it)) } }

        fun integer(description: String): JSONObject = JSONObject().put("type", "integer").put("description", description)

        /** A day, or a day and a time, as the app's prompts ask for them. */
        const val WHEN = """\d{4}-\d{2}-\d{2}(?:[ T]\d{1,2}:\d{2})?"""
    }
}
