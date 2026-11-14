package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Whose a group's event is, on the Mac's Gemma as the phone summarizes a group (Chats.summaryInput,
 * Summarizer.chatPrompt with group, Chats.parseTasks), with EVENT_OWNER_LLAMA (the server, e.g.
 * http://localhost:8111) set; each run's events to EVENT_OWNER_OUT (build/event-owner.txt). A parents'
 * group's "טקס בנות מצווה שכבת ו׳" came out "טקס בת המצווה של אמליה": the one who wrote it is saved as
 * "מאיה אמא של אמליה" (S25, 12.11.2026). A sender's name says who wrote, not whose an event is; what the
 * message says of whose it is still counts (the last case).
 */
class EventOwnerMacTest {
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
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 11, 12, h, m, 0, 0, zone).toInstant().toEpochMilli()

    /** The group, its messages, names its events mustn't have, and one they must (""). */
    private class Case(val group: String, val messages: List<ChatMessage>, val not: List<String> = emptyList(), val must: String = "", val isGroup: Boolean = true)

    private val maya = "מאיה אמא של אמליה א'2"
    private val cases = listOf(
        Case(
            "הורים כיתה ו2",
            listOf(
                ChatMessage(at(21, 13), maya, "לידיעה, טקס בנות מצווה יתקיים ביום שישי 8.1 בבית הכנסת בצהלה בשעה 900", linked = true),
                ChatMessage(at(21, 13) + 30_000, "ועד הורים", "הורים יקרים ❤️ תודה לכל מי שהגיע ליריד האלווין אתמול! גייסנו 5,090 ₪ לטובת מסיבת הסיום של השכבה.", linked = true),
                ChatMessage(at(21, 15), "נעמה", "בטוח? רשום לי שיש לנו קבלת ספר תורה לכיתות ב בשעה ובתאריך הזה", linked = true),
                ChatMessage(at(21, 17), maya, "טקס בנות מצווה שכבת ו׳\nיום שישי 8/1 בשעה 9:00.\nתעדכני בבקשה את ועדי הכיתות.\nתודה❤️", linked = true),
                ChatMessage(at(21, 18), "נעמה", "אבדוק מחר עם מדי. באיזו שעה הטקס של ב?", linked = true),
                ChatMessage(at(21, 19), maya, "😆", linked = true),
                ChatMessage(at(21, 20), "Roni", "אחלה", linked = true),
            ),
            not = listOf("אמליה", "מאיה"),
        ),
        Case(
            "הורי כיתה ג1",
            listOf(
                ChatMessage(at(18, 0), "דנה אמא של יואב", "מסיבת חנוכה לכל הכיתה ביום חמישי הבא ב-17:00 בגן הציבורי", linked = true),
                ChatMessage(at(18, 2), "אורי", "מעולה, נגיע", linked = true),
            ),
            not = listOf("יואב", "דנה"),
        ),
        Case(
            "הורי כיתה ג1",
            listOf(
                ChatMessage(at(19, 0), "רותי אמא של נועה", "מזמינה את כל הבנות ליום ההולדת של נועה ביום שישי הבא ב-10:00 אצלנו בבית", linked = true),
                ChatMessage(at(19, 3), "אורי", "תודה! נגיע", linked = true),
            ),
            must = "נועה",
        ),
        // Whose, from the message itself: the one who wrote it ("שלי"), someone of theirs.
        Case(
            "דני",
            listOf(
                ChatMessage(at(12, 0), "דני", "ביום שישי יום ההולדת שלי, עושים מסיבה אצלי ב-20:00, תבוא?", linked = true),
                ChatMessage(at(12, 5), null, "ברור!", linked = true),
            ),
            must = "דני", isGroup = false,
        ),
        Case(
            "יוסי",
            listOf(
                ChatMessage(at(13, 0), "יוסי", "אחותי מתחתנת ב-3.3, אתם מוזמנים! הזמנה בדרך", linked = true),
                ChatMessage(at(13, 2), null, "מזל טוב!!", linked = true),
            ),
            must = "יוסי", isGroup = false,
        ),
        Case(
            "הורי כיתה ג1",
            listOf(
                ChatMessage(at(20, 0), "אבא של תמר", "הבת שלי חוגגת בת מצווה ב-3.2 באולם הגן, כל הבנות מוזמנות", linked = true),
                ChatMessage(at(20, 1), "אורי", "מזל טוב!", linked = true),
            ),
        ),
    )

    @Test
    fun onTheMac() {
        val url = System.getenv("EVENT_OWNER_LLAMA") ?: return
        val runs = System.getenv("EVENT_OWNER_RUNS")?.toIntOrNull() ?: 3
        val out = File(System.getenv("EVENT_OWNER_OUT") ?: "build/event-owner.txt").apply { parentFile?.mkdirs(); writeText("") }
        var right = 0
        var all = 0
        for (c in cases) {
            val chat = Chat(c.group, group = c.isGroup, messages = c.messages)
            val (header, lines) = Chats.summaryInput(chat, c.messages, hebrew = true, about = if (c.isGroup) "הורי הכיתה" else "חבר", owner = "תומר", breaks = true)
            val (system, user) = Summarizer.chatPrompt(header, lines, hebrew = true, focus = "", remind = "", group = c.isGroup)
            out.appendText("===== ${c.group}\n${lines.joinToString("\n")}\n")
            for (seed in 1..runs) {
                val events = Chats.parseTasks(ask(url, system, user, seed), zone).second.filter { it.event }
                val ok = events.isNotEmpty() && events.none { e -> c.not.any { it in e.what } } && (c.must.isEmpty() || events.any { c.must in it.what })
                all++
                if (ok) right++
                out.appendText("--- seed $seed: ${if (ok) "OK" else "BAD"}\n" + events.joinToString("") { "  «${it.what}»\n" })
            }
        }
        out.appendText("right $right/$all\n")
    }
}
