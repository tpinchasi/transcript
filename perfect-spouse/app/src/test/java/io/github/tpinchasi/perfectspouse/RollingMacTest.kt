package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.time.LocalDate
import kotlin.math.exp

/**
 * A conversation summarized in parts, a minute's quiet apart (ChatSummaryJob),
 * on the Mac's Gemma, with ROLLING_LLAMA (the server, e.g.
 * http://localhost:8111) set: each part with the earlier ones (Chats.rolling,
 * Chats.earlier), the items saved so far numbered, as on the phone. What each
 * part makes and changes goes to ROLLING_OUT (build/rolling.txt): a change
 * (moved, cancelled) to what's saved, and nothing made twice.
 */
class RollingMacTest {
    private val zone = ZoneId.systemDefault()
    // Today: summaryInput dates "מחר", "ביום חמישי" from today.
    private fun at(h: Int, m: Int) = LocalDate.now().atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    /** The Mac's llama-server: the summary at the app's temperature, the yes/no questions at 0 (Misheard.Asker). */
    private class Server(private val url: String) : Misheard.Asker {
        fun post(system: String, user: String, maxTokens: Int, temperature: Double, probs: Boolean = false): JSONObject {
            val body = JSONObject()
                .put("messages", listOf(mapOf("role" to "system", "content" to system), mapOf("role" to "user", "content" to user)))
                .put("temperature", temperature).put("top_k", 40).put("top_p", 0.95).put("seed", 1).put("max_tokens", maxTokens)
                .put("chat_template_kwargs", mapOf("enable_thinking" to false))
            if (probs) body.put("logprobs", true).put("top_logprobs", 8)
            val c = URL("$url/v1/chat/completions").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0)
        }

        fun summary(system: String, user: String) = post(system, user, 1100, 0.2).getJSONObject("message").getString("content").trim()

        override fun ask(system: String, user: String, maxTokens: Int) = post(system, user, maxTokens, 0.0).getJSONObject("message").getString("content").trim()

        override fun yes(system: String, user: String): Float {
            val top = post(system, user, 2, 0.0, true).getJSONObject("logprobs").getJSONArray("content").getJSONObject(0).getJSONArray("top_logprobs")
            return (0 until top.length()).map { top.getJSONObject(it) }
                .filter { it.getString("token").trim().startsWith("כן") }.sumOf { exp(it.getDouble("logprob")) }.toFloat()
        }
    }

    /** A conversation's parts: who, when, what. */
    private class Part(val messages: List<ChatMessage>)

    private val wife = "מיכל"
    private val couple = listOf(
        Part(listOf(
            ChatMessage(at(20, 0), wife, "תוכל לקנות חלב בדרך הביתה?"),
            ChatMessage(at(20, 1), wife, "ותזכור שמחר יש אסיפת הורים ב-19:00 בבית הספר"),
        )),
        Part(listOf(
            ChatMessage(at(20, 6), wife, "האסיפה זזה ל-20:00"),
            ChatMessage(at(20, 6) + 30_000, wife, "ואל תשכח את החלב"),
        )),
        Part(listOf(
            ChatMessage(at(20, 14), wife, "עזוב את החלב, אני כבר קניתי, אין צורך"),
        )),
    )

    private val group = "הורי כיתה ג׳2"
    private val classGroup = listOf(
        Part(listOf(
            ChatMessage(at(9, 0), "המורה דנה", "תזכורת: ביום שישי יש טיול שנתי. יוצאים ב-8:00 מבית הספר. להביא כובע ובקבוק מים"),
            ChatMessage(at(9, 2), "אמא של יואב", "תודה רבה!"),
        )),
        Part(listOf(
            ChatMessage(at(9, 20), "המורה דנה", "עדכון: בגלל מזג האוויר הטיול נדחה ליום ראשון, באותה שעה"),
        )),
        Part(listOf(
            ChatMessage(at(9, 31), "אבא של נועם", "בהצלחה לכולם"),
            ChatMessage(at(9, 31) + 20_000, "אמא של יואב", "👍"),
        )),
    )

    private val mother = "אמא"
    private val appointment = listOf(
        Part(listOf(
            ChatMessage(at(12, 0), mother, "לנועה יש תור לרופא שיניים ביום ראשון ב-10:00, תוכל לקחת אותה?"),
        )),
        Part(listOf(
            ChatMessage(at(12, 9), mother, "התקשרו מהמרפאה, התור עבר ליום שני באותה שעה"),
        )),
        Part(listOf(
            ChatMessage(at(12, 20), mother, "רק שלא תשכח את התור של נועה"),
        )),
    )

    // An hour later: the earlier part is context, not summarized again (Chats.earlier).
    private val father = "אבא"
    private val dinner = listOf(
        Part(listOf(
            ChatMessage(at(15, 0), father, "מחר נפגשים אצלי לארוחת ערב ב-18:00, תביא את הילדים"),
            ChatMessage(at(15, 1), father, "ותביא בבקשה את הקערה הגדולה שהשארתי אצלכם"),
        )),
        Part(listOf(
            ChatMessage(at(16, 5), father, "אפשר להקדים ל-17:00? אמא צריכה לצאת מוקדם"),
        )),
    )

    @Test
    fun onTheMac() {
        val server = Server(System.getenv("ROLLING_LLAMA") ?: return)
        val out = File(System.getenv("ROLLING_OUT") ?: "build/rolling.txt").apply { parentFile?.mkdirs(); writeText("") }
        for ((name, isGroup, parts) in listOf(Triple(wife, false, couple), Triple(group, true, classGroup), Triple(mother, false, appointment), Triple(father, false, dinner))) {
            var chat = Chat(name, group = isGroup)
            out.appendText("===== $name\n")
            for ((i, part) in parts.withIndex()) {
                chat = chat.copy(messages = chat.messages + part.messages)
                val messages = part.messages
                val rolling = Chats.rolling(chat, messages)
                val earlier = Chats.earlier(chat, messages, rolling)
                val open = Chats.openItems(chat, source = "", from = messages.first().time, to = messages.last().time)
                val (header, lines) = Chats.summaryInput(chat, messages, hebrew = true, open = open, owner = "יונתן", earlier = earlier)
                val (system, user) = Summarizer.chatPrompt(
                    header, lines, hebrew = true, focus = "", remind = "", changes = open.isNotEmpty(), group = isGroup,
                    earlier = when {
                        rolling != null -> Summarizer.Earlier.ROLLING
                        earlier.isNotEmpty() -> Summarizer.Earlier.CONTEXT
                        else -> Summarizer.Earlier.NONE
                    },
                )
                val reply = server.summary(system, user)
                val (text, all) = Chats.parseTasks(reply, zone)
                val read = Chats.notFromEarlier(all, earlier, messages, "יונתן")
                // As TranscribeService.summarizeChat.
                val said = Chats.newLines(lines).joinToString("\n")
                val asked = mutableListOf<String>()
                val changes = (
                    SavedChanges.backed(server, Chats.parseChanges(reply, open, zone), said, asked::add) +
                        if (earlier.isEmpty()) emptyList() else SavedChanges.relisted(all, open, earlier.first().time, messages.first().time, said, zone)
                    ).distinctBy { it.task.id }
                // As saved: the changes made, the new ones merged over these messages only.
                val tasks = Chats.merge(Chats.changed(chat.tasks, changes), Chats.withoutChanged(read, changes), "", messages.first().time, messages.last().time)
                val summary = ChatSummary(text, "", 0, 1, rolling?.from ?: messages.first().time, messages.last().time, (rolling?.messages ?: 0) + messages.size)
                chat = chat.copy(tasks = tasks, summaries = chat.summaries.filterNot { it == rolling } + summary)
                fun show(l: List<ChatTask>) = l.joinToString(" / ") { "«${if (it.event) "אירוע" else it.who}: ${it.what}»" + ((it.at ?: it.due)?.let { d -> " @" + java.time.Instant.ofEpochMilli(d).atZone(zone).toLocalDateTime() } ?: "") + if (it.done) " (done)" else "" }
                out.appendText("--- part ${i + 1}: ${if (rolling != null) "rolling" else if (earlier.isNotEmpty()) "context" else "alone"}, ${open.size} open\n${header.substringAfter("\n")}\n${lines.joinToString("\n")}\n>>>\n$reply\n")
                out.appendText("  read ${all.size}, kept ${read.size}; changes: ${changes.joinToString { (if (it.cancelled) "cancelled " else "moved ") + it.task.what }} $asked\n")
                out.appendText("  saved: ${show(chat.tasks)}\n  summaries: ${chat.summaries.size}\n\n")
            }
        }
    }
}
