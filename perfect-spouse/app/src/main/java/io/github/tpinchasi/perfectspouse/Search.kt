package io.github.tpinchasi.perfectspouse

import android.content.Context
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Finding a task or an event by what the user types or says (asked for,
 * 20.10.2026; ui/SearchScreen.kt): as it's typed, by its words, each in any
 * of its forms ("לנועה", "הרופא", "שיניים"); asked as a question ("מה יש לי
 * עם נועה בשבוע הבא?", "מתי התור לרופא שיניים?"), read by the summary model
 * into words, someone and days (Search.prompt), with tasks or events if it
 * says so (kindAsked), and found by those.
 * Everything stays on the phone.
 */
object Search {
    /** What the model made of a question: `words` to look for (phrases, any of
     *  them; none: by the rest), whom (any of them), the days asked about, task or event. */
    data class Query(
        val words: List<String> = emptyList(),
        val people: List<String> = emptyList(),
        val from: LocalDate? = null,
        val to: LocalDate? = null,
        val event: Boolean? = null,
    ) {
        val isEmpty: Boolean get() = words.isEmpty() && people.isEmpty() && from == null && event == null
    }

    // ---- Words, in their forms.

    /** Hebrew's small words: in a question, not what's looked for. */
    private val SMALL = setOf(
        "את", "של", "על", "עם", "לא", "זה", "יש", "אני", "גם", "או", "כל", "אם", "מה", "מתי", "איפה", "האם", "לי", "שלי", "היה",
        "צריך", "צריכה", "אצל", "אצלי", "משהו", "איזה", "אילו", "כמה", "יהיה", "ביום",
    )

    private fun finals(s: String) = s.replace('ך', 'כ').replace('ם', 'מ').replace('ן', 'נ').replace('ף', 'פ').replace('ץ', 'צ')

    /** A word's forms: as it is, without up to two of ו ה ב ל מ ש כ before
     *  it, without "ים"/"ות" after ("לנועה" → נועה, "השיניים" → שיני), and
     *  without a last ה or ת ("אסיפה" and "אסיפת הורים" alike: the question
     *  "מתי אסיפת ההורים?" ranked it below weaker matches, 21.10.2026). */
    internal fun forms(word: String): Set<String> {
        val w = finals(word.lowercase())
        val bare = mutableListOf(w)
        var rest = w
        repeat(2) { if (rest.length > 3 && rest[0] in "והבלמשכ") { rest = rest.drop(1); bare += rest } }
        val plural = bare.flatMap { listOf(it) + if (it.length > 4 && (it.endsWith("ימ") || it.endsWith("ות"))) listOf(it.dropLast(2)) else emptyList() }
        return (plural + plural.filter { it.length > 3 && (it.endsWith("ה") || it.endsWith("ת")) }.map { it.dropLast(1) }).toSet()
    }

    internal fun words(text: String): List<String> =
        text.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length > 1 }

    /** `word` is in `text` (its words' forms): the same, or the start of one ("רופ" in "רופא", as it's typed). */
    private fun has(text: List<Set<String>>, word: String): Boolean {
        val f = forms(word)
        return text.any { other -> other.any { o -> o in f || f.any { it.length >= 3 && o.startsWith(it) } } }
    }

    /** What an item is found by: what it says, its parts', and whose it is. */
    private fun text(item: People.Item): List<Set<String>> =
        words(item.task.what + " " + item.parts.joinToString(" ") { it.what } + " " + item.person.takeIf { it != Reminders.SELF }.orEmpty())
            .map(::forms)

    // ---- As it's typed.

    /** The items with every word typed (each in any of its forms), soonest first. */
    fun byWords(items: List<People.Item>, typed: String, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): List<People.Item> {
        val asked = words(typed).filter { it !in SMALL }
        if (asked.isEmpty()) return emptyList()
        return order(items.filter { item -> text(item).let { t -> asked.all { has(t, it) } } }.map { it to 0 }, now, zone)
    }

    // ---- A question, by the model.

    /** The items that fit `q`: of that kind, someone's, on those days; by how
     *  many of its words they have (with nothing else asked, at least one). */
    fun find(items: List<People.Item>, q: Query, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): List<People.Item> {
        if (q.isEmpty) return emptyList()
        val fit = items.filter { item ->
            val t = item.task
            (q.event == null || t.event == q.event) &&
                (q.people.isEmpty() || q.people.any { p -> item.person == p || words(p).all { has(text(item), it) } }) &&
                (q.from == null || (t.at ?: t.due)?.let { ms ->
                    val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
                    !day.isBefore(q.from) && !day.isAfter(q.to ?: q.from)
                } == true)
        }
        val scored = fit.map { item -> item to score(text(item), q.words) }
        // Words (and a kind) only: what has none of them isn't it. With someone or days, they only
        // rank: the model adds words of its own ("סוף שבוע", "פעילות" for the weekend's, 20.10.2026).
        val byWords = q.people.isEmpty() && q.from == null
        return order(if (byWords) scored.filter { it.second > 0 } else scored, now, zone)
    }

    /** How many of `phrases` are in the item: a phrase, all its words. */
    private fun score(text: List<Set<String>>, phrases: List<String>): Int =
        phrases.count { p -> words(p).filter { it !in SMALL }.let { ws -> ws.isNotEmpty() && ws.all { has(text, it) } } }

    /** The best first; then open before done, what's ahead soonest first, without a day, then past, latest first. */
    private fun order(scored: List<Pair<People.Item, Int>>, now: Long, zone: ZoneId): List<People.Item> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        return scored.sortedWith(
            compareByDescending<Pair<People.Item, Int>> { it.second }
                .thenBy { it.first.task.done || it.first.task.cancelled }
                .thenBy { p ->
                    val ms = p.first.task.at ?: p.first.task.due
                    when {
                        ms == null -> 1
                        ms >= today -> 0
                        else -> 2
                    }
                }
                .thenBy { p -> (p.first.task.at ?: p.first.task.due)?.let { if (it >= today) it else -it } ?: 0L },
        ).map { it.first }
    }

    private val DAY = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd", Locale.forLanguageTag("he"))

    fun prompt(question: String, now: ZonedDateTime, people: List<Pair<String, String>>): Pair<String, String> {
        val system = "אתה מבין מה המשתמש מחפש במשימות ובאירועים שלו. כתוב בעברית בלבד."
        val list = if (people.isEmpty()) "אין" else people.joinToString("; ") { (n, who) -> if (who.isEmpty()) n else "$n ($who)" }
        val today = now.toLocalDate()
        val sunday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        val tomorrow = today.plusDays(1)
        val user = """היום: ${now.format(DAY)}.
השבוע: $sunday עד ${sunday.plusDays(6)}. סוף השבוע: ${sunday.plusDays(5)} עד ${sunday.plusDays(6)}. השבוע הבא: ${sunday.plusDays(7)} עד ${sunday.plusDays(13)}. החודש: ${today.withDayOfMonth(1)} עד ${today.withDayOfMonth(today.lengthOfMonth())}.
האנשים והקבוצות שלי: $list

המשתמש כתב או אמר (אם אמר — תמלול אוטומטי, ייתכנו בו מילים שגויות):
"${VoiceReminder.annotate(question, now)}"

כתוב בדיוק שלוש שורות, כל אחת עם הכותרת שלה, בלי שום דבר נוסף:
מילים: מה שצריך להופיע במשימה או באירוע שהוא מחפש, מופרד בפסיקים, וגם מילים קרובות שעשויות להיות כתובות במקומן (ל"רופא שיניים" גם "שיניים", "רופא", "תור"). בלי השמות שברשימה (שם של מישהו שלא ברשימה — כן), בלי ימים ותאריכים, ובלי מילים כמו "משימה", "אירוע", "תזכורת", "יש לי". 0 אם הוא לא מחפש משהו מסוים.
מי: השם, כפי שהוא ברשימה, של מי שהחיפוש עליו או איתו (כמה — מופרדים בפסיקים); או 0.
מתי: YYYY-MM-DD עד YYYY-MM-DD — הימים שהוא שואל עליהם (יום אחד: אותו תאריך פעמיים); או 0 אם לא שאל על זמן. ליד מילים כמו "מחר" או "ביום שלישי" כתוב בסוגריים מרובעים התאריך שלהן — העתק אותו משם.

לדוגמה, ל"מה יש לי מחר [$tomorrow]?":
מילים: 0
מי: 0
מתי: $tomorrow עד $tomorrow

ול"מתי צריך לשלם את הארנונה":
מילים: ארנונה, לשלם, תשלום, עירייה
מי: 0
מתי: 0"""
        return system to user
    }

    private val DATE = Regex("""\d{4}-\d{2}-\d{2}""")

    /**
     * Tasks or events, if the question says so ("אילו אירועים יש לי…",
     * "משימות לשבוע הזה"); null: both. From the words, not the model: asked,
     * it made "מתי החתונה של יעל" events only (the gift to buy for it, a
     * task, gone) and "אילו אירועים" both (20.10.2026).
     */
    fun kindAsked(question: String): Boolean? {
        val events = Regex("""(?:^|[^\p{L}])(?:ה|ו|ב|ל)?(?:אירוע|אירועים)(?:$|[^\p{L}])""").containsMatchIn(question)
        val tasks = Regex("""(?:^|[^\p{L}])(?:ה|ו|ב|ל)?(?:משימה|משימות)(?:$|[^\p{L}])""").containsMatchIn(question)
        return if (events == tasks) null else events
    }

    /** The model's three lines, and the kind the question asks for, as a
     *  query; what it got wrong (a name not listed, a date not a date) left out. */
    fun parse(reply: String, people: Collection<String>, question: String = ""): Query {
        val lines = reply.replace("**", "").lines().map { it.trim() }
        fun field(name: String) = lines.firstOrNull { it.startsWith(name) && it.removePrefix(name).trimStart().startsWith(":") }
            ?.substringAfter(":")?.trim()?.takeUnless { Chats.isNothing(it) || it == "0" || it.isEmpty() }
        val words = field("מילים")?.split(Regex("""\s*[,،;]\s*"""))?.map { it.trim().trim('"', '״', '.') }
            ?.filter { it.isNotEmpty() && it != "0" }?.distinct().orEmpty()
        // "נועה, איתי" (with the children): either.
        val whom = field("מי")?.split(Regex("""\s*[,،;]\s*"""))?.mapNotNull { VoiceReminder.personFor(it, people) }?.distinct().orEmpty()
        val dates = field("מתי")?.let { w -> DATE.findAll(w).mapNotNull { runCatching { LocalDate.parse(it.value) }.getOrNull() }.toList() }.orEmpty()
        val (from, to) = when {
            dates.isEmpty() -> null to null
            else -> dates.min() to dates.max()
        }
        return Query(words, whom, from, to, kindAsked(question))
    }

    /** Whom the items are with, and who they are ("אשתי"), for the prompt: the people and groups that have any. */
    fun people(context: Context, items: List<People.Item>): List<Pair<String, String>> =
        items.map { it.person }.filter { it != Reminders.SELF }.distinct().sorted().take(60).map { name ->
            val p = Profiles.load(context, name)
            name to p.relationship.ifBlank { p.about }.replace('\n', ' ').trim().take(40)
        }

    /** `question` read by the summary model; null while it isn't in yet. */
    fun understand(context: Context, question: String, items: List<People.Item>, now: ZonedDateTime = ZonedDateTime.now()): Query? {
        val file = Models.summaryModelFile(context) ?: return null
        val people = people(context, items)
        val s = Summarizer(context, file, Device.summaryThreads())
        // Today's, or the Assistant's (agents, a beta in מתקדם).
        return io.github.tpinchasi.perfectspouse.agents.Agents.search(context, s, question, items) {
            val (system, user) = prompt(question, now, people)
            parse(s.ask(system, user, maxTokens = 100), people.map { it.first }, question)
        }
    }
}
