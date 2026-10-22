package io.github.tpinchasi.perfectspouse

/**
 * "רק מה שביקשתי לדעת" (ContactProfile.Show.ALERT; "רק התראה על מה שחשוב
 * לי" until 22.10.2026, when its notification went): for a chat where
 * only one thing matters, in the user's own words in "מה חשוב לך לדעת"
 * (ContactProfile.focus): anything ("תשלומים", "מי מוכר אופניים", "כשמזכירים
 * את איתי"; first asked for "רק התראה על שיח אלים", הגשש העצל, 15.10.2026).
 * Its messages aren't summarized: the summary model is asked, on its own,
 * which messages are about that. Those messages are the summary, on their
 * page; nothing else is kept, no reminders or events, and nothing is
 * notified (only tasks and events created are, and reminders).
 *
 * Asked as part of the summary ("focus on…"), the model left some of them
 * out: a summary is a few points. Asked on its own to copy them, it still
 * dropped one of four when the messages came twice (8 of 8, llama.cpp,
 * 15.10.2026). Asked for the numbers of the messages, it found all of them,
 * with none wrong; and the messages are then quoted as they were written.
 */
object Watch {
    /** The summary's heading, above the messages found. */
    const val HEADING = "**מה שביקשת לדעת:**"
    /** Chars of messages per question: a long chat is asked about in parts. */
    private const val PART_CHARS = 6000
    /** The answer is numbers: "1, 3, 6, 7". */
    private const val MAX_OUTPUT_TOKENS = 200

    /** The user's words ask to be told only of something ("רק התראה על…",
     *  "תודיע לי כש…", "תעדכן אותי אם…", "רק כש…"). */
    fun asksForAlert(focus: String): Boolean =
        Regex("""התרא|להתריע|תתריע|תודיע|תודיעי|להודיע לי|תעדכן|תעדכני|לעדכן אותי|רק\s+כש|רק\s+אם|(?i:\balert|\bnotify|\blet me know|\btell me (?:when|if))""").containsMatchIn(focus)

    /** "על מה להזכיר לך": nothing ("בלי התראות", "לא להזכיר כלום", "אל תזכיר לי"). */
    fun saysNone(remind: String): Boolean {
        val t = remind.trim().trimEnd('.', '!', ' ').replace(Regex("""\s+"""), " ")
        if (t.isEmpty()) return false
        return Regex(
            """^(?:(?:לא|בלי|אל|אין)\s+(?:צריך\s+|צורך\s+ב?)?(?:להזכיר|תזכיר|תזכירי|תזכורות|תזכורת|התראות|התראה|להתריע|לשלוח\s+התראות)(?:\s+(?:לי|בכלל|כלום|על\s+כלום|על\s+שום\s+דבר|מהקבוצה|מהם|ממנה|ממנו))*|כלום|שום\s+דבר|אף\s+אחד|0|(?i:none|nothing|no\s+(?:reminders|notifications)))$""",
        ).matches(t)
    }

    /** "בלי התראות": no notifications either, not only no reminders. */
    fun saysNoNotifications(remind: String): Boolean = saysNone(remind) && Regex("""התרא|להתריע|(?i:notif)""").containsMatchIn(remind)

    /** The question, about `numbered` (messages "N. מי: מה", and their days). */
    fun prompt(focus: String, chat: Chat, numbered: List<String>): Pair<String, String> {
        val system = "אתה עובר על הודעות וואטסאפ ומוצא בהן בדיוק את מה שהמשתמש ביקש לדעת. כתוב בעברית בלבד."
        val where = if (chat.group) "בקבוצה \"${chat.name}\"" else "עם ${chat.name}"
        val user = """ההודעות $where, ממוספרות:
${numbered.joinToString("\n")}

מה שביקשתי לדעת: "${focus.trim().replace('\n', ' ')}".
עבור על כל ההודעות, אחת אחת, וכתוב את המספרים של כל ההודעות שזה מה שיש בהן, מופרדים בפסיקים, בלי לדלג על אף אחת. בלי שום דבר נוסף. אם אין — 0."""
        return system to user
    }

    /** The dates added for the model ("מחר [2026-10-16]"): not in a quote. */
    private val ADDED_DATE = Regex("""\s*\[\d{4}-\d{2}-\d{2}(?:[ T]\d{1,2}:\d{2})?]""")

    /** `part`'s messages numbered from 1 ("3. אבי: …"; a day's line as it is), and each number's message, as written. */
    internal fun numbered(part: List<String>): Pair<List<String>, Map<Int, String>> {
        val byNumber = LinkedHashMap<Int, String>()
        val out = part.map { l ->
            if (l.startsWith("---")) l else (byNumber.size + 1).let { n -> byNumber[n] = l.replace(ADDED_DATE, ""); "$n. $l" }
        }
        return out to byNumber
    }

    /** The messages the answer's numbers point to ("1, 3, 6"); none for "0". */
    internal fun picked(reply: String, byNumber: Map<Int, String>): List<String> {
        if (Chats.isNothing(reply.trim())) return emptyList()
        return Regex("""\d+""").findAll(reply).mapNotNull { byNumber[it.value.toIntOrNull()] }.distinct().toList()
    }

    /** `lines` (Chats.summaryInput's) in parts of at most [PART_CHARS], each with its day. */
    internal fun parts(lines: List<String>): List<List<String>> {
        val out = mutableListOf<MutableList<String>>()
        var day: String? = null
        var size = 0
        for (l in lines) {
            if (l.startsWith("---")) day = l
            if (out.isEmpty() || size + l.length > PART_CHARS && out.last().any { !it.startsWith("---") }) {
                out += mutableListOf<String>().also { p -> if (!l.startsWith("---")) day?.let { p += it } }
                size = 0
            }
            out.last() += l
            size += l.length + 1
        }
        return out
    }

    /** What the messages in `lines` say about `focus`: every one found, part by part, with `s`. */
    fun ask(s: Summarizer, focus: String, chat: Chat, lines: List<String>, progress: (Float) -> Unit = {}): List<String> {
        val ps = parts(lines)
        return ps.flatMapIndexed { i, part ->
            progress(i.toFloat() / ps.size)
            val (lines, byNumber) = numbered(part)
            val (system, user) = prompt(focus, chat, lines)
            picked(s.ask(system, user, MAX_OUTPUT_TOKENS, Summarizer.CONTEXT_TOKENS), byNumber)
        }.distinct()
    }

    /** The summary kept for those messages: what was found, or that nothing was. */
    fun summaryText(found: List<String>): String =
        if (found.isEmpty()) "אין בהודעות האלה מה שביקשת לדעת."
        else HEADING + "\n" + found.joinToString("\n") { "- $it" }

    /** What a summary (summaryText's, or a call's with it on top) found. */
    fun found(text: String): List<String> {
        if (!text.startsWith(HEADING)) return emptyList()
        return text.removePrefix(HEADING).lines().map { it.trim() }.takeWhile { it.isEmpty() || it.startsWith("- ") }
            .filter { it.startsWith("- ") }.map { it.removePrefix("- ").trim() }
    }
}
