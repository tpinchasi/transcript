package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** One thing to buy, on the shopping list (Shopping). */
data class ShoppingItem(
    val id: Long,
    /** As written: "תפוא 8", "יוגורט *עשיר* חלבון 8" (*…* is shown bold). */
    val text: String,
    /** The headline it was under in the list it came in ("מוצרי חלב"); "" none. */
    val section: String = "",
    /** Who asked for it (the person's name, as followed); "" the user (by hand, by voice). */
    val from: String = "",
    /** When it was asked for. */
    val time: Long,
    /** When it was ticked off; null: still to buy. */
    val bought: Long? = null,
)

/**
 * The shopping list: what the people the user marks (ContactProfile.shopping)
 * ask them to buy, and what the user adds by hand or by voice; one item per
 * thing, ticked off in the store.
 *
 * - **A list in one message** ("פירות וירקות / ____ / תפוא 8 / בננות 3 …") is
 *   read by rules (readList) as it arrives: the summary's input joins a
 *   message's lines into one, so the model would have to guess where
 *   "גבינה צהובה" ends, and could lose items of a long list.
 * - **A request in a sentence** ("תקנה חלב ולחם בדרך") is read by the
 *   summary, as a reminder ("לקנות חלב ולחם בדרך"), and becomes items
 *   instead (fromTasks).
 * - **"קניתי כבר", "אל תקנה לחם"** in a message cross an item off (crossedOff).
 */
object Shopping {
    private const val TAG = "Shopping"
    /** Bought items stay (struck through) this long, then go. */
    private const val KEEP_BOUGHT_MS = 24 * 3600_000L
    /** Requests in a summary of older messages or calls (bringing in the
     *  past, CatchUp) stay reminders: they were likely bought long ago. */
    const val RECENT_MS = 2 * 24 * 3600_000L

    // ---- The list, kept in a file of its own.

    private fun file(context: Context) = File(context.filesDir, "shopping.json")

    @Synchronized
    fun load(context: Context, now: Long = System.currentTimeMillis()): List<ShoppingItem> =
        read(context).filter { it.bought == null || now - it.bought < KEEP_BOUGHT_MS }

    private fun read(context: Context): List<ShoppingItem> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        return try {
            val a = JSONObject(f.readText()).getJSONArray("items")
            (0 until a.length()).map { i ->
                a.getJSONObject(i).let { o ->
                    ShoppingItem(
                        o.getLong("id"), o.getString("text"), o.optString("section"), o.optString("from"), o.getLong("time"),
                        if (o.isNull("bought") || !o.has("bought")) null else o.getLong("bought"),
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "unreadable shopping list", e)
            emptyList()
        }
    }

    /** Written like Store.save: via a synced temp file, never half-written. */
    private fun write(context: Context, items: List<ShoppingItem>) {
        val a = JSONArray()
        for (it in items) {
            a.put(
                JSONObject().put("id", it.id).put("text", it.text).put("section", it.section).put("from", it.from)
                    .put("time", it.time).put("bought", it.bought ?: JSONObject.NULL),
            )
        }
        val f = file(context)
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(JSONObject().put("items", a).toString().toByteArray())
            out.fd.sync()
        }
        tmp.renameTo(f)
    }

    @Synchronized
    private fun update(context: Context, change: (List<ShoppingItem>) -> List<ShoppingItem>): List<ShoppingItem> =
        change(load(context)).also {
            write(context, it)
            // Shared with a group: the others' list follows (Sharing).
            Sharing.later(context)
        }

    /** Something to add: its text, and the headline it was under. */
    data class Entry(val text: String, val section: String = "")

    /** Adds `entries`, asked for by `from` at `time`; returns the ones that
     *  are new on the list (or back on it). */
    fun add(context: Context, entries: List<Entry>, from: String, time: Long = System.currentTimeMillis()): List<ShoppingItem> {
        var added = emptyList<ShoppingItem>()
        update(context) { items ->
            val (after, new) = merge(items, entries, from, time)
            added = new
            after
        }
        if (added.isNotEmpty()) Log.i(TAG, "${added.size} added")
        return added
    }

    /**
     * `entries` added to `items`. The same thing already on the list (key):
     * its newer wording replaces the old ("ביצים 2" after "ביצים"), and if it
     * was bought, it's back, as asked for again — unless asked for before it
     * was bought (the same messages summarized again).
     */
    internal fun merge(items: List<ShoppingItem>, entries: List<Entry>, from: String, time: Long): Pair<List<ShoppingItem>, List<ShoppingItem>> {
        val out = items.toMutableList()
        val added = mutableListOf<ShoppingItem>()
        var id = maxOf(System.currentTimeMillis() * 100, (items.maxOfOrNull { it.id } ?: 0) + 1)
        for (e in entries) {
            val text = e.text.trim()
            if (text.isEmpty()) continue
            val k = key(text)
            val i = out.indexOfFirst { key(it.text) == k }
            if (i < 0) {
                out += ShoppingItem(id++, text, e.section.trim(), from, time).also { added += it }
                continue
            }
            val old = out[i]
            val bought = old.bought
            if (bought != null && bought >= time) continue
            out[i] = old.copy(text = text, section = e.section.trim().ifEmpty { old.section }, from = from, time = maxOf(time, old.time), bought = null)
            if (bought != null) added += out[i]
        }
        return out to added
    }

    /** The people whose requests to buy go on the list (ContactProfile.shopping). */
    fun marked(context: Context): List<String> =
        Settings.load(context).autoContacts.keys.filter { Profiles.load(context, it).shopping }.sorted()

    /** What the user typed or pasted: a list (readList), lines, or one line's
     *  things by commas ("חלב, לחם") — "ו" is left alone, as typed. */
    fun typed(text: String): List<Entry> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        readList(t)?.let { return it.items }
        return t.lines().flatMap { it.split(',', '،') }.map { it.trim() }.filter { it.isNotEmpty() }.map { Entry(it) }
    }

    /** Ticks an item off (`bought`), or back on. */
    fun setBought(context: Context, id: Long, bought: Boolean) {
        update(context) { items -> items.map { if (it.id == id) it.copy(bought = if (bought) System.currentTimeMillis() else null) else it } }
    }

    fun remove(context: Context, id: Long) {
        update(context) { items -> items.filterNot { it.id == id } }
    }

    /** Puts back what was removed by mistake ("לבטל"). */
    fun restore(context: Context, removed: List<ShoppingItem>) {
        update(context) { items -> (items + removed.filter { r -> items.none { it.id == r.id } }).sortedBy { it.id } }
    }

    /** Removes what was bought; returns it (for "לבטל"). */
    fun clearBought(context: Context): List<ShoppingItem> {
        var gone = emptyList<ShoppingItem>()
        update(context) { items -> items.partition { it.bought != null }.let { (b, rest) -> gone = b; rest } }
        return gone
    }

    /** Ticks off what `phrases` name (crossedOff): what's still to buy,
     *  asked for before `time`. Returns what was ticked off. */
    fun crossOff(context: Context, phrases: List<String>, time: Long): List<ShoppingItem> {
        if (phrases.isEmpty()) return emptyList()
        var crossed = emptyList<ShoppingItem>()
        update(context) { items ->
            val open = items.filter { it.bought == null && it.time <= time }
            val ids = phrases.flatMap { matching(it, open) }.map { it.id }.toSet()
            crossed = open.filter { it.id in ids }
            items.map { if (it.id in ids) it.copy(bought = time) else it }
        }
        if (crossed.isNotEmpty()) Log.i(TAG, "${crossed.size} crossed off")
        return crossed
    }

    /** The open items `phrase` names: the item itself ("מלפפון": "מלפפון 5",
     *  not "מלפפון חמוצ"); else the one item it begins ("חלב": "חלב 1 נטול ו 2
     *  רגיל"); else items all of whose words it has. */
    internal fun matching(phrase: String, open: List<ShoppingItem>): List<ShoppingItem> {
        val p = words(phrase)
        if (p.isEmpty()) return emptyList()
        open.filter { words(it.text) == p }.takeIf { it.isNotEmpty() }?.let { return it }
        open.filter { words(it.text).let { w -> w.size > p.size && w.take(p.size) == p } }.takeIf { it.size == 1 }?.let { return it }
        return open.filter { words(it.text).let { w -> w.isNotEmpty() && p.containsAll(w) } }
    }

    /** What's left to buy, as text to send: by headline, as it came. */
    fun text(items: List<ShoppingItem>): String {
        val open = items.filter { it.bought == null }
        return sections(open).joinToString("\n\n") { (section, list) ->
            (if (section.isEmpty()) "" else "$section\n") + list.joinToString("\n") { "- " + it.text }
        }
    }

    /** Items by headline, in the order they came; those with none first. */
    fun sections(items: List<ShoppingItem>): List<Pair<String, List<ShoppingItem>>> =
        items.groupBy { it.section }.toList().sortedBy { (s, _) -> if (s.isEmpty()) 0 else 1 }

    // ---- From messages and summaries.

    /** New messages in `person`'s chat (Chats.add): a list they sent goes
     *  on the shopping list; "קניתי", "אל תקנה…" (from either side) cross off. */
    fun messagesArrived(context: Context, person: String, added: List<ChatMessage>) {
        if (added.isEmpty() || !Profiles.load(context, person).shopping) return
        for (m in added.sortedBy { it.time }) {
            if (m.voice != null || m.media != null) continue
            val list = if (m.sender != null) readList(m.text) else null
            if (list != null) add(context, list.items, person, m.time)
            else crossOff(context, crossedOff(m.text), m.time)
        }
    }

    /**
     * `tasks` from a summary of `person`'s messages or call, at `time`: the
     * user's reminders to buy something go on the list instead, item by
     * item, if the user marked the person and it's recent. `said`: what they
     * wrote (see shoppingTasks). Returns the rest.
     */
    fun fromTasks(context: Context, person: String, tasks: List<ParsedTask>, owner: String, time: Long, said: String = ""): List<ParsedTask> {
        if (!Profiles.load(context, person).shopping || System.currentTimeMillis() - time > RECENT_MS) return tasks
        val (buy, rest) = shoppingTasks(tasks, owner, time, said)
        if (buy.isNotEmpty()) add(context, buy.map { Entry(it) }, person, time)
        return rest
    }

    /**
     * Of `tasks` (said at `time`), the things to buy, and the other tasks.
     * To buy: the user's, not an event's, with no date, or that day's
     * without a time — the model dates "תקנה חלב בדרך הביתה" that day ("לקנות
     * חלב ולחם בדרך הביתה | 2026-10-15", 3 of 3, 15.10.2026). A later date
     * is a deadline ("מתנה ליום ההולדת ביום שישי"): a reminder.
     *
     * The user's, too, when the model gave it to the one who asked: on the
     * emulator, "תקנה חלב ולחם בדרך הביתה" from מיכל came out "מיכל: לקנות
     * חלב ולחם" (15.10.2026; "אני" on the Mac, 3 of 3). So if what they wrote
     * (`said`, a message a line) asks it of the user ("תקנה", "תביא") and
     * names the thing in the same sentence, it's the user's.
     */
    internal fun shoppingTasks(
        tasks: List<ParsedTask>, owner: String, time: Long, said: String = "", zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): Pair<List<String>, List<ParsedTask>> {
        fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val asks = said.split(Regex("""[\n.!?]+""")).filter { ASKED.containsMatchIn(it) }.map { words(it) }
        // "לחם" in "ולחם", "בלחם".
        fun has(ws: List<String>, w: String) = ws.any { it == w || it.length - w.length in 1..2 && it.endsWith(w) && it.dropLast(w.length).all { c -> c in "והלבמשכ" } }
        fun askedOf(things: List<String>) = things.all { thing -> asks.any { ws -> words(thing).any { it.length >= 3 && has(ws, it) } } }
        val buy = mutableListOf<String>()
        val rest = mutableListOf<ParsedTask>()
        for (t in tasks) {
            val undated = t.due == null || !t.timed && day(t.due) == day(time)
            val things = if (!t.event && undated) toBuy(t.what) else null
            if (things != null && (Reminders.isMine(t.who, owner) || askedOf(things))) buy += things else rest += t
        }
        return buy.distinct() to rest
    }

    /** Asking the user to buy or bring: "תקנה", "תקני", "תביא". */
    private val ASKED = Regex("""(?<!\p{L})ו?(?:תקנה|תקני|תקנו|תביא|תביאי|תביאו)(?!\p{L})""")

    /** What was added to the list from `person` between `from` and `to`, newest first: for the summary's notification. */
    fun addedFrom(context: Context, person: String, from: Long, to: Long): List<ShoppingItem> =
        load(context).filter { it.from == person && it.bought == null && it.time in from..to }.sortedByDescending { it.time }

    /** A notification's line for `items`: "לרשימת הקניות: חלב, לחם ועוד 27". */
    fun line(items: List<ShoppingItem>): String? {
        if (items.isEmpty()) return null
        val names = items.take(3).joinToString(", ") { it.text.replace("*", "") }
        return "לרשימת הקניות: " + names + if (items.size > 3) " ועוד ${items.size - 3}" else ""
    }

    // ---- Reading a list.

    /** What readList found: the items, and the message's other lines (what
     *  the summary still reads: "תודה", "ותאסוף את נועה ב-4"). */
    data class ListMessage(val items: List<Entry>, val rest: String)

    private val MARKS = Regex("""[‎‏‪-‮⁦-⁩]""")
    /** "_______", "-----", "=====". */
    private val SEPARATOR = Regex("""^[\s_\-=~─━—–·.•*]*[_\-=~─━—–]{3,}[\s_\-=~─━—–·.•*]*$""")
    /** "- ", "• ", "1. ", "2) ", "* ", "☐ ", "➖ ". */
    private val BULLET = Regex("""^(?:[-–—•·▪▫◦●○■□☐⬜▢➖➕>]|\*(?=\s)|\d{1,2}[.)](?=\s|\p{L}))\s*""")
    /** Ticked in a shared Keep list, or struck through: already done. */
    private val DONE_MARK = Regex("""^(?:[☑✅✔✓]|~[^~]+~$)""")
    private val EMOJI_START = Regex("""^[\p{So}\p{Sk}\p{Cs}️‍\s]+""")
    private val EMOJI_END = Regex("""[\p{So}\p{Sk}\p{Cs}️‍\s]+$""")
    /** A whole line in WhatsApp's bold or italics: a headline ("*סופר*"). */
    private val EMPHASIZED = Regex("""^([*_])([^*_]+)\1:?$""")
    /** A line that asks: an opening line ("תקנה בבקשה:"), not an item or a headline. */
    private val ASKING = Regex("""(?<!\p{L})(?:ו?תקנה|ו?תקני|ו?תקנו|לקנות|קניות|רשימה|רשימת|צריך|צריכה|צריכים|ו?תביא|ו?תביאי|בבקשה|מהסופר)(?!\p{L})""")
    /** Words that make a line talk, not an item. */
    private val TALK = setOf(
        "תודה", "תודה!", "היי", "הי", "שלום", "אוהבת", "אוהב", "נשיקות", "מאמי", "יאללה", "בוקר", "ערב", "לילה",
        "אני", "אתה", "הוא", "היא", "אנחנו", "הם", "הן", "לי", "לך", "לו", "לה", "לנו", "שלי", "שלך", "שלנו",
        "יש", "אין", "זה", "זאת", "מה", "איך", "למה", "מתי", "איפה", "כן", "אם", "כי", "אבל", "גם", "כבר", "אחרי", "לפני",
        "אל", "תאסוף", "ותאסוף", "תאספי", "תזכור", "תזכרי", "תתקשר", "תתקשרי", "תגיד", "תגידי", "תבדוק", "תבדקי", "תעבור", "תעברי",
        "תחזור", "תחזרי", "תשלח", "תשלחי", "תעשה", "תעשי", "תכין", "תכיני", "תוציא", "תוציאי", "תזמין", "תזמיני", "תסדר", "תסדרי",
    )
    /** Headlines a list is often divided by, with no mark ("פארם"). */
    private val HEADLINES = setOf(
        "סופר", "מכולת", "פירות וירקות", "ירקות ופירות", "ירקות", "פירות", "מוצרי חלב", "חלבי", "בשר", "בשרים", "בשר ועוף", "עוף", "דגים",
        "קצביה", "אטליז", "מאפייה", "מאפים", "קפואים", "שימורים", "יבשים", "חטיפים", "ממתקים", "משקאות", "שתייה", "ניקיון",
        "מוצרי ניקיון", "פארם", "בית מרקחת", "טואלטיקה", "היגיינה", "תינוקות", "לתינוק", "לבית", "שונות", "כללי", "אחר",
    )
    /** Common things to buy: a few lines of these, with nothing else, are a list. */
    private val GROCERIES = setOf(
        "חלב", "לחם", "ביצים", "גבינה", "גבינת", "קוטג", "קוטג'", "יוגורט", "שמנת", "חמאה", "לבנה", "עגבניות", "מלפפונים", "מלפפון",
        "בצל", "תפוחי", "תפוחים", "תפוא", "תפו\"א", "בננות", "גזר", "חסה", "פלפל", "אבוקדו", "לימון", "לימונים", "עוף", "חזה", "שניצל",
        "בשר", "טחון", "דג", "סלמון", "טונה", "אורז", "פסטה", "קמח", "סוכר", "מלח", "שמן", "קפה", "תה", "מים", "מיץ", "פיתות", "פיתה",
        "לחמניות", "חומוס", "טחינה", "במבה", "ביסלי", "שוקולד", "עוגיות", "דגני", "קורנפלקס", "נייר", "טואלט", "מגבונים", "חיתולים",
        "סבון", "שמפו", "אקונומיקה", "נוזל", "ענבים", "תותים", "אבטיח", "מלון", "תירס", "פטריות", "קישואים", "חצילים", "שום",
    )

    private fun clean(line: String): String = line.replace(MARKS, "").trim()

    private fun bare(line: String): String =
        line.replace(BULLET, "").replace(EMOJI_START, "").replace(EMOJI_END, "").trim().trimEnd('.', ',', ';').trim()

    private enum class Kind { BLANK, SEPARATOR, DONE, TALK, ASK, HEADLINE, ITEM }

    /**
     * `text` as a shopping list, if it's one: one item per thing, under the
     * headlines it came with. Null for anything else (a message of a line or
     * two, or one that talks). Headlines: a line underlined ("____"), ending
     * with ":", in bold, a known one ("פארם"), or one without a bullet among
     * bulleted ones. An item is a short line; one with commas is several
     * ("עגבניות, מלפפונים, בצל"), but never split on "ו" ("חלב 1 נטול ו 2
     * רגיל" is one).
     */
    fun readList(text: String): ListMessage? {
        val lines = text.lines().map(::clean)
        val bulleted = lines.map { BULLET.containsMatchIn(it) && !EMPHASIZED.matches(it) }
        val kinds = lines.mapIndexed { i, l ->
            when {
                l.isEmpty() -> Kind.BLANK
                SEPARATOR.matches(l) -> Kind.SEPARATOR
                DONE_MARK.containsMatchIn(l) -> Kind.DONE
                else -> null
            } ?: kindOf(bare(l), l)
        }.toMutableList()
        fun next(i: Int): Int = (i + 1 until lines.size).firstOrNull { kinds[it] != Kind.BLANK } ?: -1
        val bullets = bulleted.count { it }
        for (i in lines.indices) {
            if (kinds[i] != Kind.ITEM && kinds[i] != Kind.HEADLINE) continue
            val n = next(i)
            val underlined = n >= 0 && kinds[n] == Kind.SEPARATOR
            val known = bare(lines[i]).trimEnd(':') in HEADLINES
            val amongBullets = bullets >= 2 && !bulleted[i] && n >= 0 && bulleted[n] && bare(lines[i]).split(' ').size <= 3
            if (underlined || ((known || amongBullets) && n >= 0 && kinds[n] == Kind.ITEM)) kinds[i] = Kind.HEADLINE
            // A headline with nothing under it is an item ("לחם:" last).
            if (kinds[i] == Kind.HEADLINE && !underlined && (n < 0 || kinds[n] != Kind.ITEM)) kinds[i] = if (lines[i].endsWith(":")) Kind.TALK else Kind.ITEM
        }
        val itemLines = lines.indices.filter { kinds[it] == Kind.ITEM }
        val talk = lines.indices.count { kinds[it] == Kind.TALK }
        val marked = kinds.any { it == Kind.SEPARATOR || it == Kind.HEADLINE || it == Kind.ASK } || bullets >= 2
        val groceries = itemLines.count { i -> bare(lines[i]).split(Regex("""\s+""")).any { w -> w.removePrefix("ה") in GROCERIES || w in GROCERIES } }
        val isList = when {
            marked -> itemLines.size >= 2
            else -> itemLines.size >= 3 && talk <= 1 && (itemLines.size >= 5 || groceries * 3 >= itemLines.size)
        }
        if (!isList) return null
        var section = ""
        val items = mutableListOf<Entry>()
        val rest = mutableListOf<String>()
        for (i in lines.indices) {
            when (kinds[i]) {
                Kind.HEADLINE -> section = headline(lines[i])
                Kind.ITEM -> split(bare(lines[i])).forEach { items += Entry(it, section) }
                Kind.ASK, Kind.TALK -> rest += lines[i]
                else -> {}
            }
        }
        return ListMessage(items, rest.joinToString("\n"))
    }

    private fun kindOf(b: String, line: String): Kind {
        if (b.isEmpty()) return Kind.BLANK
        if (EMPHASIZED.matches(line)) return Kind.HEADLINE
        if (ASKING.containsMatchIn(b)) return Kind.ASK
        val words = b.split(Regex("""\s+"""))
        if (b.contains('?') || b.contains('!') || words.size > 6 || b.length > 45) return Kind.TALK
        // Before a comma: "לחם, אם יש מקמח מלא" is an item with a note.
        if (b.substringBefore(',').split(Regex("""\s+""")).any { it.trim('.', ':') in TALK }) return Kind.TALK
        if (line.endsWith(":")) return Kind.HEADLINE
        return Kind.ITEM
    }

    private fun headline(line: String): String =
        (EMPHASIZED.matchEntire(line)?.groupValues?.get(2) ?: bare(line)).trim().trimEnd(':').trim()

    /** Words that add to the item before them, not a new one: "לחם, אם יש מקמח מלא". */
    private val NOTE_WORDS = setOf("אם", "רק", "עדיף", "אבל", "כי", "כמו", "לא", "בלי", "של", "מה", "גדול", "גדולה", "קטן", "קטנה")

    /** "עגבניות, מלפפונים, בצל" is three; "לחם, אם יש מקמח מלא" is one. */
    private fun split(item: String): List<String> {
        val parts = item.split(Regex("""\s*[,،]\s*""")).filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        for (p in parts) {
            if (out.isNotEmpty() && p.split(' ').first() in NOTE_WORDS) out[out.size - 1] = out.last() + ", " + p
            else out += p
        }
        return out
    }

    // ---- Requests in sentences: a summary's reminders, voice.

    private val TO_BUY = Regex("""^(?:תזכיר(?:י)? לי\s+)?(?:ל?קנות|ו?תקנה|ו?תקני|ו?תקנו|תוסיף|תוסיפי|להוסיף|לרשום)(?=\s)""")
    /** "להביא ביצים" ("תביא ביצים"): to buy, if what's brought is groceries — not "להביא את הילדים". */
    private val TO_BRING = Regex("""^(?:ל?הביא|ו?תביא|ו?תביאי)(?=\s)""")
    private val LEAD = Regex("""^(?:\s*(?:ל?קנות|ו?תקנה|ו?תקני|ו?תקנו|ל?הביא|ו?תביא|ו?תביאי|תוסיף|תוסיפי|להוסיף|לרשום|תזכיר(?:י)?\s+לי|לי|גם|עוד|בבקשה|לרשימה|לרשימת\s+(?:ה)?קניות|לרשימת|ה?קניות|:)(?=[\s:]|$)\s*)+""")
    /** "בדרך הביתה", "מהסופר": where, not what. */
    private val WHERE = Regex("""(?:\s+(?:בדרך(?:\s+(?:הביתה|חזרה|מה\S+|ל\S+))?|על\s+הדרך|בחזרה(?:\s+הביתה)?|הביתה|לבית|מה?סופר|בסופר|מה?מכולת|במכולת|לרשימה|לרשימת\s+(?:ה)?קניות))+\s*$""")
    /** "כי נגמר", "לפני שאתה חוזר": why or when, not what. */
    private val CLAUSE = Regex("""\s+(?:כי|כדי|אם|לפני|אחרי|כש\S*|ש(?:אתה|את|אני|נגמר)\S*)(?:\s.*)?$|\s+[-–—]\s.*$""")
    /** "(חיים שלי ביקשה)": a remark. */
    private val REMARK = Regex("""\s*\([^)]*\)""")
    /** Words that begin with "ו" (not "and"): "וניל", "וופלים". */
    private val VAV_WORDS = setOf("וניל", "ופל", "ופלים", "וופל", "וופלים", "ויטמין", "ויטמינים", "וודקה", "ויסקי", "ורד", "ורדים", "וזלין", "ואזלין", "וואקום")

    /** A reminder to buy something ("לקנות חלב ולחם בדרך"): the things;
     *  null for other reminders, and for the list itself ("לקנות את מה שברשימה"). */
    fun toBuy(what: String): List<String>? {
        val t = clean(what)
        if (Regex("""רשימ|מה ש""").containsMatchIn(t)) return null
        if (TO_BUY.containsMatchIn(t)) return itemsIn(t).takeIf { it.isNotEmpty() }
        if (!TO_BRING.containsMatchIn(t)) return null
        return itemsIn(t).takeIf { items -> items.any { i -> i.split(' ').any { w -> w in GROCERIES || w.removePrefix("ה") in GROCERIES } } }
    }

    /** The things in a sentence: "לקנות חלב, לחם וביצים בדרך הביתה" → חלב, לחם, ביצים. */
    fun itemsIn(sentence: String): List<String> {
        val t = clean(sentence).replace(REMARK, "").trimEnd('.', '!', ' ').replace(CLAUSE, "").replace(LEAD, "").replace(WHERE, "").trim()
        if (t.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        for (part in t.split(Regex("""\s*[,،;]\s*|\s+וגם\s+"""))) {
            var start = 0
            for (m in Regex("""\s+ו(\p{L}+)""").findAll(part)) {
                if ("ו" + m.groupValues[1] in VAV_WORDS) continue
                out += part.substring(start, m.range.first)
                start = m.range.first + m.value.indexOf('ו') + 1
            }
            out += part.substring(start)
        }
        // "את החלב": the milk, "חלב".
        return out.map { it.trim().removePrefix("גם ").removePrefix("עוד ").trim().let { s -> if (s.startsWith("את ה") && s.length > 6) s.substring(4) else s.removePrefix("את ") } }
            .filter { it.isNotEmpty() && it != "0" }.distinct()
    }

    private val BOUGHT = listOf(
        Regex("""^(?:כבר\s+)?(?:קניתי|קנינו|קנית)\s+(?:כבר\s+)?(.+)$"""),
        Regex("""^(?:אל|לא)\s+(?:צריך\s+|צריכה\s+|צריכים\s+)?(?:תקנה|תקני|תקנו|לקנות|לקחת|תיקח|תקחי)\s+(.+)$"""),
        Regex("""^(?:לא\s+צריך|לא\s+צריכה|לא\s+צריכים|אין\s+צורך\s+ב)\s*(.+)$"""),
        Regex("""^(?:יש\s+כבר|כבר\s+יש)\s+(.+)$"""),
        Regex("""^בלי\s+(.+)$"""),
        Regex("""^(?:תוריד|תורידי|תמחק|תמחקי|למחוק|להוריד)\s+(.+?)(?:\s+מה?רשימה)?$"""),
    )

    /** What a message says was bought or isn't needed ("קניתי כבר את החלב
     *  והלחם", "אל תקנה לחם", "בלי ביצים"): the things, to cross off. */
    fun crossedOff(text: String): List<String> =
        clean(text).split(Regex("""[\n.!]+|,\s*(?=(?:ו)?(?:אל|לא|בלי|קניתי|כבר)\s)""")).map { it.trim().removePrefix("ו") }
            .filter { it.isNotEmpty() && '?' !in it }
            .flatMap { s -> BOUGHT.firstNotNullOfOrNull { it.find(s) }?.let { itemsIn(it.groupValues[1]) }.orEmpty() }

    // ---- Comparing.

    /** "ביצים 2", "2 ביצים", "ביצים x2": the amount, not the thing. */
    private val AMOUNT = Regex("""^\d+(?:[.,]\d+)?\s*[x×]?\s+|\s+(?:[x×]\s*\d+|\d+\s*[x×]|\d+(?:[.,]\d+)?(?:\s*(?:ק"ג|קג|קילו|גרם|ליטר|יח'?|יחידות|חבילות|חבילה|שקיות|קופסאות|בקבוקים))?)$""")

    /** "שתי חבילות", "חצי קילו", "2 קרטונים של": an amount in words, said first (by voice). */
    private val SAID_AMOUNT = Regex("""^(?:\d+(?:[.,]\d+)?|אחד|אחת|שני|שתי|שניים|שתיים|שלוש|שלושה|ארבע|ארבעה|חמש|חמישה|שש|שישה|שבע|שבעה|שמונה|תשע|תשעה|עשר|עשרה|חצי)\s+(?:(?:חבילות|חבילה|קרטונים|קרטון|שקיות|שקית|קופסאות|קופסה|בקבוקים|בקבוק|יחידות|ק"ג|קילו|גרם|ליטר|ליטרים|מגשים|מגש)\s+(?:של\s+)?)?""")

    /** The thing an item is, without amount, marks or "ה": the same thing twice is one item. */
    internal fun key(text: String): String = words(text).joinToString(" ")

    private fun words(text: String): List<String> =
        text.replace("*", "").trim().replace(SAID_AMOUNT, "").replace(AMOUNT, "").lowercase().split(Regex("""[^\p{L}\p{N}%"']+"""))
            .map { it.trim('"', '\'') }.filter { it.isNotEmpty() }
            .map { if (it.length > 3 && it.startsWith("ה")) it.substring(1) else it }
}
