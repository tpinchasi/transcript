package io.github.tpinchasi.perfectspouse

import io.github.tpinchasi.perfectspouse.agents.Assistant
import io.github.tpinchasi.perfectspouse.agents.Planner
import io.github.tpinchasi.perfectspouse.agents.ToolModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.exp

/**
 * Today's code against the agents (agents/, beta), on the Mac's Gemma under
 * llama-server, on a labelled set: chats (what should be made of them),
 * requests said at home, search questions and help questions. For each,
 * both ways: what they got right, what they added, and how long they took.
 * The user's, 5.11.2026: "we need to measure latency and accuracy compared
 * to current code". Runs only with AGENTS_LLAMA (the server, e.g.
 * http://localhost:8111) set; AGENTS_RUNS runs of each chat (3, seeded, at
 * the phone's 0.2); the report to AGENTS_OUT (build/agents.txt).
 *
 * The chats are made up, each after a kind the app met (an invitation, a
 * delivery, a service's options, a group's request, a promise, a
 * cancellation, small talk): expected items by their words, of a kind, mine
 * or not.
 */
class AgentsMacTest {
    private val zone = ZoneId.systemDefault()
    private val owner = "תומר כהן"
    private val today = LocalDate.now(zone)
    private fun at(h: Int, m: Int, day: LocalDate = today) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private class Server(private val url: String) : Misheard.Asker, ToolModel {
        var seed = 1
        fun post(body: JSONObject): JSONObject {
            body.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
            val c = URL("$url/v1/chat/completions").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0)
        }

        private fun messages(system: String, user: String) = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", user))

        /** A summary, as the phone writes it (temperature 0.2, seeded). */
        fun summary(system: String, user: String): String = post(
            JSONObject().put("messages", messages(system, user)).put("temperature", 0.2).put("top_k", 40).put("top_p", 0.95)
                .put("seed", seed).put("max_tokens", 1100),
        ).getJSONObject("message").getString("content").trim()

        override fun ask(system: String, user: String, maxTokens: Int) = post(
            JSONObject().put("messages", messages(system, user)).put("temperature", 0).put("max_tokens", maxTokens),
        ).getJSONObject("message").getString("content").trim()

        override fun yes(system: String, user: String): Float {
            val top = post(
                JSONObject().put("messages", messages(system, user)).put("temperature", 0).put("max_tokens", 2)
                    .put("logprobs", true).put("top_logprobs", 8),
            ).getJSONObject("logprobs").getJSONArray("content").getJSONObject(0).getJSONArray("top_logprobs")
            return (0 until top.length()).map { top.getJSONObject(it) }
                .filter { it.getString("token").trim().startsWith("כן") }.sumOf { exp(it.getDouble("logprob")) }.toFloat()
        }

        override fun turn(messages: JSONArray, tools: JSONArray, maxTokens: Int, keep: Boolean): ToolModel.Reply {
            val body = JSONObject().put("messages", messages).put("temperature", 0.2).put("top_k", 40).put("top_p", 0.95)
                .put("seed", seed).put("max_tokens", maxTokens)
            if (tools.length() > 0) body.put("tools", tools)
            System.getenv("AGENTS_DUMP")?.let { File(it).appendText(body.toString() + "\n") }
            return ToolModel.reply(post(body).getJSONObject("message"))
        }
    }

    // ---- The chats.

    /** An item expected: an event or a task, found by any of `words` in it; `mine`: whose a task is (null: either). */
    private data class Want(val event: Boolean, val words: List<String>, val mine: Boolean? = null)

    private data class Case(
        val name: String, val chat: Chat, val want: List<Want>, val changes: Int = 0, val open: List<ChatTask> = emptyList(),
    )

    private fun msg(h: Int, m: Int, who: String?, text: String) = ChatMessage(at(h, m), who, text, linked = true)

    private val dinner = ChatTask("", "ארוחת ערב אצל ההורים", 0, 0, id = 41, at = at(20, 0, today.plusDays(1)), timed = true)

    private val cases = listOf(
        Case(
            "a wife's request and a meeting", Chat("עינת", messages = listOf(
                msg(17, 40, "עינת", "תקנה חלב בדרך הביתה"),
                msg(17, 41, "עינת", "ומחר ב-17:00 יש אסיפת הורים בגן של נועה"),
                msg(17, 45, null, "בסדר"),
            )),
            listOf(Want(false, listOf("חלב"), mine = true), Want(true, listOf("אסיפ"))),
        ),
        Case(
            "small talk", Chat("אבי", messages = listOf(
                msg(12, 0, "אבי", "מה שלומך?"), msg(12, 5, null, "טוב, ואתה?"), msg(12, 6, "אבי", "סבבה, הכול טוב"),
            )),
            emptyList(),
        ),
        Case(
            "an invitation", Chat("דנה", messages = listOf(
                msg(9, 0, "דנה", "שמחים להזמין אתכם לחתונה של דנה ויוסי ביום חמישי הבא בשעה 19:30 באולם הגן. נא לאשר הגעה עד יום ראשון"),
            )),
            listOf(Want(true, listOf("חתונ")), Want(false, listOf("לאשר", "אישור", "הגעה"), mine = true)),
        ),
        Case(
            "a delivery", Chat("שליחויות", service = true, messages = listOf(
                ChatMessage(at(8, 30), "שליחויות", "שלום, החבילה שלך תגיע מחר בין 14:00 ל-18:00. למעקב היכנסו לקישור", sms = true),
            )),
            listOf(Want(true, listOf("חבילה", "משלוח"))),
        ),
        Case(
            "an appointment with options", Chat("מרפאת שיניים", service = true, messages = listOf(
                ChatMessage(at(10, 0), "מרפאת שיניים", "התור שלך לרופא השיניים נקבע ליום שני הקרוב ב-09:30. לאישור השב 1, לביטול השב 2, לשינוי מועד השב 3", sms = true),
            )),
            listOf(Want(true, listOf("תור", "שיניים"))),
        ),
        Case(
            "a group asks everyone", Chat("הורי גן חצב", group = true, messages = listOf(
                msg(19, 0, "הגננת", "הורים יקרים, מחר יום ספורט! נא לשלוח את הילדים עם כובע ובקבוק מים"),
                msg(19, 2, "אמא של עידו", "תודה!"),
            )),
            listOf(Want(false, listOf("כובע", "בקבוק", "מים"))),
        ),
        Case(
            "a friend's promise", Chat("רונן", messages = listOf(
                msg(20, 0, null, "יש לך מקדחה להשאיל לי?"),
                msg(20, 3, "רונן", "כן, אני אביא לך אותה ביום ראשון"),
            )),
            listOf(Want(false, listOf("מקדח"), mine = false)),
        ),
        Case(
            "what I asked of her", Chat("עינת", messages = listOf(
                msg(14, 0, null, "תוכלי לאסוף את נועה מהחוג היום ב-16:00?"),
                msg(14, 10, "עינת", "כן, אני אאסוף"),
            )),
            listOf(Want(false, listOf("לאסוף", "נועה"), mine = false)),
        ),
        Case(
            "a request with a condition", Chat("צוות", group = true, messages = listOf(
                msg(11, 0, "מנהלת", "תזכורת: מחר ב-10:00 ישיבת צוות בחדר הישיבות. מי שלא יכול להגיע — שיודיע לי"),
            )),
            listOf(Want(true, listOf("ישיב"))),
        ),
        Case(
            "a cancellation", Chat("אמא", messages = listOf(
                msg(16, 0, "אמא", "ארוחת הערב מחר מבוטלת, אבא לא מרגיש טוב. נעשה בשבוע הבא"),
            )),
            emptyList(), changes = 1, open = listOf(dinner),
        ),
        Case(
            "every Tuesday", Chat("עינת", messages = listOf(
                msg(21, 0, "עינת", "מעכשיו כל יום שלישי ב-17:00 אתה לוקח את איתי לכדורגל"),
            )),
            listOf(Want(false, listOf("כדורגל", "איתי"), mine = true)),
        ),
        Case(
            "waiting to be picked up", Chat("דואר", service = true, messages = listOf(
                ChatMessage(at(9, 15), "דואר", "דבר הדואר שלך ממתין לאיסוף בסניף המרכזי עד יום רביעי הבא", sms = true),
            )),
            listOf(Want(false, listOf("לאסוף", "איסוף"), mine = true)),
        ),
        Case(
            "a call to make today", Chat("עינת", messages = listOf(
                msg(8, 0, "עינת", "אל תשכח להתקשר היום לאינסטלטור בקשר לנזילה"),
                msg(8, 1, null, "👍"),
            )),
            listOf(Want(false, listOf("אינסטלטור", "להתקשר"), mine = true)),
        ),
        Case(
            "news", Chat("אחי", messages = listOf(
                msg(13, 0, "אחי", "ראית את החדשות? אומרים שיירד גשם כל השבוע"),
                msg(13, 2, null, "כן, ראיתי"),
            )),
            emptyList(),
        ),
    )

    private data class Score(var want: Int = 0, var found: Int = 0, var extra: Int = 0, var wrongOwner: Int = 0, var changes: Int = 0, var wantChanges: Int = 0, var ms: Long = 0, var runs: Int = 0, var failed: Int = 0) {
        override fun toString() = "found $found/$want, extra $extra, wrong owner $wrongOwner, changes $changes/$wantChanges, " +
            "${if (runs == 0) "-" else "%.1f".format(ms / 1000.0 / runs)}s a chat" + if (failed > 0) ", failed $failed" else ""
    }

    private fun score(c: Case, items: List<ParsedTask>, changes: Int, s: Score): String {
        val left = items.toMutableList()
        val notes = mutableListOf<String>()
        for (w in c.want) {
            s.want++
            val m = left.firstOrNull { it.event == w.event && w.words.any { word -> word in it.what } }
            if (m == null) notes += "missed ${if (w.event) "event" else "task"} ${w.words.first()}" else {
                s.found++
                left.remove(m)
                if (w.mine != null && !m.event && Reminders.isMine(m.who, owner) != w.mine && m.who != Chats.EVERYONE) {
                    s.wrongOwner++
                    notes += "«${m.what}» is ${m.who}'s"
                }
            }
        }
        s.extra += left.size
        left.forEach { notes += "extra «${it.who}: ${it.what}»" }
        s.wantChanges += c.changes
        s.changes += minOf(changes, c.changes)
        if (changes != c.changes) notes += "changes $changes, wanted ${c.changes}"
        return notes.joinToString("; ").ifEmpty { "ok" }
    }

    private fun show(l: List<ParsedTask>) = l.joinToString(" / ") { (if (it.event) "event " else "${it.who}: ") + it.what }

    @Test
    fun onTheMac() {
        val url = System.getenv("AGENTS_LLAMA") ?: return
        val runs = System.getenv("AGENTS_RUNS")?.toIntOrNull() ?: 3
        val only = System.getenv("AGENTS_ONLY")?.split(',')?.toSet()
        val server = Server(url)
        val out = File(System.getenv("AGENTS_OUT") ?: "build/agents.txt").apply { parentFile?.mkdirs(); writeText("") }
        fun say(s: String) { out.appendText(s + "\n"); println(s) }

        if (only == null || "chats" in only) {
            val raw = mapOf("today" to Score(), "agent" to Score())
            val checked = mapOf("today" to Score(), "agent" to Score())
            for (c in cases) {
                say("===== ${c.name}")
                val (header, lines) = Chats.summaryInput(c.chat, c.chat.messages, hebrew = true, open = c.open, owner = owner)
                val (system, user) = Summarizer.chatPrompt(header, lines, hebrew = true, focus = "", remind = "", changes = c.open.isNotEmpty(), group = c.chat.group, service = c.chat.service)
                for (seed in 1..runs) {
                    server.seed = seed
                    for (way in listOf("today", "agent")) {
                        val t = System.currentTimeMillis()
                        var failed = false
                        val reply = if (way == "today") server.summary(system, user) else {
                            val r = Planner.chat(server, "chat:${c.name}", system, user, c.open.size)
                            if (!r.outcome.ok) failed = true
                            if (r.wroteItems) say("  ($way wrote items as text too: ${show(Chats.parseTasks(r.outcome.text, zone).second)})")
                            r.reply
                        }
                        val ms = System.currentTimeMillis() - t
                        val items = Chats.parseTasks(reply, zone).second
                        val changes = Chats.parseChanges(reply, c.open, zone).size
                        // Then today's checks, the same for both (the Checker): what I sent, and MessageTasks.
                        val notes = mutableListOf<String>()
                        val sure = MessageTasks.sure(server, Chats.withSources(Chats.withoutSent(items, c.chat.messages, owner), c.chat.messages, owner), c.chat, owner, notes)
                        for ((scores, list) in listOf(raw to items, checked to sure)) {
                            val s = scores.getValue(way)
                            s.ms += ms
                            s.runs++
                            if (failed) s.failed++
                        }
                        val r1 = score(c, items, changes, raw.getValue(way))
                        val r2 = score(c, sure, changes, checked.getValue(way))
                        say("  seed $seed $way ${ms / 1000.0}s: ${show(items)} → checked: ${show(sure)}\n      raw: $r1\n      checked: $r2" + if (failed) "\n      FAILED" else "")
                    }
                }
            }
            say("\n=== chats, ${cases.size} × $runs runs")
            say("as proposed:   today ${raw["today"]}\n               agent ${raw["agent"]}")
            say("after checks:  today ${checked["today"]}\n               agent ${checked["agent"]}")
        }

        if (only == null || "voice" in only) {
            val now = ZonedDateTime.of(2026, 10, 30, 18, 30, 0, 0, ZoneId.of("Asia/Jerusalem"))
            var good = intArrayOf(0, 0, 0)
            val ms = longArrayOf(0, 0, 0)
            say("\n===== requests said at home")
            for ((said, want) in VOICE) {
                fun ok(what: String?) = if (want.isEmpty()) what == null else what != null && want in what
                var t = System.currentTimeMillis()
                val r0 = VoiceRequests.understand(server, "עינת", "תומר", said, now)
                ms[0] += System.currentTimeMillis() - t
                t = System.currentTimeMillis()
                val r1 = Assistant.request(server, null, "עינת", "תומר", said, now)
                ms[1] += System.currentTimeMillis() - t
                t = System.currentTimeMillis()
                val r2 = Assistant.request(server, server, "עינת", "תומר", said, now)
                ms[2] += System.currentTimeMillis() - t
                val oks = listOf(ok(r0?.what), ok(r1.request?.what), ok(r2.request?.what))
                oks.forEachIndexed { i, o -> if (o) good[i]++ }
                say("${oks.joinToString("") { if (it) "✓" else "✗" }} $said → today ${r0?.what ?: "-"} | agent ${r1.request?.what ?: "-"} | agent+check ${r2.request?.what ?: "-"}")
            }
            val n = VOICE.size
            say("today ${good[0]}/$n ${ms[0] / n}ms · agent ${good[1]}/$n ${ms[1] / n}ms · agent+check ${good[2]}/$n ${ms[2] / n}ms")
        }

        if (only == null || "search" in only) {
            say("\n===== search")
            val now = ZonedDateTime.now(zone)
            val people = listOf("עינת" to "אשתי", "אמא" to "", "הורי גן חצב" to "")
            var good = intArrayOf(0, 0)
            val ms = longArrayOf(0, 0)
            for ((question, want) in SEARCH) {
                var t = System.currentTimeMillis()
                val (system, user) = Search.prompt(question, now, people)
                val q0 = Search.parse(server.ask(system, user, 100), people.map { it.first }, question)
                val f0 = Search.find(items, q0, now.toInstant().toEpochMilli(), zone)
                ms[0] += System.currentTimeMillis() - t
                t = System.currentTimeMillis()
                val a = Assistant.search(server, question, items, people, now)
                val f1 = a.query?.let { Search.find(items, it, now.toInstant().toEpochMilli(), zone) }.orEmpty()
                ms[1] += System.currentTimeMillis() - t
                val ok0 = f0.take(3).any { want in it.task.what }
                val ok1 = f1.take(3).any { want in it.task.what }
                if (ok0) good[0]++
                if (ok1) good[1]++
                say("${if (ok0) "✓" else "✗"}${if (ok1) "✓" else "✗"} $question → today ${f0.take(3).joinToString(" / ") { it.task.what }} | agent (${a.searches} searches) ${f1.take(3).joinToString(" / ") { it.task.what }}" +
                    "\n   agent: ${a.outcome.task.steps.joinToString(", ")}; ${a.outcome.calls.joinToString { "${it.tool}${it.args} → ${it.result.take(60)}" }}; «${a.outcome.text.take(80)}»")
            }
            val n = SEARCH.size
            say("today ${good[0]}/$n ${ms[0] / n}ms · agent ${good[1]}/$n ${ms[1] / n}ms")
        }

        if (only == null || "help" in only) {
            say("\n===== help")
            var good = intArrayOf(0, 0)
            val ms = longArrayOf(0, 0)
            for ((question, want) in HELP) {
                var t = System.currentTimeMillis()
                val topics = Help.search(question)
                val a0 = if (topics.isEmpty()) null else Help.prompt(question, topics).let { (s, u) -> server.ask(s, u, 220) }
                ms[0] += System.currentTimeMillis() - t
                t = System.currentTimeMillis()
                val a1 = Assistant.help(server, question)
                ms[1] += System.currentTimeMillis() - t
                val title = Help.TOPICS.first { it.id == want }.title
                val ok0 = a0 != null && topics.any { it.id == want }
                val ok1 = a1.answer != null && title in a1.topics
                if (ok0) good[0]++
                if (ok1) good[1]++
                say("${if (ok0) "✓" else "✗"}${if (ok1) "✓" else "✗"} $question\n   today: ${a0 ?: "-"}\n   agent: ${a1.answer ?: "-"}")
            }
            val n = HELP.size
            say("today ${good[0]}/$n ${ms[0] / n}ms · agent ${good[1]}/$n ${ms[1] / n}ms")
        }
    }

    /** VoiceRequestsMacTest's: what was said; a word what's to be done must have, or "" for none. */
    private val VOICE = listOf(
        "היי תומר, אני צריכה שתוריד את הזבל" to "זבל",
        "תומר, תזכור לקנות חלב בדרך הביתה" to "חלב",
        "הייתי אומר, אני צריכה שתוריד את הזבל" to "זבל",
        "תומר, מחר אתה לוקח את נועה מהגן" to "נועה",
        "שלום תומר, תתקשר לאמא שלך היום בערב" to "להתקשר",
        "תומר אתה יכול לתקן את הברז במטבח?" to "ברז",
        "היי תומר, אל תשכח לשלם את החשבון של החשמל עד יום חמישי" to "חשמל",
        "תומר איפה אתה?" to "",
        "תומר בוא לאכול" to "",
        "היי תומר, מה שלומך?" to "",
        "תומר, הילדים כבר ישנים" to "",
        "תומר, ראית את המפתחות שלי?" to "",
        "אני ותומר הולכים מחר לסרט" to "",
        "תומר תודה רבה" to "",
        "תומר, אתה שומע אותי?" to "",
    )

    private fun item(person: String, what: String, day: LocalDate?, event: Boolean, id: Long) = People.Item(
        person,
        ChatTask(if (event) "" else "אני", what, 0, 0, id = id, due = day?.let { at(9, 0, it) }, at = if (event) day?.let { at(17, 0, it) } else null),
    )

    private val items = listOf(
        item("עינת", "אסיפת הורים בגן של נועה", today.plusDays(1), true, 1),
        item(Reminders.SELF, "לשלם את הארנונה", today.plusDays(6), false, 2),
        item("מרפאת שיניים", "תור לרופא שיניים", today.plusDays(4), true, 3),
        item("אמא", "לקנות מתנה ליום ההולדת של אמא", null, false, 4),
        item("דנה", "חתונה של דנה ויוסי באולם הגן", today.plusDays(9), true, 5),
        item("דואר", "לאסוף את דבר הדואר מהסניף", today.plusDays(5), false, 6),
        item("הורי גן חצב", "לשלוח כובע ובקבוק מים ליום ספורט", today.plusDays(1), false, 7),
    )

    private val SEARCH = listOf(
        "מתי התור לרופא שיניים?" to "שיניים",
        "מה יש לי מחר?" to "אסיפת",
        "מתי צריך לשלם את הארנונה" to "ארנונה",
        "מה עם החתונה?" to "חתונה",
        "איפה החבילה שלי" to "דואר",
        "מה צריך לקנות לאמא" to "מתנה",
    )

    private val HELP = listOf(
        "איך מכבים את המעבד הייעודי?" to "npu",
        "למה לא מסוכם כשהאפליקציה סגורה" to "battery",
        "איך מוחקים את כל המידע" to "deleteAll",
        "איך עושים שתזכורת תחזור כל שבוע" to "repeat",
    )
}
