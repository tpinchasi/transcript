package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * A chat's whole summary on the Mac's Gemma, as the phone writes it
 * (Chats.summaryInput, Summarizer.chatPrompt, Chats.parseTasks), with
 * SUMMARY_LLAMA (the server, e.g. http://localhost:8111) set; each run's
 * reply and tasks to SUMMARY_OUT (build/chat-summary.txt), SUMMARY_RUNS
 * runs each (5) at the phone's temperature (0.2), seeded.
 */
class ChatSummaryMacTest {
    /** Gemma's yes/no as on the phone (P("כן") of the first token), for MessageTasks' questions. */
    private class Yes(private val url: String) : Misheard.Asker {
        private fun post(system: String, user: String, maxTokens: Int, probs: Boolean): JSONObject {
            val body = JSONObject()
                .put("messages", listOf(mapOf("role" to "system", "content" to system), mapOf("role" to "user", "content" to user)))
                .put("temperature", 0).put("max_tokens", maxTokens)
                .put("chat_template_kwargs", mapOf("enable_thinking" to false))
            if (probs) body.put("logprobs", true).put("top_logprobs", 8)
            val c = URL("$url/v1/chat/completions").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0)
        }

        override fun ask(system: String, user: String, maxTokens: Int) = post(system, user, maxTokens, false).getJSONObject("message").getString("content").trim()

        override fun yes(system: String, user: String): Float {
            val top = post(system, user, 2, true).getJSONObject("logprobs").getJSONArray("content").getJSONObject(0).getJSONArray("top_logprobs")
            return (0 until top.length()).map { top.getJSONObject(it) }
                .filter { it.getString("token").trim().startsWith("כן") }.sumOf { kotlin.math.exp(it.getDouble("logprob")) }.toFloat()
        }
    }

    private fun ask(url: String, system: String, user: String, seed: Int): String {
        val body = JSONObject()
            .put("messages", listOf(mapOf("role" to "system", "content" to system), mapOf("role" to "user", "content" to user)))
            .put("temperature", 0.2).put("top_k", 40).put("top_p", 0.95).put("seed", seed).put("max_tokens", 1100)
            .put("chat_template_kwargs", mapOf("enable_thinking" to false))
        val c = URL("$url/v1/chat/completions").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        return JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content").trim()
    }

    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 11, 2, h, m, 0, 0, zone).toInstant().toEpochMilli()

    /** A bank's transfer confirmation, as ImageReader copies a picture's text. */
    private val receipt = "₪1,800.00 מועד בקשת ההעברה 02.11.2026, 20:03 פרטי ההעברה מחשבון 12-345-678901 לקרן זכר " +
        "מטרת ההעברה תשלום תאריך ערך 03.11.2026 אסמכתא 13771 לאומי"

    /** 2.11.2026: בובי's messages (from notifications), and the user's own replies (`linked`: both, as a linked device has them). */
    private fun chat(linked: Boolean): Chat {
        val b = "בובי"
        val theirs = listOf(
            ChatMessage(at(20, 3), b, "📷 תמונה", media = MediaNote("image", text = receipt), linked = linked),
            ChatMessage(at(20, 15), b, "לידור יעקב", linked = linked),
            ChatMessage(at(20, 15) + 1000, b, "הגשנו עד כה 4 מתוך 12", linked = linked),
            ChatMessage(at(20, 15) + 2000, b, "זה יהיה 8 מתוך 12", linked = linked),
            ChatMessage(at(20, 16), b, "מה הכוונה השיעור השני שם? איפה?", linked = linked),
            ChatMessage(at(20, 16) + 1000, b, "לא העפרון הכי מפורט", linked = linked),
        )
        val mine = if (!linked) emptyList() else listOf(
            ChatMessage(at(20, 14), null, "על שם מי לבקש קבלה", linked = true),
            ChatMessage(at(20, 15) + 3000, null, "טוב ולבקש פירוט תאריכים", linked = true),
            ChatMessage(at(20, 15) + 4000, null, "נכון?", linked = true),
            ChatMessage(at(20, 16) + 2000, null, "חחח לא הבנתי כבר חשבתי שאולי אני התבלבלתי", linked = true),
        )
        return Chat(b, messages = (theirs + mine).sortedBy { it.time })
    }

    @Test
    fun onTheMac() {
        val url = System.getenv("SUMMARY_LLAMA") ?: return
        val runs = System.getenv("SUMMARY_RUNS")?.toIntOrNull() ?: 5
        val out = File(System.getenv("SUMMARY_OUT") ?: "build/chat-summary.txt").apply { parentFile?.mkdirs(); writeText("") }
        for (linked in listOf(false, true)) {
            val c = chat(linked)
            val (header, lines) = Chats.summaryInput(c, c.messages, hebrew = true, owner = "קרן")
            val (system, user) = Summarizer.chatPrompt(header, lines, hebrew = true, focus = "", remind = "")
            out.appendText("===== ${if (linked) "linked device (both sides)" else "notifications (theirs only)"}\n$user\n")
            for (seed in 1..runs) {
                val reply = ask(url, system, user, seed)
                val tasks = Chats.parseTasks(reply, zone).second
                fun show(l: List<ParsedTask>) = l.joinToString(" / ") { "«${it.who}: ${it.what}»" + (it.due?.let { d -> " @" + java.time.Instant.ofEpochMilli(d).atZone(zone).toLocalDate() } ?: "") }
                // Then as the phone goes on: each with its messages, and MessageTasks' who and to-do questions.
                val notes = mutableListOf<String>()
                val sure = MessageTasks.sure(Yes(url), Chats.withSources(tasks, c.messages, "קרן"), c, "קרן", notes)
                out.appendText("--- seed $seed\n$reply\n  tasks: ${show(tasks)}\n  after MessageTasks: ${show(sure)}\n" + notes.joinToString("") { "    $it\n" })
            }
        }
    }
}
