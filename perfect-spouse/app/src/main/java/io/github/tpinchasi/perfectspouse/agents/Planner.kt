package io.github.tpinchasi.perfectspouse.agents

import org.json.JSONObject

/**
 * The Planner agent (A2A design, 5.11.2026): a chat's summary written by
 * Gemma, with its events, reminders and changes made as tool calls
 * (propose_*) rather than lines the app reads back.
 *
 * It's given today's prompt whole (Summarizer.chatPrompt: the same rules for
 * whose a reminder is, what's an event, which dates), with one instruction
 * added: the items go through the tools, then the rest is written. Its
 * proposals are then written as today's reply ([reply]), so everything after
 * the model — Chats.parseTasks, Misheard, MessageTasks, SavedChanges, Lists,
 * Shopping, Dedup: the Checker — runs as it does today, and the two can be
 * compared item for item (the user's: "measure latency and accuracy compared
 * to current code").
 *
 * Gemma only called the tools when told to call them first and write after
 * their results (the Mac's llama-server, 5.11.2026); asked to write the
 * summary and then call them, it wrote the items as text.
 */
object Planner {
    val CARD = AgentCard(
        name = "planner",
        version = "1",
        skills = listOf(Skill("plan-chat", "a chat's summary, and what to save from it")),
        tools = listOf("propose_event", "propose_task", "propose_change"),
        // The phone writes 14-16 tokens a second: a summary and a dozen calls fit in 1100, as today's reply.
        budget = Budget(turns = 3, outputTokens = 1100, seconds = 300),
    )

    data class Event(val what: String, val start: String?, val end: String?, val why: String?)
    data class Task(val who: String, val what: String, val due: String?, val repeat: String?, val why: String?)
    data class Change(val number: Int, val cancel: Boolean, val at: String?)

    class Proposals {
        val events = mutableListOf<Event>()
        val tasks = mutableListOf<Task>()
        val changes = mutableListOf<Change>()
        val count get() = events.size + tasks.size + changes.size
    }

    /** The tools, recording into `p`; `saved`: how many saved items the input numbers (0: no changes asked). */
    fun tools(p: Proposals, saved: Int): List<Tool> {
        fun opt(a: JSONObject, k: String) = a.optString(k, "").trim().takeIf { it.isNotEmpty() && !a.isNull(k) && it != "0" }
        val list = mutableListOf(
            Tool(
                "propose_event",
                "אירוע אחד, מהסוג שבחלק \"אירועים\" ולפי הכללים שלו.",
                Tool.params(
                    listOf("what", "why"),
                    "what" to Tool.string("מה, של מי ואיפה"),
                    "when" to Tool.string("YYYY-MM-DD HH:MM, או YYYY-MM-DD בלי שעה; רק אם נכתב", Tool.WHEN),
                    "until" to Tool.string("סיומו, לאירוע של כמה ימים", Tool.WHEN),
                    "why" to Tool.string("על סמך מה, עד 10 מילים"),
                ),
                Tool.Kind.PROPOSE,
            ) { a ->
                p.events += Event(a.getString("what").trim(), opt(a, "when"), opt(a, "until"), opt(a, "why"))
                RECORDED.format(p.count)
            },
            Tool(
                "propose_task",
                "תזכורת אחת, מהסוג שבחלק \"תזכורות\" ולפי הכללים שלו.",
                Tool.params(
                    listOf("who", "what", "why"),
                    "who" to Tool.string("מי שיעשה את זה: \"אני\", שם האדם, או \"כולם\""),
                    "what" to Tool.string("מה לעשות, כך שיובן גם לבד"),
                    "when" to Tool.string("YYYY-MM-DD HH:MM, או YYYY-MM-DD בלי שעה; רק אם נאמר", Tool.WHEN),
                    "repeats" to Tool.string("אם נאמר שזה חוזר: איך, עם השעה אם נאמרה"),
                    "why" to Tool.string("על סמך מה, עד 10 מילים"),
                ),
                Tool.Kind.PROPOSE,
            ) { a ->
                p.tasks += Task(a.getString("who").trim(), a.getString("what").trim(), opt(a, "when"), opt(a, "repeats"), opt(a, "why"))
                RECORDED.format(p.count)
            },
        )
        if (saved > 0) list += Tool(
            "propose_change",
            "פריט אחד מהרשימה הממוספרת של מה שכבר נשמר, שבוטל, זז, או שכבר אין בו צורך — לפי הכללים של \"ביטולים ושינויים\".",
            Tool.params(
                listOf("number", "change"),
                "number" to Tool.integer("המספר שלו ברשימה"),
                "change" to Tool.string("cancel: בוטל או שאין בו צורך; move: זז", enum = listOf("cancel", "move")),
                "when" to Tool.string("המועד החדש, אם זז: YYYY-MM-DD HH:MM", Tool.WHEN),
            ),
            Tool.Kind.PROPOSE,
        ) { a ->
            val n = a.get("number").toString().trim().toInt()
            val cancel = a.getString("change") == "cancel"
            val at = opt(a, "when")
            when {
                n !in 1..saved -> "error: אין פריט $n ברשימה (1 עד $saved)"
                !cancel && at == null -> "error: למה שזז צריך מועד חדש (when)"
                else -> {
                    p.changes += Change(n, cancel, at)
                    RECORDED.format(p.count)
                }
            }
        }
        return list
    }

    /** What a proposal's call is told: recorded; and, last thing it reads before writing, what's left to write
     *  (told only in the prompt, it wrote the items again as text after calling for them, every chat on the Mac, 6.11.2026). */
    private const val RECORDED = "נרשם (%d). אחרי הקריאות לכלים, כתוב רק את החלקים שאינם אירועים, תזכורות או שינויים — אותם כבר רשמת."

    /**
     * Today's prompt with its item sections asked as tool calls: the same
     * rules, without "a line each, in the form …". With the lines still asked
     * for, it wrote every chat's items again as text after calling for them,
     * and two it wrote only there (the Mac, 6.11.2026). Each change must
     * apply: [rewrites] says which didn't (a test checks none), so a change to
     * Summarizer's wording can't leave the lines asked for unnoticed.
     */
    fun agentPrompt(user: String): String = rewrite(user).first

    internal fun rewrites(user: String): List<String> = rewrite(user).second

    private val SECTION_REWRITES = listOf(
        "**אירועים:** " to "אירועים — כל אחד בקריאה ל-propose_event: ",
        ", שורה לכל אירוע, בצורה: \"- מה, של מי ואיפה | מועד | למה: על סמך מה, עד 10 מילים\"" to "",
        "**תזכורות:** " to "תזכורות — כל אחת בקריאה ל-propose_task: ",
        ", שורה לכל תזכורת — גם כמה בקשות באותו משפט, כל אחת בשורה משלה — בצורה: \"- מי: מה לעשות | מועד | למה: על סמך מה, עד 10 מילים\"" to
            " — גם כמה בקשות באותו משפט, כל אחת בקריאה משלה",
        "אם אין מועד, השמט את \"| מועד\". " to "",
        "הוסף בסוף השורה \"| חוזר: \" ואיך" to "כתוב ב-repeats איך",
    )
    private val CHANGE_REWRITES = listOf(
        "**ביטולים ושינויים:** " to "ביטולים ושינויים — כל אחד בקריאה ל-propose_change: ",
        ": שורה לכל אחד, בצורה \"- בוטל: מספר\" (גם למה שכבר אין בו צורך) או \"- זז: מספר | מועד חדש\"" to
            ": cancel (גם למה שכבר אין בו צורך) או move עם המועד החדש",
    )
    private const val NONE = "אם אין — \"0\"."

    /** The prompt rewritten, and the rewrites that found nothing to change. */
    private fun rewrite(user: String): Pair<String, List<String>> {
        val missing = mutableListOf<String>()
        val changes = "**ביטולים ושינויים:**" in user
        var out = user
        for ((from, to) in SECTION_REWRITES + if (changes) CHANGE_REWRITES else emptyList()) {
            if (from !in out) missing += from else out = out.replace(from, to)
        }
        // An item section's "none" is no call; the notes' stays "0".
        out = out.lines().joinToString("\n") { l ->
            if (ITEM_SECTIONS.any { l.startsWith(it) } && NONE in l) l.replace(NONE, "אם אין — אל תקרא לכלי.") else l
        }
        return out to missing
    }

    /** What's added to today's prompt: the items through the tools, first; then the rest. */
    fun instruction(changes: Boolean): String {
        val tools = "propose_event לכל אירוע, propose_task לכל תזכורת" + if (changes) ", propose_change לכל ביטול או שינוי" else ""
        val sections = if (changes) "\"אירועים\", \"תזכורות\" ו\"ביטולים ושינויים\"" else "\"אירועים\" ו\"תזכורות\""
        return "\n\nאת $sections אל תכתוב בתשובה. קודם קרא לכלים, מיד ובלי להסביר — $tools — קריאה אחת לכל פריט, לפי אותם כללים; " +
            "אם אין כאלה, אל תקרא לאף כלי. אחרי שתקבל את התשובות של הכלים, כתוב את שאר החלקים בלבד."
    }

    private val ITEM_SECTIONS = listOf("אירועים", "תזכורות", "משימות", "ביטולים ושינויים", "Events", "Reminders", "Tasks", "Changes")
    private val HEADING = Regex("""^\s*[#*]*\s*([^*:#]{2,30}?)\s*:?\s*\*\*""")

    /** `text` without sections of items it wrote anyway, and whether it had any. */
    fun withoutItemSections(text: String): Pair<String, Boolean> {
        val out = mutableListOf<String>()
        var dropping = false
        var dropped = false
        for (l in text.lines()) {
            val h = HEADING.find(l)?.groupValues?.get(1)?.trim()
            if (h != null) {
                dropping = ITEM_SECTIONS.any { h.startsWith(it, ignoreCase = true) }
                if (dropping) dropped = true
            }
            if (!dropping) out += l
        }
        return out.joinToString("\n").trim() to dropped
    }

    /**
     * The model's text with its proposals as today's reply's sections
     * (Summarizer's EVENTS_HE, REMINDERS_HE, CHANGES_HE: "- what | when |
     * למה: why", "- who: what | when | חוזר: how | למה: why", "- בוטל: n"),
     * for Chats.parseTasks, parseChanges and parseNotes to read as they do today.
     */
    fun reply(text: String, p: Proposals): String = buildString {
        append(withoutItemSections(text).first)
        append("\n\n**אירועים:**\n")
        if (p.events.isEmpty()) append("0\n")
        p.events.forEach { e ->
            append("- ").append(e.what.replace("|", "/"))
            e.start?.let { append(" | ").append(it).append(e.end?.let { end -> " עד $end" }.orEmpty()) }
            e.why?.let { append(" | למה: ").append(it.replace("|", "/")) }
            append('\n')
        }
        append("\n**תזכורות:**\n")
        if (p.tasks.isEmpty()) append("0\n")
        p.tasks.forEach { t ->
            append("- ").append(t.who.replace(":", "").replace("|", "/")).append(": ").append(t.what.replace("|", "/"))
            t.due?.let { append(" | ").append(it) }
            t.repeat?.let { append(" | חוזר: ").append(it.replace("|", "/")) }
            t.why?.let { append(" | למה: ").append(it.replace("|", "/")) }
            append('\n')
        }
        if (p.changes.isNotEmpty()) {
            append("\n**ביטולים ושינויים:**\n")
            p.changes.forEach { c -> append(if (c.cancel) "- בוטל: ${c.number}\n" else "- זז: ${c.number} | ${c.at}\n") }
        }
    }.trim()

    data class Result(val reply: String, val outcome: AgentRuntime.Outcome, val proposals: Proposals, val wroteItems: Boolean)

    /** A chat's summary by the Planner: today's `system` and `user` prompt, `saved` items numbered in it. Null reply if it failed. */
    fun chat(model: ToolModel, contextId: String, system: String, user: String, saved: Int): Result {
        val p = Proposals()
        val task = A2aTask("t-" + System.currentTimeMillis().toString(36), contextId, CARD.name)
        val out = AgentRuntime(model, CARD, tools(p, saved)).run(task, system, agentPrompt(user) + instruction(saved > 0))
        val wrote = out.ok && withoutItemSections(out.text).second
        if (out.ok) task.artifacts += Artifact("summary", listOf(Part.Text(out.text)))
        return Result(if (out.ok) reply(out.text, p) else "", out, p, wrote)
    }
}
