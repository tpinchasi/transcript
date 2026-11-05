package io.github.tpinchasi.perfectspouse.agents

import io.github.tpinchasi.perfectspouse.CallTasks
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Help
import io.github.tpinchasi.perfectspouse.Misheard
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Search
import io.github.tpinchasi.perfectspouse.VoiceReminder
import io.github.tpinchasi.perfectspouse.VoiceRequests
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The Assistant agent (A2A design, 5.11.2026): what's said or asked of the
 * app, through tools — a request said at home to the owner (VoiceRequests),
 * a question in search (Search), a question in help (Help). Each keeps
 * today's result's shape, so the screens and what's saved are as they are,
 * and today's code can be compared with it.
 *
 * Proposals still go through today's checks (the Checker): a request is
 * kept only if VoiceRequests' own yes/no says it's one, and a time only if
 * one was said (CallTasks.saysWhen).
 */
object Assistant {
    val CARD = AgentCard(
        name = "assistant",
        version = "1",
        skills = listOf(
            Skill("voice-request", "a request said at home to the phone's owner"),
            Skill("search", "a question about the owner's tasks and events"),
            Skill("help", "a question about using the app"),
        ),
        tools = listOf("propose_task", "search", "get_help"),
        budget = Budget(turns = 3, outputTokens = 220, seconds = 60),
    )

    private val NOW = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd, HH:mm", Locale.forLanguageTag("he"))

    private fun task(id: String) = A2aTask("t-" + System.currentTimeMillis().toString(36), id, CARD.name)

    // ---- A request said at home (VoiceRequests).

    data class RequestResult(val request: VoiceRequests.Request?, val outcome: AgentRuntime.Outcome, val proposed: Boolean, val checked: Float?)

    /**
     * `person` said `text` to `owner`: a task if it's a request (propose_task),
     * nothing if not. `checker`: today's yes/no, asked only if it proposed one.
     */
    fun request(
        model: ToolModel, checker: Misheard.Asker?, person: String, owner: String, text: String,
        now: ZonedDateTime = ZonedDateTime.now(), log: (String) -> Unit = {},
    ): RequestResult {
        val me = VoiceRequests.firstName(owner)
        var what: String? = null
        var due: String? = null
        val propose = Tool(
            "propose_task",
            "משימה ל$me: מה שביקשו ממנו לעשות, שצריך לזכור ולעשות.",
            Tool.params(
                listOf("what"),
                "what" to Tool.string("מה $me צריך לעשות, בקצרה וכמו שנאמר, בצורת ״ל…״, בלי המועד ובלי השם שלו"),
                "when" to Tool.string("YYYY-MM-DD HH:MM, או YYYY-MM-DD; רק אם נאמר מתי", Tool.WHEN),
            ),
            Tool.Kind.PROPOSE,
        ) { a ->
            what = a.getString("what").trim()
            due = a.optString("when", "").trim().takeIf { it.isNotEmpty() && it != "0" }
            "נרשם"
        }
        // Not "the assistant": as one, it asked back ("האם תרצה שאזכיר לך…?") instead of calling the tool (the Mac, 6.11.2026).
        val system = "אתה קורא משפטים שאנשים אומרים בבית לבעל הטלפון, ומחליט אם יש בהם משימה בשבילו. אל תמציא שמות, מועדים או פרטים."
        val user = """$person אמר/ה בבית ל$me, בעל הטלפון (תמלול אוטומטי; ייתכנו בו מילים שגויות, ובמיוחד השם בהתחלה):
"${VoiceReminder.annotate(text, now)}"
עכשיו: ${now.format(NOW)}.

אם $person מבקש/ת מ$me לעשות משהו — משימה שצריך לזכור ולעשות, גם כשהבקשה נאמרת כשאלה — קרא ל-propose_task מיד, בלי לשאול ובלי להסביר. ליד מילים כמו "מחר" או "בעוד שעה" כתוב בסוגריים מרובעים המועד שלהן — העתק אותו משם. שאלה, קריאה לבוא עכשיו, או סתם דיבור — אינם משימה: אל תקרא לכלי, וכתוב רק "אין"."""
        val out = AgentRuntime(model, CARD.copy(budget = Budget(2, 120, 30)), listOf(propose)).run(task("voice"), system, user, untilText = false)
        val w = what
        if (!out.ok || w == null) {
            log("agent: ${if (out.ok) "not a request" else "failed: ${out.task.reason}"} (${out.ms}ms)")
            return RequestResult(null, out, false, null)
        }
        val parsed = VoiceReminder.parse("מה: $w\nמתי: ${due ?: "0"}", emptyList(), text, now.zone, now)
        // A time only if one was said, as today (VoiceRequests.understand).
        val d = if (CallTasks.saysWhen(text, now.toLocalDate())) parsed else parsed.copy(due = null, timed = false)
        val p = checker?.let { VoiceRequests.asks(it, person, owner, text) }
        log("agent: «${d.what}»" + (d.due?.let { " · " + VoiceReminder.whenText(d) } ?: "") + " (${out.ms}ms)" +
            (p?.let { " · checker P(כן) ${"%.2f".format(it)}" } ?: ""))
        val kept = p == null || VoiceRequests.isRequest(p)
        return RequestResult(if (kept) VoiceRequests.Request(d.what, d.due, d.timed) else null, out, true, p)
    }

    // ---- A question in search (Search).

    data class SearchResult(val query: Search.Query?, val found: Int, val outcome: AgentRuntime.Outcome, val searches: Int)

    /**
     * `question` about the owner's tasks and events: the model searches
     * (search, as Search.find), sees what came back, and may search again
     * in other words; the last search that found something is the answer.
     */
    fun search(
        model: ToolModel, question: String, items: List<People.Item>, people: List<Pair<String, String>>,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): SearchResult {
        var best: Pair<Search.Query, Int>? = null
        var last: Search.Query? = null
        var searches = 0
        val names = people.map { it.first }
        val tool = Tool(
            "search",
            "מחפש במשימות ובאירועים של המשתמש. מחזיר כמה נמצאו, ועד 5 מהם.",
            Tool.params(
                emptyList(),
                "words" to Tool.string("מה שצריך להופיע במשימה או באירוע, מופרד בפסיקים, וגם מילים קרובות שעשויות להיות כתובות במקומן; בלי השמות שברשימה, בלי ימים ותאריכים"),
                "who" to Tool.string("השם, כפי שהוא ברשימה, של מי שהחיפוש עליו או איתו"),
                "from" to Tool.string("רק אם השאלה שואלת על זמן: היום הראשון שהיא שואלת עליו, YYYY-MM-DD", Tool.WHEN),
                "to" to Tool.string("רק אם השאלה שואלת על זמן: היום האחרון שהיא שואלת עליו, YYYY-MM-DD", Tool.WHEN),
            ),
            Tool.Kind.READ,
        ) { a ->
            searches++
            val reply = listOf("מילים" to a.optString("words"), "מי" to a.optString("who"), "מתי" to listOf(a.optString("from"), a.optString("to")).filter { it.isNotBlank() }.joinToString(" עד "))
                .joinToString("\n") { (k, v) -> "$k: ${v.ifBlank { "0" }}" }
            val q = Search.parse(reply, names, question)
            last = q
            val found = Search.find(items, q, now.toInstant().toEpochMilli(), now.zone)
            if (found.isNotEmpty()) best = q to found.size
            if (found.isEmpty()) "לא נמצא דבר" else "נמצאו ${found.size}:\n" + found.take(5).joinToString("\n") { i ->
                "- ${i.task.what}" + ((i.task.at ?: i.task.due)?.let { " · " + Dates.day(it) } ?: "") +
                    (i.person.takeIf { it != io.github.tpinchasi.perfectspouse.Reminders.SELF }?.let { " · $it" } ?: "")
            }
        }
        val (_, user) = Search.prompt(question, now, people)
        val context = user.substringBefore("\n\nכתוב בדיוק")
        // At once: it explained its plan first, 200-400 tokens (the Mac, 6.11.2026), half a minute on the phone.
        val instruction = "\n\nקרא לכלי search מיד, בלי להסביר קודם. ב-words כמה מילים בבת אחת: מה שהוא מחפש, וגם מילים קרובות שעשויות להיות כתובות במקומן. ימים — רק אם השאלה שואלת על זמן; who — אם היא על מישהו מהרשימה. " +
            "אם לא נמצא דבר, נסה פעם אחת במילים אחרות או בלי חלק מהן. אחרי שמצאת, או אחרי שני חיפושים, כתוב במשפט אחד קצר מה נמצא."
        val out = AgentRuntime(model, CARD.copy(budget = Budget(3, 200, 40)), listOf(tool))
            .run(task("search"), "אתה מחפש בשביל המשתמש במשימות ובאירועים שלו. כתוב בעברית בלבד.", context + instruction)
        val q = best?.first ?: last
        return SearchResult(q, best?.second ?: 0, out, searches)
    }

    // ---- A question in help (Help).

    data class HelpResult(val answer: String?, val outcome: AgentRuntime.Outcome, val topics: List<String>)

    /** `question` about the app: the model looks in help (get_help) and answers only from what it found. */
    fun help(model: ToolModel, question: String): HelpResult {
        val seen = linkedSetOf<String>()
        val tool = Tool(
            "get_help",
            "מחפש בקטעי העזרה של האפליקציה. מחזיר עד 3 קטעים.",
            Tool.params(listOf("words"), "words" to Tool.string("מילים מהשאלה, ומילים קרובות שעשויות להיות כתובות בעזרה")),
            Tool.Kind.READ,
        ) { a ->
            val topics = Help.search(a.getString("words") + " " + question)
            topics.forEach { seen += it.title }
            if (topics.isEmpty()) "לא נמצא דבר" else topics.joinToString("\n\n") { "## ${it.title}\n${it.body}" }
        }
        val (system, _) = Help.prompt(question, emptyList())
        val user = "השאלה: $question\n\nקרא לכלי get_help מיד, בלי להסביר קודם, וענה רק ממה שחזר."
        val out = AgentRuntime(model, CARD, listOf(tool)).run(task("help"), system, user)
        // Only an answer from what it found: none without a search that found something.
        val answer = out.text.takeIf { out.ok && seen.isNotEmpty() && it.isNotBlank() }
        return HelpResult(answer, out, seen.toList())
    }
}
