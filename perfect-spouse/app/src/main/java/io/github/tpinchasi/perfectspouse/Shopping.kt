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
     * `entries` added to `items`. The same thing already on the list (key:
     * "בננות" is "בננה 3"): its newer wording replaces the old ("ביצים 2"
     * after "ביצים"), but not an amount with none; and if it was bought,
     * it's back, as asked for again — unless asked for before it was bought
     * (the same messages summarized again).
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
            // Its amount stays: "בננות" after "בננה 3" (asked for, 30.10.2026).
            val wording = if (!hasAmount(text) && hasAmount(old.text)) old.text else text
            out[i] = old.copy(text = wording, section = e.section.trim().ifEmpty { old.section }, from = from, time = maxOf(time, old.time), bought = null)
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

    /** Returns where it was, for "לבטל" (restore). */
    fun remove(context: Context, id: Long): Int {
        var at = -1
        update(context) { items -> at = items.indexOfFirst { it.id == id }; items.filterNot { it.id == id } }
        return at
    }

    /** Puts back what was removed by mistake ("לבטל"): at `at`, where it was, or else by id. */
    fun restore(context: Context, removed: List<ShoppingItem>, at: Int = -1) {
        update(context) { items ->
            val back = removed.filter { r -> items.none { it.id == r.id } }
            if (at < 0) (items + back).sortedBy { it.id }
            else items.toMutableList().apply { addAll(at.coerceAtMost(size), back) }
        }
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
        val p = stems(phrase)
        if (p.isEmpty()) return emptyList()
        open.filter { stems(it.text) == p }.takeIf { it.isNotEmpty() }?.let { return it }
        open.filter { stems(it.text).let { w -> w.size > p.size && w.take(p.size) == p } }.takeIf { it.size == 1 }?.let { return it }
        return open.filter { stems(it.text).let { w -> w.isNotEmpty() && p.containsAll(w) } }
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
     *  on the shopping list; "קניתי", "אל תקנה…" (from either side) cross
     *  off; and while their list is open (openList), what they add to it in
     *  short messages goes on too (addsToOpenList). */
    fun messagesArrived(context: Context, person: String, added: List<ChatMessage>) {
        if (added.isEmpty() || !Profiles.load(context, person).shopping) return
        val chat by lazy { Chats.load(context, person)?.messages.orEmpty() }
        for (m in added.sortedBy { it.time }) {
            if (m.voice != null || m.media != null) continue
            val list = if (m.sender != null) readList(m.text) else null
            val off = crossedOff(m.text)
            when {
                list != null && list.sure -> add(context, list.items, person, m.time)
                // Asked of the model when the chat is summarized (fromSentences).
                list != null -> continue
                off.isNotEmpty() -> crossOff(context, off, m.time)
                m.sender != null -> {
                    val items = load(context)
                    if (!openList(items, person, m.time)) continue
                    val more = addsToOpenList(m, chat.filter { it.time < m.time }, knownTo(items, person))
                    if (more.isNotEmpty()) add(context, more.map { Entry(it) }, person, m.time)
                }
            }
        }
    }

    /**
     * A list stays open for 24 hours after the last thing it got from
     * `person` (a list, or an item added to it), and for up to 3 days while
     * something from them is still to buy: her shopping list on 28.10.2026
     * went on, but the next morning's "תפוא שק", "זיתים" and "אין לבנה", one
     * by one, didn't (30.10.2026). A list sent early is still open the next
     * morning.
     */
    internal fun openList(items: List<ShoppingItem>, person: String, at: Long): Boolean =
        items.any { it.from == person && it.time <= at && at - it.time <= if (it.bought == null) OPEN_TO_BUY_MS else OPEN_MS }

    /** What's been on the list from `person`, as stems: "אין X" adds X if it's one of them, or groceries. */
    private fun knownTo(items: List<ShoppingItem>, person: String): Set<String> =
        items.filter { it.from == person }.flatMap { stems(it.text) }.toSet()

    /**
     * What `m`, from someone whose list is open, adds to it, by rules
     * (`before`: the chat's messages before it; `known`: stems of their
     * items). As tried on the 29.10.2026 morning's messages:
     * - **Asked for in words**, even as an answer: "כן תביא תותים קפואים",
     *   "אין לבנה" (out of: groceries, or what was on their list).
     * - **Short lines of things**, each of up to three words, no question,
     *   not talk ("אז לא", "שניה"): "תפוא שק", "שמנת מתוקה / פדישור"; one
     *   word alone too ("זיתים"); more only with a grocery among them.
     * - **Not an answer** to the user's question of the last 2 minutes:
     *   "חלבון אפשר.." to "שניצל תירס? חלבון?", "6 שלמים ונחצה אותם" to
     *   "כמה גחנון?".
     * A sentence ("ואולי קצת יותר בננות ואז נוכל להוסיף לשייק") is the
     * model's, when the chat is summarized (fromSentences).
     */
    internal fun addsToOpenList(m: ChatMessage, before: List<ChatMessage>, known: Set<String> = emptySet()): List<String> {
        if (m.sender == null || m.voice != null || m.media != null) return emptyList()
        val t = clean(m.text)
        if (t.isEmpty() || '?' in t) return emptyList()
        askedFor(t, known).takeIf { it.isNotEmpty() }?.let { return it }
        if (before.any { it.sender == null && '?' in it.text && it.time in m.time - ANSWER_MS..m.time }) return emptyList()
        val lines = t.lines().map(::bare).filter { it.isNotEmpty() }
        if (lines.isEmpty() || lines.size > OPEN_LINES) return emptyList()
        val items = lines.flatMap(::split).map { it.replace(OPENER, "").trim() }.filter { it.isNotEmpty() }
        val ws = items.map(::words)
        if (ws.isEmpty() || ws.any { it.isEmpty() || it.size > 3 || talk(it) }) return emptyList()
        // A third of them groceries, or what was on their list before; a word alone too. Any
        // other word alone ("ביטוח") went on the list (the user's, 4.11.2026): the model is asked.
        val things = ws.count { w -> w.any { isGrocery(it) || stem(it) in known } }
        if (things * 3 < items.size) return emptyList()
        return items
    }

    /** "כן תביא תותים קפואים": תותים קפואים; "אין לבנה": לבנה. */
    private fun askedFor(text: String, known: Set<String>): List<String> {
        fun ok(item: String) = words(item).let { w -> w.isNotEmpty() && w.size <= 3 && (isGrocery(w[0]) || stem(w[0]) in known) }
        val out = mutableListOf<String>()
        for (clause in text.split(Regex("""[\n.!]+"""))) {
            ASK_FOR.find(clause)?.let { m ->
                val what = m.groupValues[1]
                val person = Regex("""^(?:את|לי)\s""").containsMatchIn(what)
                out += itemsIn(what).filter { !person || ok(it) }
            }
            OUT_OF.find(clause)?.let { m -> out += itemsIn(m.groupValues[1]).filter(::ok) }
        }
        return out.distinct()
    }

    private const val OPEN_MS = 24 * 3600_000L
    private const val OPEN_TO_BUY_MS = 3 * 24 * 3600_000L
    private const val ANSWER_MS = 2 * 60_000L
    private const val OPEN_LINES = 6
    /** "תביא X", "תקני X": asked to buy or bring, not after "אל" or "לא". */
    private val ASK_FOR = Regex("""(?<![\p{L}])(?<!אל )(?<!לא )ו?(?:תביא|תביאי|תביאו|תקנה|תקני|תקנו)\s+(.+)""")
    /** "אין לבנה", "נגמר החלב", "חסר לחם", "צריך עוד ביצים". */
    private val OUT_OF = Regex("""(?:^|(?<=[\s,]))(?<!לא )(?:אין|נגמר|נגמרה|נגמרו|חסר|חסרה|חסרים|חסרות|צריך|צריכה|צריכים)\s+(?:עוד\s+|גם\s+)?(.+)""")
    /** "גם במבה", "ועוד חלב", "קצת יותר בננות": the thing comes after. */
    private val OPENER = Regex("""^(?:(?:ו?גם|ו?עוד|קצת|יותר|תוסיף|תוסיפי)\s+)+""")
    /** A message's first word that makes it talk, not a thing to buy. */
    private val TALK_FIRST = setOf(
        "כן", "לא", "אוקי", "אוקיי", "סבבה", "תודה", "בסדר", "טוב", "יופי", "מעולה", "מצוין", "אחלה", "שניה", "שנייה", "רגע",
        "נכון", "בדיוק", "אולי", "בטח", "ברור", "חח", "חחח", "וואו", "וואי", "אוי", "יאללה", "בדרך", "הגעתי", "מגיע", "מגיעה",
        "אוהבת", "אוהב", "מתגעגעת", "נשיקות", "לילה", "בוקר", "ערב", "שלום", "היי", "הי", "ביי", "מה", "למה", "איפה", "מתי",
        "איך", "כמה", "מי", "אני", "אתה", "את", "אנחנו", "הוא", "היא", "זה", "זאת", "ככה", "כנראה", "אין", "יש", "אז", "די",
        "ממש", "קיבלתי", "ראיתי", "שלחתי", "עשיתי", "סיימתי", "הולכת", "הולך", "חוזרת", "חוזר", "עסוקה", "עסוק", "מותק", "נשמה",
    )

    /** Talk, not things: it starts so, has a word of talk (TALK: "תאסוף", "לי"), its words are all a letter
     *  or two ("שנ"), or it's one "…תי" ("שכחתי"). */
    private fun talk(ws: List<String>) =
        ws[0] in TALK_FIRST || ws.any { it in TALK } || ws.all { it.length < 3 } || (ws.size == 1 && ws[0].length > 3 && ws[0].endsWith("תי"))

    private val GROCERY_STEMS by lazy { GROCERIES.map(::stem).toSet() }
    private fun isGrocery(word: String) = word in GROCERIES || stem(word) in GROCERY_STEMS

    // ---- Sentences, while a list is open: the model's.

    private const val SENTENCE_SYSTEM = "אתה עוזר לנהל רשימת קניות משותפת."
    /** Tried on the Mac (30.10.2026): 12 of 12 requests, 22 of 24 others;
     *  "החלב שקנית אתמול היה מקולקל" and "הקוטג' שקנית פג תוקף" are taken too. */
    private const val ASKS_TO_BUY = "ל{n} ולי יש רשימת קניות משותפת, ו{n} מוסיף/ה לה דברים בהודעות. {before}עכשיו {n} כתב/ה לי:\n\"{m}\"\n{after}" +
        "האם {n} מבקש/ת בהודעה הזאת להוסיף משהו לרשימה, כדי שאקנה אותו? ענה רק \"כן\" או \"לא\"."
    /** Each thing it took, asked again in its talk: whether there's some at home already. "יש פירורית", after
     *  "צריך להכין שניצלים" / "נגמר" and before "נראה לי שכן" / "יש.", went on the list (0.94 alone, S25,
     *  12.11.2026), and asking the first question otherwise only moved the mistakes elsewhere. This one, on
     *  the Mac: 0.92 for it, at most 0.02 for each of 23 things asked for (ShoppingMacTest). */
    private const val AT_HOME = "שיחה ביני לבין {n}:\n{talk}\n\nלפי השיחה, האם כבר יש {t} בבית, כך שלא צריך לקנות? ענה רק \"כן\" או \"לא\"."
    private const val BEFORE = "ההודעות האחרונות לפני כן:\n{lines}\n"
    private const val AFTER = "ואחריה:\n{lines}\n"
    /** Around a message: its last few of the half hour before, and the first few of the ten minutes after. */
    private const val BEFORE_MS = 30 * 60_000L
    private const val BEFORE_COUNT = 6
    private const val AFTER_MS = 10 * 60_000L
    private const val AFTER_COUNT = 3
    private const val WHAT_TO_BUY = "{n} כתב/ה לי:\n\"{m}\"\nמה {n} מבקש/ת שאקנה? כתוב רק את הדברים, מופרדים בפסיקים, בלי הסברים."
    private const val SENTENCE_WORDS = 40
    /** A list the rules aren't sure of: products, or something else. Tried on the Mac (4.11.2026), with
     *  its lines kept: a school's notice, two lists of errands → no; groceries by names the rules don't
     *  know, a pharmacy's, a hardware store's, a baby's → yes. Asked as ASKS_TO_BUY, it took errands too. */
    private const val LIST_TO_BUY = "{n} שלח/ה לי:\n{m}\nהאם זו רשימה של מוצרים שצריך לקנות, ולא משימות, הודעה או תוכנית? ענה רק \"כן\" או \"לא\"."

    /**
     * Whether to ask the model about `m` (`before`: the chat's messages
     * before it): it's from `person`, while their list is open, in words of
     * their own (not a voice message or a file), more than a word, and the
     * rules took nothing from it — not a list, a crossing off or an addition
     * (addsToOpenList). Not an answer to the user's question, as there.
     */
    internal fun toAsk(m: ChatMessage, before: List<ChatMessage>, items: List<ShoppingItem>, person: String): Boolean {
        if (m.sender == null || m.voice != null || m.media != null) return false
        val t = clean(m.text)
        val list = readList(t)
        if (list?.sure == true) return false
        // A list the rules aren't sure of: asked whenever it comes, as a list is taken.
        if (list == null) {
            if (!openList(items, person, m.time)) return false
            val ws = words(t)
            if (ws.size !in 1..SENTENCE_WORDS || ws.size == 1 && talk(ws)) return false
            if (crossedOff(t).isNotEmpty() || addsToOpenList(m, before, knownTo(items, person)).isNotEmpty()) return false
        }
        return before.none { it.sender == null && '?' in it.text && it.time in m.time - ANSWER_MS..m.time }
    }

    /**
     * What `text`, from `person`, asks to buy, by the model: whether it asks
     * at all ("כן", Summarizer.yes), then what. Only things it names (in a
     * word's form, or after a letter: "ולחם"): a thing the answer adds of
     * its own is left.
     */
    internal fun inSentence(
        a: Misheard.Asker, person: String, text: String, before: List<String> = emptyList(), after: List<String> = emptyList(),
        words: Words? = null, log: (String) -> Unit = {},
    ): List<String> {
        val m = clean(text).replace('\n', ' ')
        fun part(t: String, lines: List<String>) = if (lines.isEmpty()) "" else t.replace("{lines}", lines.joinToString("\n"))
        fun asks(s: String) = a.yes(SENTENCE_SYSTEM, ASKS_TO_BUY.replace("{n}", person).replace("{before}", part(BEFORE, before)).replace("{after}", part(AFTER, after)).replace("{m}", s))
        val p = asks(m)
        if (p < 0.5f) return emptyList()
        // A typo read as a thing: "צריך חצאת ברבע ל" (to leave, "לצאת", at a quarter to), after "תוכל לקחת
        // את קיקי?", was "חצאת ברבע" on the list (0.99; S25, 12.11.2026). Its spelling checked as Misheard
        // checks what was heard (`words`: without the message's own), it's asked again as most likely meant:
        // each word repaired, and each that isn't a word (and the model says is wrong) as the word that made
        // more sense of it, if one did — "לצאת", though not enough to repair the cut-off sentence. Both must
        // say so. A name the list lacks with nothing likelier stays ("פירורית"); its things are still
        // taken from what was written.
        val steps = mutableListOf<String>()
        val spelled = words?.let { w -> Misheard.check(a, w, m, { t -> (before + "$person: $t").joinToString("\n") }) { steps += it } }
        val meant = spelled?.let { r -> r.fixed + r.wrong.mapNotNull { w -> r.likelier[w]?.let { w to it } } }.orEmpty()
        if (meant.isNotEmpty()) {
            val read = meant.entries.fold(m) { t, (w, to) -> t.replace(w, to) }
            val again = asks(read)
            if (again < 0.5f) {
                log("${"%.2f".format(p)}, read as meant $meant: ${"%.2f".format(again)} — not asked")
                return emptyList()
            }
            log("read as meant $meant: ${"%.2f".format(again)}")
        } else if (steps.isNotEmpty()) log("spelling: " + steps.joinToString("; "))
        val r = a.ask(SENTENCE_SYSTEM, WHAT_TO_BUY.replace("{n}", person).replace("{m}", m), 40)
        val said = words(m).flatMap { w -> listOfNotNull(stem(w), w.takeIf { it.length > 3 && it[0] in "והלבמשכ" }?.let { stem(it.substring(1)) }) }.toSet()
        val things = r.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().split(',', '،').map { bare(it).trim('"', '״', ' ') }.filter { it.isNotEmpty() }
        val named = things.filter { stems(it).let { s -> s.isNotEmpty() && said.containsAll(s) } }.take(OPEN_LINES)
        val talk = (before + "$person: $m" + after).joinToString("\n")
        val home = named.associateWith { a.yes(SENTENCE_SYSTEM, AT_HOME.replace("{n}", person).replace("{talk}", talk).replace("{t}", it)) }
        val kept = named.filter { home.getValue(it) < 0.5f }
        log("${"%.2f".format(p)}, \"$r\" → $named" + if (kept != named) "; at home already: " + home.entries.joinToString { (t, q) -> "$t %.2f".format(q) } else "")
        return kept
    }

    /** The messages around `m` in `chat`, a line each ("אני: …", "$person: …"): before (BEFORE_MS, BEFORE_COUNT) and after (AFTER_MS, AFTER_COUNT). */
    internal fun talkAround(chat: List<ChatMessage>, m: ChatMessage, person: String): Pair<List<String>, List<String>> {
        fun line(b: ChatMessage) = clean(b.voice?.transcript ?: b.text).replace('\n', ' ').trim().takeIf { it.isNotEmpty() }?.let { (if (b.sender == null) "אני" else person) + ": " + it.take(200) }
        val sorted = chat.sortedBy { it.time }
        return sorted.filter { it.time < m.time && it.time >= m.time - BEFORE_MS }.takeLast(BEFORE_COUNT).mapNotNull(::line) to
            sorted.filter { it.time > m.time && it.time <= m.time + AFTER_MS }.take(AFTER_COUNT).mapNotNull(::line)
    }

    /** A list the rules aren't sure of (readList): its items, if the model says it asks to buy them. */
    internal fun listAsked(a: Misheard.Asker, person: String, text: String, list: ListMessage, log: (String) -> Unit): List<String> {
        val p = a.yes(SENTENCE_SYSTEM, LIST_TO_BUY.replace("{n}", person).replace("{m}", clean(text)))
        log("a list of ${list.items.size} lines: ${"%.2f".format(p)}")
        return if (p < 0.5f) emptyList() else list.items.map { it.text }
    }

    /**
     * `person`'s messages in `messages` (a chat being summarized) that the
     * rules left while their list was open: each asked of the model (toAsk,
     * inSentence) — "ואולי קצת יותר בננות ואז נוכל להוסיף לשייק", 29.10.2026.
     * Only recent ones, as fromTasks. Returns what went on the list. The
     * trail has each message's time, not its words: it's kept two weeks, a
     * message one (PRIVACY.md).
     */
    fun fromSentences(context: Context, s: Summarizer, person: String, messages: List<ChatMessage>): List<ShoppingItem> {
        if (!Profiles.load(context, person).shopping) return emptyList()
        val now = System.currentTimeMillis()
        val asked = messages.filter { now - it.time <= RECENT_MS }.sortedBy { it.time }
        if (asked.none { it.sender != null }) return emptyList()
        val chat = Chats.load(context, person)?.messages.orEmpty()
        // The talk around each: the saved chat, with this batch's (not saved yet, or saved already).
        val talk = (chat + messages).distinctBy { Triple(it.time, it.sender, it.text) }
        val a = Misheard.asker(s)
        val words = Words.load(context)
        val notes = mutableListOf<String>()
        val added = mutableListOf<ShoppingItem>()
        for (m in asked) {
            if (!toAsk(m, chat.filter { it.time < m.time }, load(context), person)) continue
            val at = java.time.Instant.ofEpochMilli(m.time).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0)
            val things = try {
                readList(clean(m.text))?.let { list -> listAsked(a, person, m.text, list) { notes += "$at: $it" } }
                    ?: talkAround(talk, m, person).let { (before, after) ->
                        inSentence(a, person, m.text, before, after, words?.without(Regex("[\u05D0-\u05EA]+").findAll(m.text).map { it.value }.toList())) { notes += "$at: $it" }
                    }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "asking about a sentence failed", e)
                emptyList()
            }
            if (things.isNotEmpty()) added += add(context, things.map { Entry(it) }, person, m.time)
        }
        if (notes.isNotEmpty()) Trail.note(context, "shopping, $person's sentences:\n" + notes.joinToString("\n") { "  $it" })
        return added
    }

    /**
     * `tasks` from a summary of `person`'s messages or call, at `time`: the
     * user's reminders to buy something go on the list instead, item by
     * item, if the user marked the person and it's recent. `said`: what they
     * wrote (see shoppingTasks). `read`: every message, the user's too (see
     * written); none for a call. Returns the rest.
     */
    fun fromTasks(context: Context, person: String, tasks: List<ParsedTask>, owner: String, time: Long, said: String = "", read: String = ""): List<ParsedTask> {
        if (!Profiles.load(context, person).shopping || System.currentTimeMillis() - time > RECENT_MS) return tasks
        val (all, rest) = shoppingTasks(tasks, owner, time, said)
        val (buy, unwritten) = if (read.isBlank()) all to emptyList() else all.partition { written(it, read) }
        if (unwritten.isNotEmpty()) Trail.note(context, "shopping, $person's summary: ${unwritten.size} thing(s) not written in the messages — left out")
        if (buy.isNotEmpty()) add(context, buy.map { Entry(it) }, person, time)
        return rest
    }

    /**
     * Whether a thing the summary took to buy is in what was written (`read`): the word it is (its first,
     * as a stem), in a word's form or after a letter ("ולחם"), as inSentence's things. The summary spelled
     * "צריך חצאת ברבע ל" (to leave at a quarter to) as a thing, "חצאית ברבע" — a skirt (S25, 12.11.2026).
     */
    internal fun written(thing: String, read: String): Boolean {
        val head = stems(thing).firstOrNull() ?: return true
        return words(read).any { w -> stem(w) == head || w.length > 3 && w[0] in "והלבמשכ" && stem(w.substring(1)) == head }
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
    /** `sure`: it asks ("תקנה בבקשה:") or a third of its lines are groceries: on the list at once.
     *  Otherwise the model is asked first (fromSentences): a checklist of errands, or a note of
     *  short lines ("…\nבהצלחה לכולנו"), went on the list whole (the user's, 4.11.2026). */
    data class ListMessage(val items: List<Entry>, val rest: String, val sure: Boolean = true)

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
        val sure = kinds.any { it == Kind.ASK } || groceries * 3 >= itemLines.size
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
        return ListMessage(items, rest.joinToString("\n"), sure)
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

    /** The thing an item is, without amount, marks, "ה" or "עוד", in one
     *  form whatever its number (stem): the same thing twice is one item,
     *  "בננה 3" and "בננות" too. */
    internal fun key(text: String): String = stems(text).joinToString(" ")

    private fun stems(text: String): List<String> = words(text).dropWhile { it in OPENER_WORDS }.map(::stem)

    private val OPENER_WORDS = setOf("גם", "וגם", "עוד", "ועוד", "קצת", "יותר")

    /** An item said with its amount: "בננה 3", "שתי חבילות ביצים". */
    private fun hasAmount(text: String): Boolean =
        text.replace("*", "").trim().let { SAID_AMOUNT.containsMatchIn(it) || AMOUNT.containsMatchIn(it) }

    private val FINAL = mapOf('ך' to 'כ', 'ם' to 'מ', 'ן' to 'נ', 'ף' to 'פ', 'ץ' to 'צ')

    /**
     * A word in one form, whatever its number: "בננה", "בננות" → "בננ";
     * "תפוח", "תפוחים" → "תפוח"; "עגבנייה", "עגבניות" → "עגבני"; "ומלפפון" →
     * "מלפפונ". Different things stay apart: "חלה" is "חל", "חלב" "חלב".
     */
    internal fun stem(word: String): String {
        var w = word.map { FINAL[it] ?: it }.joinToString("")
        if (w.length > 3 && w.startsWith("ו") && word !in VAV_WORDS) w = w.substring(1)
        w = when {
            w.length >= 4 && (w.endsWith("ימ") || w.endsWith("ות")) -> w.dropLast(2)
            w.length >= 3 && w.endsWith("ה") -> w.dropLast(1)
            else -> w
        }
        return w.replace("יי", "י")
    }

    private fun words(text: String): List<String> =
        text.replace("*", "").trim().replace(SAID_AMOUNT, "").replace(AMOUNT, "").lowercase().split(Regex("""[^\p{L}\p{N}%"']+"""))
            .map { it.trim('"', '\'') }.filter { it.isNotEmpty() }
            .map { if (it.length > 3 && it.startsWith("ה")) it.substring(1) else it }
}
