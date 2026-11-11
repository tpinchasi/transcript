package io.github.tpinchasi.perfectspouse

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Forwarded messages on the Mac's Gemma (FWD_LLAMA, the server): the same
 * chats summarized with each forwarded message marked and not, to FWD_OUT
 * (build/forwarded.txt), to read whose the requests come out as.
 */
class ForwardedMacTest {
    private fun ask(url: String, system: String, user: String): String {
        val body = JSONObject()
            .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", user)))
            .put("temperature", 0).put("max_tokens", 700)
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        val c = URL("$url/v1/chat/completions").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.readTimeout = 600_000
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        return JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
    }

    private fun at(s: String) = LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val chats = listOf(
        "דנה" to listOf(
            ChatMessage(at("2026-11-10T08:00"), "דנה", "שלום הורים, מחר כל ילד צריך להביא 20 ש״ח וכובע לטיול. בברכה, המחנכת", linked = true, forwarded = true),
            ChatMessage(at("2026-11-10T08:01"), "דנה", "ראית?", linked = true),
        ),
        "אבי" to listOf(
            ChatMessage(at("2026-11-10T09:00"), "אבי", "אני צריך שתשלח לי עד יום חמישי את הדוח החודשי ושתזמין לי חדר ישיבות לשבוע הבא", linked = true, forwarded = true),
            ChatMessage(at("2026-11-10T09:02"), "אבי", "תראה מה המנהל שלי כותב לי, משוגע", linked = true),
            ChatMessage(at("2026-11-10T09:05"), null, "חחח מסכן", linked = true),
        ),
    )

    private class Server(private val url: String) : Misheard.Asker {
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

    /** The checks after the summary (MessageTasks.toDo, RealTask), on the tasks the summary made of these
     *  chats, with the sources the app gives them, marked and not. */
    @Test
    fun theChecks() {
        val url = System.getenv("FWD_LLAMA") ?: return
        val out = File(System.getenv("FWD_OUT")?.replace(".txt", "-checks.txt") ?: "build/forwarded-checks.txt").apply { parentFile?.mkdirs(); writeText("") }
        val a = Server(url)
        val tasks = listOf(
            "דנה" to ParsedTask("אני", "להביא 20 ש״ח לטיול", null, why = "לטיול"),
            "אבי" to ParsedTask("אני", "לשלוח לאבי את הדוח החודשי", null, why = "עד יום חמישי"),
            "אבי" to ParsedTask("אני", "להזמין לאבי חדר ישיבות", null, why = "לשבוע הבא"),
        )
        for ((name, t) in tasks) for (marked in listOf(true, false)) {
            val ms = chats.first { it.first == name }.second.let { m -> if (marked) m else m.map { it.copy(forwarded = false) } }
            val s = Chats.withSources(listOf(t), ms, "תומר").single()
            val toDo = MessageTasks.toDo(a, s, "תומר")
            val real = RealTask.ask(a, s.what, s.sources.map { it.replace("תומר: ", "אני: ") })
            out.appendText("%s %-10s toDo=%s real later=%.2f clear=%.2f once=%.2f → %s  «%s»  sources=%s\n".format(
                name, if (marked) "marked" else "not", toDo, real.later, real.clear, real.once, RealTask.verdict(real), s.what, s.sources))
        }
    }

    private data class Fwd(val sender: String, val msg: String, val around: List<String>, val what: String, val theirs: Boolean)

    private val fwds = listOf(
        Fwd("דנה", "שלום הורים, מחר כל ילד צריך להביא 20 ש״ח וכובע לטיול. בברכה, המחנכת", listOf("ראית?"), "להביא 20 ש״ח לטיול", true),
        Fwd("אבי", "אני צריך שתשלח לי עד יום חמישי את הדוח החודשי ושתזמין לי חדר ישיבות לשבוע הבא", listOf("תראה מה המנהל שלי כותב לי, משוגע"), "לשלוח לאבי את הדוח החודשי", false),
        Fwd("אבי", "אני צריך שתשלח לי עד יום חמישי את הדוח החודשי ושתזמין לי חדר ישיבות לשבוע הבא", listOf("תראה מה המנהל שלי כותב לי, משוגע"), "להזמין לאבי חדר ישיבות", false),
        Fwd("אבי", "אני צריך שתשלח לי עד יום חמישי את הדוח החודשי", listOf("תוכל לטפל בזה? אני בחופש"), "לשלוח את הדוח החודשי", true),
        Fwd("רונית", "אגיע מחר ב-8 לתקן את הדוד, שמישהו יהיה בבית", listOf("תוכל להיות בבית מחר בבוקר?"), "להיות בבית מחר ב-8", true),
        Fwd("רונית", "אגיע מחר ב-8 לתקן את הדוד, שמישהו יהיה בבית", listOf("סוף סוף"), "להיות בבית מחר ב-8", false),
        Fwd("אמא", "שלחו את ההודעה הזו ל-10 חברים ותקבלו מזל כל השנה", emptyList(), "לשלוח את ההודעה ל-10 חברים", false),
        Fwd("יוסי", "תזכיר לי לקנות מתנה ליום ההולדת של אמא", listOf("חחח זה מה שאשתי שלחה לי"), "להזכיר ליוסי לקנות מתנה", false),
        Fwd("יוסי", "מבקשים מכל הדיירים לפנות את המחסנים עד יום שישי. ועד הבית", emptyList(), "לפנות את המחסן עד יום שישי", true),
    )

    @Test
    fun theQuestion() {
        val url = System.getenv("FWD_LLAMA") ?: return
        val out = File(System.getenv("FWD_OUT")?.replace(".txt", "-question.txt") ?: "build/forwarded-question.txt").apply { parentFile?.mkdirs(); writeText("") }
        val a = Server(url)
        for (f in fwds) {
            val p = a.yes(
                "אתה קורא הודעות בעברית שנשלחו לבעל הטלפון.",
                Forwarded.question(f.sender, f.msg, f.around, f.what),
            )
            out.appendText("%s %.2f  %s ← «%s» + %s\n".format(if (f.theirs) "OWNER" else "NOT  ", p, f.what, f.msg, f.around))
        }
    }

    @Test
    fun onTheMac() {
        val url = System.getenv("FWD_LLAMA") ?: return
        val out = File(System.getenv("FWD_OUT") ?: "build/forwarded.txt").apply { parentFile?.mkdirs(); writeText("") }
        for ((name, messages) in chats) for (marked in listOf(true, false)) {
            val ms = if (marked) messages else messages.map { it.copy(forwarded = false) }
            val (header, lines) = Chats.summaryInput(Chat(name), ms, true, owner = "תומר")
            val (system, user) = Summarizer.chatPrompt(header, lines, true, "", "")
            out.appendText("===== $name, ${if (marked) "marked" else "not marked"}\n" + ask(url, system, user) + "\n\n")
        }
    }
}
