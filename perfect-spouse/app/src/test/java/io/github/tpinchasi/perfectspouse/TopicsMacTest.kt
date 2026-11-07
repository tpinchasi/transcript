package io.github.tpinchasi.perfectspouse

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId

/**
 * Where a long chat's summary is cut, on the Mac's Gemma (7.11.2026): a real
 * WhatsApp export (TOPICS_CHAT, its owner TOPICS_OWNER, from TOPICS_FROM,
 * YYYY-MM-DD) summarized as the phone does (Chats.summaryInput,
 * Summarizer.write), four ways: as today; with a line at each break of an
 * hour (Chats.summaryInput's `breaks`); cut at days and breaks
 * (Summarizer.splitAtBreaks); and both. TOPICS_LLAMA: the server
 * (http://localhost:8111); TOPICS_RUNS seeds each (2); TOPICS_ONLY: some of
 * the ways ("today,both"); each part, its notes and the summary to
 * TOPICS_OUT (build/topics.txt).
 */
class TopicsMacTest {
    private class Server(private val url: String) {
        private val counted = HashMap<String, Int>()

        fun tokens(text: String): Int = counted.getOrPut(text) {
            val c = URL("$url/tokenize").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(JSONObject().put("content", text).toString().toByteArray()) }
            JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("tokens").length()
        }

        fun chat(system: String, user: String, seed: Int): String {
            val body = JSONObject()
                .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", user)))
                .put("temperature", 0.2).put("top_k", 40).put("top_p", 0.95).put("seed", seed).put("max_tokens", 1100)
                .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
            val c = URL("$url/v1/chat/completions").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.readTimeout = 600_000
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content").trim()
        }
    }

    private data class Way(val name: String, val breaks: Boolean, val atBreaks: Boolean)

    @Test
    fun onTheMac() {
        val url = System.getenv("TOPICS_LLAMA") ?: return
        val file = File(System.getenv("TOPICS_CHAT") ?: return)
        val owner = System.getenv("TOPICS_OWNER") ?: return
        val from = LocalDate.parse(System.getenv("TOPICS_FROM") ?: return)
        val runs = System.getenv("TOPICS_RUNS")?.toIntOrNull() ?: 2
        val only = System.getenv("TOPICS_ONLY")?.split(',')?.map { it.trim() }
        val out = File(System.getenv("TOPICS_OUT") ?: "build/topics.txt").apply { parentFile?.mkdirs(); writeText("") }
        fun say(s: String) = out.appendText(s + "\n")
        val zone = ZoneId.systemDefault()
        val since = from.atStartOfDay(zone).toInstant().toEpochMilli()
        val lines = WhatsAppExport.parse(file.readText()).filter { it.sender != null && !it.time.toLocalDate().isBefore(from) }
        // The other side, as it's named these days (a name can change over the years).
        val them = lines.mapNotNull { it.sender }.filter { it != owner }.groupingBy { it }.eachCount().maxBy { it.value }.key
        val omitted = Regex("""^<[^<>]*(?:omitted|הושמט|לא נכלל)[^<>]*>$""", RegexOption.IGNORE_CASE)
        val messages = lines.map { it to it.time.atZone(zone).toInstant().toEpochMilli() }.filter { it.second >= since }.map { (l, t) ->
            val text = if (omitted.matches(l.text)) "📎 קובץ שלא נכלל בייצוא" else listOfNotNull(l.attachment, l.text.ifEmpty { null }).joinToString("\n")
            ChatMessage(t, l.sender.takeUnless { it == owner }, text, history = true)
        }
        val chat = Chat(them, messages = messages)
        val server = Server(url)
        val ways = listOf(
            Way("today", breaks = false, atBreaks = false),
            Way("break lines", breaks = true, atBreaks = false),
            Way("cut at days", breaks = false, atBreaks = true),
            Way("both", breaks = true, atBreaks = true),
        ).filter { w -> only == null || only.any { w.name.startsWith(it) } }
        say("${messages.size} messages from $from, with $them")
        for (way in ways) {
            val (header, input) = Chats.summaryInput(chat, messages, hebrew = true, owner = owner, breaks = way.breaks)
            val p = Summarizer.chatPrompts(header, hebrew = true)
            for (seed in 1..runs) {
                say("\n===== ${way.name}, seed $seed (${input.size} lines, ${server.tokens(input.joinToString("\n"))} tokens)")
                val t0 = System.currentTimeMillis()
                var passes = 0
                val summary = Summarizer.write(p, input, server::tokens, way.atBreaks) { user, _, _ ->
                    passes++
                    val reply = server.chat(p.system, user, seed)
                    // A part's lines, where it starts and ends, and its notes.
                    val said = user.lines().filter { it.startsWith("אני: ") || it.startsWith("$them: ") }
                    val marks = user.lines().filter { Chats.breakRank(it) > 0 }
                    say("--- pass $passes (${server.tokens(user)} tokens in, ${said.size} messages)" +
                        (if (said.isEmpty()) "" else "\n  from: ${said.first().take(70)}\n  to:   ${said.last().take(70)}\n  marks: ${marks.joinToString(" ")}") +
                        "\n" + reply.lines().joinToString("\n") { "  | $it" })
                    reply
                }
                val (text, tasks) = Chats.parseTasks(summary, zone)
                say("--- the summary, $passes passes, ${(System.currentTimeMillis() - t0) / 1000}s\n$summary")
                say("  items: " + tasks.joinToString(" / ") { (if (it.event) "event «" else "«${it.who}: ") + it.what + "»" + (it.due?.let { d -> " @" + Dates.day(d) } ?: "") })
            }
        }
    }
}
