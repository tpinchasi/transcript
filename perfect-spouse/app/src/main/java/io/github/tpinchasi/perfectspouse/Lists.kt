package io.github.tpinchasi.perfectspouse

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** `from`: who asked for it, when it came from a summary (Lists.fromTasks); `added`: when. */
data class ListItem(val id: Long, val text: String, val done: Boolean = false, val from: String = "", val added: Long = 0)

/** `about`: what goes on it ("מה נכנס לרשימה"), in the user's words; with it,
 *  the list fills from summaries as the shopping list does (Lists.fromTasks). */
data class FixedList(val id: Long, val name: String, val items: List<ListItem> = emptyList(), val about: String = "") {
    val open: List<ListItem> get() = items.filter { !it.done }
}

/**
 * The user's own fixed lists ("לפני שבת": flowers, challah…), beside the
 * shopping list (Shopping) on משימות: the designer's "משימות קבועות"
 * (17.10.2026). A checklist kept as it is: what's ticked stays ticked until
 * the list is started over, for a list used again and again.
 */
object Lists {
    private fun file(context: Context) = File(context.filesDir, "lists.json")

    @Synchronized
    fun all(context: Context): List<FixedList> = runCatching {
        val a = JSONArray(file(context).readText())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val items = o.optJSONArray("items") ?: JSONArray()
            FixedList(
                o.getLong("id"), o.getString("name"),
                (0 until items.length()).map { j ->
                    val it = items.getJSONObject(j)
                    ListItem(it.getLong("id"), it.getString("text"), it.optBoolean("done"), it.optString("from"), it.optLong("added"))
                },
                o.optString("about"),
            )
        }
    }.getOrDefault(emptyList())

    fun get(context: Context, id: Long): FixedList? = all(context).firstOrNull { it.id == id }

    @Synchronized
    private fun write(context: Context, lists: List<FixedList>) {
        val a = JSONArray(lists.map { l ->
            JSONObject().put("id", l.id).put("name", l.name).put("about", l.about).put("items", JSONArray(l.items.map {
                JSONObject().put("id", it.id).put("text", it.text).put("done", it.done).put("from", it.from).put("added", it.added)
            }))
        })
        val tmp = File(file(context).path + ".tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(file(context))
        // A list shared with a group: the others' follows (Sharing).
        Sharing.later(context)
    }

    @Synchronized
    private fun update(context: Context, id: Long, change: (FixedList) -> FixedList?) =
        write(context, all(context).mapNotNull { if (it.id == id) change(it) else it })

    @Synchronized
    fun create(context: Context, name: String, about: String = ""): FixedList {
        val l = FixedList(System.currentTimeMillis(), name.trim(), about = about.trim())
        write(context, all(context) + l)
        return l
    }

    fun rename(context: Context, id: Long, name: String) = update(context, id) { it.copy(name = name.trim()) }

    fun setAbout(context: Context, id: Long, about: String) = update(context, id) { it.copy(about = about.trim()) }

    fun delete(context: Context, id: Long) = update(context, id) { null }

    /** Brings back a list deleted ("לבטל"). */
    @Synchronized
    fun restore(context: Context, list: FixedList) = write(context, all(context).filter { it.id != list.id } + list)

    fun add(context: Context, id: Long, texts: List<String>, from: String = "", added: Long = 0) = update(context, id) { l ->
        var next = (l.items.maxOfOrNull { it.id } ?: 0) + 1
        l.copy(items = l.items + texts.map { it.trim() }.filter { it.isNotEmpty() }.map { ListItem(next++, it, from = from, added = added) })
    }

    fun setDone(context: Context, id: Long, item: Long, done: Boolean) =
        update(context, id) { l -> l.copy(items = l.items.map { if (it.id == item) it.copy(done = done) else it }) }

    fun remove(context: Context, id: Long, item: Long) =
        update(context, id) { l -> l.copy(items = l.items.filter { it.id != item }) }

    /** Everything unticked, for the list's next round. */
    fun startOver(context: Context, id: Long) = update(context, id) { l -> l.copy(items = l.items.map { it.copy(done = false) }) }

    // ---- Filling a list from summaries, by what it says it takes.

    /**
     * `tasks` from a summary of `person`'s messages or call, at `time`: the
     * user's tasks without a day that one of their lists takes, by its "מה
     * נכנס לרשימה", go on that list instead (as the shopping list's do), and
     * the rest are returned. Which list, if any, the summary model is asked
     * on its own, as Watch and Family ask theirs. Only recent ones: going
     * back over old messages (CatchUp) fills no list.
     */
    fun fromTasks(context: Context, s: Summarizer, person: String, tasks: List<ParsedTask>, owner: String, time: Long): List<ParsedTask> {
        val lists = all(context).filter { it.about.isNotBlank() }
        if (lists.isEmpty() || System.currentTimeMillis() - time > Shopping.RECENT_MS) return tasks
        val asked = candidates(tasks, owner, time)
        if (asked.isEmpty()) return tasks
        val (system, user) = prompt(lists, asked)
        val answer = try {
            s.ask(system, user, maxTokens = 12 * asked.size + 20)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Lists", "asking which list failed", e)
            return tasks
        }
        val picks = picks(answer, asked.size, lists.size)
        android.util.Log.i("Lists", "${asked.size} asked, ${picks.size} on lists")
        picks.entries.groupBy({ it.value }, { itemText(asked[it.key], time) }).forEach { (li, texts) -> add(context, lists[li].id, texts, person, time) }
        val moved = picks.keys.map { asked[it] }.toSet()
        return tasks.filter { it !in moved }
    }

    /**
     * What a list may take: the user's tasks, not events, without a time.
     * With a day, too: what goes on "לפני שבת" has one ("לקנות פרחים וחלה"
     * came out dated that Saturday, on the emulator, 17.10.2026), unlike the
     * shopping list's; the day goes with it (itemText). A time is a reminder's.
     */
    internal fun candidates(tasks: List<ParsedTask>, owner: String, time: Long): List<ParsedTask> =
        tasks.filter { t -> !t.event && Reminders.isMine(t.who, owner) && !t.timed }

    /** The item: the task, with its day if it's not the day it was said ("לקנות פרחים · 24.10"). */
    internal fun itemText(t: ParsedTask, time: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val due = t.due?.let { day(it) }?.takeIf { it != day(time) } ?: return t.what
        return t.what + " · " + due.dayOfMonth + "." + due.monthValue
    }

    internal fun prompt(lists: List<FixedList>, tasks: List<ParsedTask>): Pair<String, String> {
        val system = "אתה ממיין משימות לרשימות של המשתמש, לפי מה שהמשתמש כתב שנכנס לכל רשימה. כתוב בעברית בלבד."
        val user = """הרשימות שלי, ומה נכנס לכל אחת:
${lists.mapIndexed { i, l -> "${i + 1}. ${l.name}: ${l.about.replace('\n', ' ')}" }.joinToString("\n")}

המשימות:
${tasks.mapIndexed { i, t -> "${i + 1}. ${t.what.replace('\n', ' ')}" }.joinToString("\n")}

לכל משימה כתוב שורה: מספר המשימה, נקודתיים, ומספר הרשימה שהיא שייכת אליה לפי מה שנכנס אליה; אם היא לא שייכת לאף רשימה — 0. למשל: "1: 0". רק אם ברור שהיא שייכת. בלי שום דבר נוסף."""
        return system to user
    }

    /** "1: 2
2: 0" → task index → list index (from 0); what's not a list, or said twice, left out. */
    internal fun picks(answer: String, tasks: Int, lists: Int): Map<Int, Int> {
        val seen = mutableMapOf<Int, Int?>()
        Regex("""(?m)^\s*(\d+)\s*[.:\-–]\s*(\d+)\s*$""").findAll(answer).forEach { m ->
            val t = m.groupValues[1].toInt() - 1
            val l = m.groupValues[2].toInt() - 1
            if (t !in 0 until tasks) return@forEach
            seen[t] = if (t in seen) null else l.takeIf { it in 0 until lists }
        }
        return seen.mapNotNull { (t, l) -> l?.let { t to it } }.toMap()
    }

    /** What summaries put on lists from `person` between `from` and `to`: list → items (for a notification). */
    fun addedFrom(context: Context, person: String, from: Long, to: Long): Map<FixedList, List<ListItem>> =
        all(context).associateWith { l -> l.items.filter { it.from == person && !it.done && it.added in from..to } }.filterValues { it.isNotEmpty() }

    /** A notification's lines: "ל״לפני שבת״: פרחים, חלה". */
    fun lines(added: Map<FixedList, List<ListItem>>): List<String> = added.map { (l, items) ->
        "ל״${l.name}״: " + items.take(3).joinToString(", ") { it.text } + if (items.size > 3) " ועוד ${items.size - 3}" else ""
    }
}
