package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Chats summarized on the Mac's Gemma as the phone does (Chats.summaryInput, Summarizer.chatPrompt,
 * Chats.parseTasks), with GROUNDED_LLAMA (the server, e.g. http://localhost:8111) set: each run's tasks,
 * and which of them Grounded leaves out, to GROUNDED_OUT (build/grounded.txt). The first is the S25's
 * of 11.11.2026 (a shopping list alone made "להכין צלעות לארוחת הערב"); in the others nothing should go.
 */
class GroundedMacTest {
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
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 11, 11, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val her = "חיים שלי"

    private val list = "פירות וירקות\n_______________\nתפוא 8\nעגבניות שרי\nבננות 3\nמלפפון 5\nגמבה\nגזר 7\nדלורית קטנה\nאבוקדו 2\n" +
        "פינק ליידי 3\nאננס\nתפוז למאכל 4\nרימונים 2\nתירס חי\n\nמוצרי חלב\n______________\nחלב 1 רגיל\nמילקי 3\nגבינה לבנה\n" +
        "קוטג 2 תנובה\nגבנצ 2\nיוגורט חלבון פרו טבעי 7\nביצים 2\n\nשונות\n________\nמיני פיתות 2\nקוואקר 1\nלזניה\nבמבה\nלואקר\n" +
        "אוראו\nקרמבו\nשטוחים בטעמים\nקורנפלקס פיטנס\nלחמניות"

    /** Name, messages, earlier (already summarized), shopping marked. */
    private class Case(val name: String, val messages: List<ChatMessage>, val earlier: List<ChatMessage> = emptyList(), val shopping: Boolean = false)

    private val cases = listOf(
        Case(
            "her shopping list alone (S25, 11.11)",
            listOf(ChatMessage(at(21, 18), her, list, linked = true)),
            earlier = listOf(
                ChatMessage(at(13, 49), her, "כמו שקלוד הציע", linked = true),
                ChatMessage(at(13, 50), null, "לא הבנת את החישוב ששלחתי לך?", linked = true),
                ChatMessage(at(13, 59), null, "את באה לאכול?", linked = true),
                ChatMessage(at(13, 59) + 1000, her, "רגע", linked = true),
            ),
            shopping = true,
        ),
        Case(
            "a plumber and a pickup",
            listOf(
                ChatMessage(at(9, 0), her, "תתקשר מחר לאינסטלטור, הברז בכיור דולף", linked = true),
                ChatMessage(at(9, 1), null, "בסדר", linked = true),
                ChatMessage(at(9, 2), her, "ותאסוף את נועה מהחוג ב-5", linked = true),
            ),
        ),
        Case(
            "bills and a dentist",
            listOf(
                ChatMessage(at(12, 0), her, "אל תשכח לשלם את הארנונה עד סוף החודש", linked = true),
                ChatMessage(at(12, 1), her, "וגם להזמין תור לרופא שיניים לעופרי", linked = true),
                ChatMessage(at(12, 5), null, "אוקיי אני על זה", linked = true),
            ),
        ),
        Case(
            "a parents' meeting",
            listOf(
                ChatMessage(at(18, 0), her, "יש אסיפת הורים ביום שלישי ב-19:00 בכיתה", linked = true),
                ChatMessage(at(18, 1), her, "צריך להביא 20 שקל לקופת הכיתה", linked = true),
                ChatMessage(at(18, 3), null, "אני אבוא", linked = true),
            ),
        ),
        Case(
            "dinner",
            listOf(
                ChatMessage(at(17, 0), her, "מה אוכלים הערב?", linked = true),
                ChatMessage(at(17, 2), null, "אני אכין פסטה", linked = true),
                ChatMessage(at(17, 3), her, "מעולה, ותוציא את העוף מהמקפיא למחר", linked = true),
            ),
        ),
    )

    @Test
    fun onTheMac() {
        val url = System.getenv("GROUNDED_LLAMA") ?: return
        val runs = System.getenv("GROUNDED_RUNS")?.toIntOrNull() ?: 3
        val out = File(System.getenv("GROUNDED_OUT") ?: "build/grounded.txt").apply { parentFile?.mkdirs(); writeText("") }
        var made = 0
        var dropped = 0
        for (c in cases) {
            val chat = Chat(her, messages = (c.earlier + c.messages).sortedBy { it.time })
            val (header, lines) = Chats.summaryInput(
                chat, c.messages, hebrew = true, about = "אשתי", owner = "תומר", shopping = c.shopping, earlier = c.earlier, breaks = true,
            )
            val (system, user) = Summarizer.chatPrompt(
                header, lines, hebrew = true, focus = "", remind = "",
                earlier = if (c.earlier.isEmpty()) Summarizer.Earlier.NONE else Summarizer.Earlier.CONTEXT,
            )
            val read = Grounded.stems(header + "\n" + lines.joinToString("\n"))!!
            out.appendText("===== ${c.name}\n${lines.joinToString("\n")}\n")
            for (seed in 1..runs) {
                val tasks = Chats.parseTasks(ask(url, system, user, seed), zone).second
                made += tasks.size
                out.appendText("--- seed $seed\n")
                for (t in tasks) {
                    val gone = Grounded.madeUp(t, read)
                    if (gone) dropped++
                    out.appendText("  ${if (gone) "LEFT OUT" else "kept    "} «${t.who}: ${t.what}»${if (t.event) " (event)" else ""}\n")
                }
            }
        }
        out.appendText("items $made, left out $dropped\n")
    }
}
