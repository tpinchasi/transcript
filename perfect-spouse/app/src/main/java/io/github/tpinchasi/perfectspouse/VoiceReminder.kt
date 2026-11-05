package io.github.tpinchasi.perfectspouse

import android.content.Context
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A reminder the user says ("תזכיר לי מחר בשמונה להתקשר לאמא"): recorded
 * (ui/VoiceReminder.kt), written down by the speech model, then read by the
 * summary model for what, when and whom it's about, shown to confirm or fix,
 * and saved: on that person's page if one of the people followed is named,
 * else with the user's own reminders ([Reminders.SELF]).
 */
object VoiceReminder {
    /** How long a reminder may be. */
    const val MAX_SECONDS = 30
    /** Shorter than this is a tap by mistake. */
    const val MIN_SECONDS = 1

    /** What was understood: `person` is one of the people followed, or null (the user's own). */
    /** `repeat`: said to repeat ("כל יום ראשון"), read from the words themselves (Repeat.parse). */
    /** `event`: what the model made of it (true an event, false a task; null: it didn't say). */
    data class Draft(val what: String, val due: Long?, val timed: Boolean, val person: String?, val heard: String, val repeat: Repeat? = null, val event: Boolean? = null)

    /**
     * Whisper's window for a recording `samples` long (16kHz): its length
     * plus 5 seconds, at 50 per second, rather than the 30 seconds whisper
     * always takes; 0 (all 30) from 25 seconds on. On the S25 Ultra, 2–10
     * seconds were written down 2.4–3.6x faster (2.4–4.6s instead of
     * 6.8–10.1s), with the same words for reminders said (17.10.2026).
     * Cut to the length alone, it says the same thing over and over; with
     * twice the length, a 2-second recording lost a word.
     */
    fun window(samples: Int, rate: Int = PcmFile.RATE): Int {
        val ctx = (samples.toLong() * 50 + rate - 1) / rate + 250
        return if (ctx >= 1500) 0 else ctx.toInt()
    }

    /** The recording, written down (the built-in Hebrew speech model). */
    fun transcribe(context: Context, pcm: PcmFile): String {
        val model = Models.speech(context) ?: error("no speech model")
        val p = Pipeline(context)
        val h = p.openWhisper(model, onScreen = true)
        try {
            return p.transcribePiece(h, pcm.read(0, pcm.size), 0.0, Settings.load(context), Device.transcriptionThreads(), window(pcm.size)) {}
                .joinToString(" ") { it.text.trim() }.trim()
        } finally {
            p.closeWhisper(h)
        }
    }

    /** What was heard, misheard words repaired where they can be (Misheard); as heard without the models. */
    fun repaired(context: Context, heard: String): String {
        val file = Models.summaryModelFile(context) ?: return heard
        return Misheard.heard(context, Summarizer(context, file, Device.voiceThreads()), heard)
    }

    /** What was said, read for a reminder by the summary model; without
     *  it (still downloading), the words as they are, to fix by hand. */
    fun understand(context: Context, heard: String, now: ZonedDateTime = ZonedDateTime.now()): Draft {
        val people = people(context)
        val file = Models.summaryModelFile(context) ?: return Draft(heard, null, false, null, heard)
        val (system, user) = prompt(heard, now, people)
        val reply = Summarizer(context, file, Device.voiceThreads()).ask(system, user)
        return parse(reply, people.map { it.first }, heard, now.zone, now)
    }

    /** The people followed (not services, not groups: "Noa's dentist" went
     *  on her class's group), with who they are ("אשתי"), for the prompt. */
    fun people(context: Context): List<Pair<String, String>> {
        val settings = Settings.load(context)
        val services = People.services(context).map { it.name }.toSet()
        return settings.autoContacts.keys.filter { it !in services && !Chats.isGroup(context, it) }.sorted().map { name ->
            val p = Profiles.load(context, name)
            name to p.relationship.ifBlank { p.about }.replace('\n', ' ').trim()
        }
    }

    /** Said for a list ("תוסיף לרשימה חלב", "לרשימת השיפוץ להזמין חשמלאי"), not as a reminder. */
    fun forList(heard: String, lists: List<FixedList> = emptyList()): Boolean =
        Regex("""לרשימ|רשימת\s+(?:ה)?קניות""").containsMatchIn(heard) || listNamed(heard, lists) != null

    /**
     * The user's own list (Lists) named after "רשימה" ("לרשימת השיפוץ",
     * "לרשימה של שיפוצים", "ברשימת לפני שבת"); null: none, the shopping
     * list's. Every "לרשימ" went to the shopping list, a renovation list's
     * task too (20.10.2026). The most words of its name win.
     */
    fun listNamed(heard: String, lists: List<FixedList>): FixedList? {
        if (lists.isEmpty()) return null
        val tails = Regex("""רשימ(?:ה|ת)\s+(?:של\s+)?([^\n]*)""").findAll(heard).map { m ->
            m.groupValues[1].split(Regex("""[\s,.:;!?״"׳']+""")).filter { it.isNotEmpty() }
        }.toList()
        return lists.map { l ->
            val name = l.name.split(Regex("""[\s,.:;!?״"׳'\-]+""")).filter { it.length > 1 }
            l to tails.maxOfOrNull { words -> words.take(name.size + 1).count { w -> name.any { sameWord(it, w) } } }.let { it ?: 0 }
        }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }

    /** "השיפוץ", "שיפוצים" and "שיפוץ" alike: without "ה" before, "ים"/"ות" after, final letters. */
    internal fun sameWord(a: String, b: String): Boolean {
        fun forms(w: String): Set<String> {
            val s = w.replace('ך', 'כ').replace('ם', 'מ').replace('ן', 'נ').replace('ף', 'פ').replace('ץ', 'צ')
            val bare = if (s.length > 3 && s.startsWith("ה")) listOf(s, s.substring(1)) else listOf(s)
            return bare.flatMap { listOf(it) + if (it.length > 4 && (it.endsWith("ימ") || it.endsWith("ות"))) listOf(it.dropLast(2)) else emptyList() }.toSet()
        }
        return (forms(a) intersect forms(b)).isNotEmpty()
    }

    /** The things said for a list, one per line, by the summary model ("חלב
     *  לחם ושתי חבילות ביצים" has no commas to go by): for the shopping
     *  list (`list` null) or one of the user's own; without the model, or
     *  if it found none, by commas and "ו" (Shopping.itemsIn). */
    fun listItems(context: Context, heard: String, list: String? = null): List<String> {
        val file = Models.summaryModelFile(context) ?: return Shopping.itemsIn(heard)
        val (system, user) = listPrompt(heard, list)
        val reply = Summarizer(context, file, Device.voiceThreads()).ask(system, user)
        return parseList(reply).ifEmpty { Shopping.itemsIn(heard) }
    }

    /** Tried with llama.cpp on 8 sentences, 3 times each (15.10.2026): all
     *  split as said, but "סוכר וניל" (two); the amount in the example keeps
     *  "שניים" ("חלב בלי לקטוז 2"). */
    fun listPrompt(heard: String, list: String? = null): Pair<String, String> {
        if (list != null) return ownListPrompt(heard, list)
        val system = """אתה רושם רשימת קניות שהמשתמש אומר בקול. כתוב בעברית בלבד."""
        val user = """המשתמש אמר (תמלול אוטומטי, ייתכנו בו מילים שגויות):
"$heard"

כתוב את הדברים לקנות, כל דבר בשורה משלו, כמו שנאמרו ועם הכמות אם נאמרה, בלי שום דבר נוסף. אם לא נאמר שום דבר לקנות — 0.

לדוגמה, ל"תוסיף לרשימה חלב שניים לחם ושתי חבילות ביצים":
חלב 2
לחם
שתי חבילות ביצים"""
        return system to user
    }

    /** For one of the user's own lists: what to add to it, as said, without the asking. */
    fun ownListPrompt(heard: String, list: String): Pair<String, String> {
        val system = """אתה רושם דברים שהמשתמש אומר בקול לרשימה שלו ״$list״. כתוב בעברית בלבד."""
        val user = """המשתמש אמר (תמלול אוטומטי, ייתכנו בו מילים שגויות):
"$heard"

כתוב את מה שהוא רוצה להוסיף לרשימה ״$list״, כל דבר בשורה משלו, במילים שנאמרו — בלי הבקשה עצמה ("תוסיף לרשימה…"), בלי שם הרשימה ובלי שום דבר נוסף. משימה אחת עם כמה פרטים היא שורה אחת. אם לא נאמר שום דבר להוסיף — 0.

לדוגמה, ל"תוסיף לרשימה של הטיול לארוז מגבות ולהזמין מונית לשדה בשש":
לארוז מגבות
להזמין מונית לשדה בשש"""
        return system to user
    }

    /** The model's lines: one thing each; "0" for none. */
    fun parseList(reply: String): List<String> =
        reply.lines().map { it.replace("**", "").trim().replace(Regex("""^(?:[-*•]|\d{1,2}[.)])\s*"""), "").trim() }
            .filter { it.isNotEmpty() && !Chats.isNothing(it) }.distinct()

    /** Saves it: a task (without `due`, none to ring; with it, rung then,
     *  and before it if `timed`: its time was said), or an `event` at `due`;
     *  returns where, and what, for "לבטל". */
    fun save(context: Context, d: Draft, event: Boolean = false): Pair<String, ChatTask> {
        val where = d.person ?: Reminders.SELF
        val t = if (event && d.due != null) Chats.addEvent(context, where, d.what, d.due, d.timed)
        else Chats.addTask(context, where, d.what, d.due, d.repeat, timed = d.timed)
        Jobs.changes.value++
        return where to t
    }

    private val DAY = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd", Locale.forLanguageTag("he"))

    fun prompt(heard: String, now: ZonedDateTime, people: List<Pair<String, String>>): Pair<String, String> {
        val system = """אתה רושם תזכורות שהמשתמש אומר בקול. כתוב בעברית בלבד."""
        val list = if (people.isEmpty()) "אין" else people.joinToString("; ") { (n, who) -> if (who.isEmpty()) n else "$n ($who)" }
        val tomorrow = now.toLocalDate().plusDays(1)
        val user = """עכשיו: ${now.format(DAY)}, ${now.format(DateTimeFormatter.ofPattern("HH:mm"))}.
האנשים שלי: $list

המשתמש אמר (תמלול אוטומטי, ייתכנו בו מילים שגויות):
"${annotate(heard, now)}"

כתוב בדיוק ארבע שורות, כל אחת עם הכותרת שלה, בלי שום דבר נוסף:
סוג: משימה או אירוע.
 - אירוע: משהו שקורה במועד מסוים, ושאני צריך להיות בו או לדעת שהוא קורה — פגישה, תור (לרופא, למספרה, במוסך), אסיפה, חוג או שיעור, מסיבה, יום הולדת, חתונה, טיסה, הופעה, ארוחה או ביקור, משלוח או טכנאי שמגיעים. יש לו יום, ולרוב גם שעה.
 - משימה: משהו שאני צריך לעשות — להתקשר, לקנות, לשלוח, לשלם, להזמין, לקבוע, להביא, לסדר, להחזיר, לבדוק, להזכיר למישהו. גם כשנאמרה שעה להזכיר בה, או עד מתי, זו משימה.
 - "לקבוע תור לרופא" — משימה; "יש לי תור לרופא ביום שלישי" — אירוע. "לקנות מתנה ליום ההולדת של דנה" — משימה; "יום ההולדת של דנה בשישי" — אירוע. בספק — משימה.
מה: מה אני צריך לעשות, או מה האירוע, בקצרה וכמו שנאמר (למשל "להתקשר לרופא", "להגיד לדנה ש…", "אסיפת הורים"), בלי המועד.
מתי: YYYY-MM-DD HH:MM; או YYYY-MM-DD אם נאמר יום בלי שעה; או 0 אם לא נאמר מתי — לא השעה של עכשיו. ליד מילים כמו "מחר", "ביום שלישי" או "בעוד שעה" כתוב בסוגריים מרובעים המועד שלהן — העתק אותו משם; כשכתובים שם שני תאריכים, המילה יכולה להתכוון לשניהם — בחר את זה שמתאים למה שנאמר. שעה בלי "בבוקר" או "בערב" — לפי ההיגיון: "מחר בשמונה" הוא 08:00, ו"היום בשמונה" כשהשעה כבר אחרי שמונה בבוקר הוא 20:00.
מי: השם, כפי שהוא ברשימת האנשים שלי, של מי שהתזכורת עליו או בשבילו; או 0 אם אף אחד מהרשימה.

לדוגמה, ל"תזכיר לי מחר בשמונה [$tomorrow] לקנות לחם":
סוג: משימה
מה: לקנות לחם
מתי: $tomorrow 08:00
מי: 0

ול"מחר [$tomorrow] בשבע בערב יש אסיפת הורים":
סוג: אירוע
מה: אסיפת הורים
מתי: $tomorrow 19:00
מי: 0"""
        return system to user
    }

    /** The text with dates written next to "מחר", "ביום שלישי" (as messages
     *  get them, Chats.annotateDates) and a date and time next to "בעוד שעה". */
    fun annotate(heard: String, now: ZonedDateTime): String {
        val inTime = IN.replace(Chats.annotateDates(heard, now.toLocalDate())) { m ->
            val minutes = inMinutes(m) ?: return@replace m.value
            m.value + " [" + now.plusMinutes(minutes).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + "]"
        }
        return OF_MONTH.replace(inTime) { m ->
            val day = dayNumber(m.groupValues[1]) ?: return@replace m.value
            val today = now.toLocalDate()
            // This month's, or next month's if it's gone.
            val date = (0L..2L).asSequence().map { today.withDayOfMonth(1).plusMonths(it) }
                .filter { day <= it.lengthOfMonth() }.map { it.withDayOfMonth(day) }.firstOrNull { !it.isBefore(today) }
                ?: return@replace m.value
            "${m.value} [$date]"
        }
    }

    /** "בעשרים לחודש", "ב-20 לחודש", "בחמישה עשר לחודש", "בראשון לחודש". */
    private val OF_MONTH = Regex("""(?<!\p{L})ב-?((?:\d{1,2})|(?:\p{L}+(?:\s+(?:ו?\p{L}+))?))\s+לחודש(?!\p{L})""")

    private val UNITS = mapOf(
        "אחד" to 1, "אחת" to 1, "ראשון" to 1, "שניים" to 2, "שתיים" to 2, "שני" to 2, "שלושה" to 3, "שלוש" to 3, "שלישי" to 3,
        "ארבעה" to 4, "ארבע" to 4, "רביעי" to 4, "חמישה" to 5, "חמש" to 5, "חמישי" to 5, "שישה" to 6, "שש" to 6, "שישי" to 6,
        "שבעה" to 7, "שבע" to 7, "שביעי" to 7, "שמונה" to 8, "שמיני" to 8, "תשעה" to 9, "תשע" to 9, "תשיעי" to 9,
    )

    /** 1–31 from digits or words: "20", "עשרים", "עשרים וחמישה", "חמישה עשר", "עשירי". */
    private fun dayNumber(s: String): Int? {
        val words = s.trim().split(Regex("""\s+""")).map { it.removePrefix("ו") }
        val n = when {
            words.size == 1 && words[0].all { it.isDigit() } -> words[0].toInt()
            words.size == 1 -> when (words[0]) {
                "עשר", "עשרה", "עשירי" -> 10
                "עשרים" -> 20
                "שלושים" -> 30
                else -> UNITS[words[0]]
            }
            words.size == 2 && words[1] in setOf("עשר", "עשרה") -> UNITS[words[0]]?.plus(10)
            words.size == 2 && words[0] == "עשרים" -> UNITS[words[1]]?.plus(20)
            words.size == 2 && words[0] == "שלושים" -> UNITS[words[1]]?.plus(30)
            else -> null
        }
        return n?.takeIf { it in 1..31 }
    }

    private val NUMBERS = mapOf(
        "דקה" to 1, "שתי" to 2, "שתיים" to 2, "שלוש" to 3, "ארבע" to 4, "חמש" to 5, "עשר" to 10, "רבע" to 15,
        "עשרים" to 20, "חצי" to 30, "שלושים" to 30, "ארבעים" to 40, "שעה" to 60, "שעתיים" to 120,
    )
    /** "בעוד שעה", "בעוד שעתיים", "בעוד 20 דקות", "בעוד חצי שעה", "בעוד 3 שעות". */
    private val IN = Regex("""בעוד\s+(?:(\d+|\p{L}+)\s+)?(דקות|דקה|שעות|שעה|שעתיים)(?!\p{L})""")

    private fun inMinutes(m: MatchResult): Long? {
        val n = m.groupValues[1]
        val unit = m.groupValues[2]
        val count = when {
            n.isEmpty() -> 1
            n.all { it.isDigit() } -> n.toInt()
            else -> NUMBERS[n] ?: return null
        }
        return when (unit) {
            "דקה", "דקות" -> count.toLong()
            "שעתיים" -> 120L
            "שעה" -> if (n == "חצי") 30L else if (n == "רבע") 15L else 60L * count
            else -> 60L * count  // שעות
        }
    }

    private val DUE = Regex("""(\d{4}-\d{2}-\d{2})(?:[ T,]+(\d{1,2}:\d{2}))?""")

    /** The model's three lines ("מה: …", "מתי: …", "מי: …") as a draft;
     *  what's missing or unreadable is left out (the words heard, no date, no one). */
    fun parse(
        reply: String, people: Collection<String>, heard: String, zone: ZoneId = ZoneId.systemDefault(),
        now: ZonedDateTime = ZonedDateTime.now(zone),
    ): Draft {
        // The model sometimes leaves out the headings ("לשים את הבקבוקים בחוץ / 2026-10-15 20:00 / 0"),
        // or writes the three on one line: then they're taken in order.
        val all = reply.lines().map { it.replace("**", "").trim().trimStart('-', '*', '•', ' ') }.filter { it.isNotEmpty() }
            .let { if (it.size == 1) it[0].split(Regex("""\s*[;/|]\s*""")) else it }
        val labelled = all.any { Regex("""^(?:מה|מתי|מי|סוג)\s*:""").containsMatchIn(it) }
        // Without headings, the kind first ("אירוע / אסיפת הורים / …"): taken off, and the rest in order.
        val bareKind = all.firstOrNull()?.takeIf { !labelled && (it == "משימה" || it == "אירוע") }
        val lines = if (bareKind != null) all.drop(1) else all
        // In order only if it looks like the three: a date (or "0") second.
        val ordered = !labelled && lines.size >= 2 && lines[1].trim().let { DUE.containsMatchIn(it) || it == "0" }
        fun field(name: String, index: Int): String? = (
            when {
                labelled -> lines.firstOrNull { it.startsWith(name) && it.removePrefix(name).trimStart().startsWith(":") }?.substringAfter(":")
                ordered -> lines.getOrNull(index)
                else -> null
            }
            )?.trim()?.trim('"', '״', ' ')
        val what = field("מה", 0)?.takeIf { it.isNotBlank() && !Chats.isNothing(it) } ?: heard
        val whenText = field("מתי", 1).orEmpty()
        // Both days of a day's name said on that day (Chats.annotateDates), as Chats.settle settles
        // them: that day only if it's still ahead and what was said speaks of the day itself.
        val both = DUE.findAll(whenText).toList().takeIf { it.size == 2 && whenText.substring(it[0].range.last + 1, it[1].range.first).trim() == "או" }
        val m = both?.let { two ->
            val hour = two[0].groupValues[2].takeIf { it.isNotEmpty() }?.let { runCatching { LocalTime.parse(it.padStart(5, '0')) }.getOrNull() }
            val passed = hour != null && LocalDate.parse(two[0].groupValues[1]) == now.toLocalDate() && hour.isBefore(now.toLocalTime())
            if (!passed && Chats.saysToday(heard)) two[0] else two[1]
        } ?: DUE.find(whenText)
        val date = m?.let { runCatching { LocalDate.parse(it.groupValues[1]) }.getOrNull() }
        val time = m?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalTime.parse(it.padStart(5, '0')) }.getOrNull() }
        // "כל יום ראשון בשמונה": from the words, not the model (Repeat.parse).
        val repeat = Repeat.parse(heard)
        // "היום בשמונה" at 15:20 is 20:00, not 08:00 (the model wrote 08:00, 3 of 3 times);
        // not a repeating one, whose day the model wrote as today.
        val evening = repeat == null && time != null && date == now.toLocalDate() && time.isBefore(now.toLocalTime()) && time.hour in 1..11 &&
            time.plusHours(12).isAfter(now.toLocalTime())
        val at = if (evening) time!!.plusHours(12) else time
        val written = date?.let { d -> d.atTime(at ?: LocalTime.of(Chats.DEFAULT_HOUR, 0)).atZone(zone).toInstant().toEpochMilli() }
        // With no time said, the model sometimes wrote the time "עכשיו" gave it: saved as due that
        // very minute, the task showed as overdue ("להתקשר לרופא השיניים לקבוע תור לנועה", 19.10.2026).
        // Within two minutes of now is no time, unless "עכשיו" or "בעוד…" was said.
        val nowMs = now.toInstant().toEpochMilli()
        val due = written?.takeIf { Math.abs(it - nowMs) > 2 * 60_000L || NOW_SAID.containsMatchIn(heard) }
        val person = field("מי", 2)?.let { personFor(it, people) }
        val kind = bareKind ?: lines.firstOrNull { it.startsWith("סוג") && it.removePrefix("סוג").trimStart().startsWith(":") }?.substringAfter(":")
        val event = when {
            kind == null -> null
            kind.contains("אירוע") -> true
            kind.contains("משימה") -> false
            else -> null
        }
        // A repeating one's first time is the model's if that's ahead and on one of its days, else the next.
        val first = repeat?.first(due ?: Repeat.defaultFrom(nowMs, zone), nowMs, zone) ?: due
        return Draft(what, first, first != null && time != null && due != null, person, heard, repeat, if (repeat != null) false else event)
    }

    private val NOW_SAID = Regex("""עכשיו|בעוד""")

    /** One of `people`, as the model wrote them ("אמא", "לאמא", "חיים שלי (אשתי)"); null for "0", "אני" or no one known. */
    fun personFor(text: String, people: Collection<String>): String? {
        val t = text.substringBefore('(').filterNot { it in "‎‏⁨⁩" }.trim()
        if (t.isEmpty() || Chats.isNothing(t) || t == "אני") return null
        return people.firstOrNull { it == t } ?: people.firstOrNull { t.removePrefix("ל").removePrefix("ה") == it }
            ?: people.firstOrNull { it.length >= 2 && t.contains(it) }
    }

    /** "מחר ב-8:00", "יום ראשון 18.10": for the confirmation. */
    fun whenText(d: Draft): String? = d.due?.let { if (d.timed) Dates.dayAndTime(it) else Dates.day(it) }
        ?.let { w -> d.repeat?.let { "$w, ${it.text}" } ?: w }
}
