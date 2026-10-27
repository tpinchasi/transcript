package io.github.tpinchasi.perfectspouse

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.util.Log
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Executors

/**
 * Events into the user's calendar — Google's, a shared family one, Samsung's
 * on the phone — through the phone's calendar: Google Calendar syncs them on
 * by itself, with no sign-in and no Google review. Per person or group
 * (ContactProfile.calendar: which calendar, or none), and one at a time
 * from an event ("להוסיף ליומן"). Each entry made is remembered with its
 * event: when the event moves, is renamed, cancelled or deleted, the entry
 * follows, after every change of a chat's tasks (Reminders.sync). What the
 * user changes in the calendar is theirs until the event changes in the
 * app; an entry they delete there isn't made again. Turning a person off
 * stops adding, and what was added keeps following. No alerts on the
 * entries: the app reminds already. (18.10.2026) Tasks of the user's with a
 * day go in too, at their time or as a whole day (the designer's, UX review
 * rounds 2 and 3: "אירועים ומשימות", 27.10.2026).
 */
object CalendarSync {
    private const val TAG = "CalendarSync"
    private const val HOUR = 3600_000L
    private const val DAY = 24 * HOUR

    val PERMISSIONS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

    data class Cal(val id: Long, val name: String, val account: String, val accountType: String, val color: Int, val primary: Boolean) {
        /** Kept on this phone only, not synced to an account. */
        val local: Boolean get() = accountType == CalendarContract.ACCOUNT_TYPE_LOCAL || accountType.contains("local", ignoreCase = true)
    }

    /** An entry the app made: its row in the calendar, which calendar, what it was made from (`sig`), and whether by hand. */
    data class Link(val event: Long, val calendar: Long, val sig: String, val manual: Boolean = false)

    fun allowed(context: Context): Boolean =
        PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** The calendars on the phone the user can add to, by account, the main one first. */
    fun calendars(context: Context): List<Cal> {
        if (!allowed(context)) return emptyList()
        val out = mutableListOf<Cal>()
        runCatching {
            context.contentResolver.query(
                Calendars.CONTENT_URI,
                arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE, Calendars.CALENDAR_COLOR, Calendars.IS_PRIMARY),
                "${Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${Calendars.VISIBLE} = 1 AND ${Calendars.SYNC_EVENTS} = 1",
                arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    out += Cal(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getString(3).orEmpty(), c.getInt(4), c.getInt(5) == 1)
                }
            }
        }.onFailure { Log.w(TAG, "couldn't list calendars", it) }
        return out.sortedWith(compareBy({ it.local }, { it.account }, { !it.primary }, { it.name }))
    }

    fun calendar(context: Context, id: Long?): Cal? = id?.let { i -> calendars(context).firstOrNull { it.id == i } }

    private fun prefs(context: Context) = context.getSharedPreferences("calendar", Context.MODE_PRIVATE)

    /** The calendar picked last: offered first for the next person. */
    fun defaultCalendar(context: Context): Long? = prefs(context).getLong("default", -1).takeIf { it >= 0 }

    fun setDefault(context: Context, id: Long) = prefs(context).edit().putLong("default", id).apply()

    private fun key(chat: String, task: Long) = "$chat\n$task"

    private fun links(context: Context): MutableMap<String, Link> = runCatching {
        val o = JSONObject(prefs(context).getString("links", "{}")!!)
        o.keys().asSequence().associateWith { k ->
            val l = o.getJSONObject(k)
            Link(l.getLong("e"), l.getLong("c"), l.getString("s"), l.optBoolean("m"))
        }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    private fun saveLinks(context: Context, links: Map<String, Link>, gone: Set<String>) {
        val o = JSONObject()
        links.forEach { (k, l) -> o.put(k, JSONObject().put("e", l.event).put("c", l.calendar).put("s", l.sig).put("m", l.manual)) }
        prefs(context).edit().putString("links", o.toString()).putStringSet("gone", gone).apply()
    }

    private fun gone(context: Context): Set<String> = prefs(context).getStringSet("gone", emptySet())!!.toSet()

    /** Whether `task` (of `chat`) has an entry in a calendar. */
    fun isIn(context: Context, chat: String, task: ChatTask): Boolean = links(context).containsKey(key(chat, task.id))

    /** What an entry is made from: when it changes, the entry follows. */
    internal fun signature(t: ChatTask): String = "${t.what}|${whenOf(t)}|${t.timed}"

    /** When its entry is: an event's time, a task's (its reminder: its own time, or 9:00 of its day). */
    private fun whenOf(t: ChatTask): Long? = if (t.event) t.at else t.due

    /** What to do in the calendar for `chat`'s events: entries to make, to change, and to delete. */
    internal class Plan(val add: List<ChatTask>, val change: List<Pair<ChatTask, Link>>, val delete: List<Pair<String, Link>>)

    /**
     * For `chat`'s `tasks`, given the entries made (`links`, by key) and the
     * ones the user deleted (`gone`): an event that's on, and not long past,
     * gets an entry if its person adds to a calendar (`auto`); one with an
     * entry that changed has it changed; one cancelled, done or gone from
     * the app has it deleted.
     */
    internal fun plan(chat: String, tasks: List<ChatTask>, links: Map<String, Link>, gone: Set<String>, auto: Boolean, now: Long, mine: (ChatTask) -> Boolean = { true }): Plan {
        val add = mutableListOf<ChatTask>()
        val change = mutableListOf<Pair<ChatTask, Link>>()
        val delete = mutableListOf<Pair<String, Link>>()
        val ids = tasks.map { key(chat, it.id) }.toSet()
        for (t in tasks) {
            val k = key(chat, t.id)
            val link = links[k]
            // An event, or a task of the user's with a day (not someone else's, nor one without a day).
            val on = (if (t.event) t.at != null else t.due != null && mine(t)) && !t.done && !t.cancelled
            when {
                link != null && !on -> delete += k to link
                link != null && link.sig != signature(t) -> change += t to link
                link == null && on && auto && k !in gone && whenOf(t)!! >= now - DAY -> add += t
            }
        }
        links.filterKeys { it.startsWith("$chat\n") && it !in ids }.forEach { (k, l) -> delete += k to l }
        return Plan(add, change, delete)
    }

    private val worker = Executors.newSingleThreadExecutor()

    /** `chat`'s entries brought up to date, off the caller's thread (Reminders.sync calls it after every change). */
    fun later(context: Context, chat: String) {
        val app = context.applicationContext
        worker.execute { runCatching { sync(app, chat) }.onFailure { Log.w(TAG, "couldn't sync $chat", it) } }
    }

    @Synchronized
    fun sync(context: Context, chat: String) {
        val links = links(context)
        val target = Profiles.load(context, chat).calendar
        if (!allowed(context) || (links.none { it.key.startsWith("$chat\n") } && target == null)) return
        val gone = gone(context).toMutableSet()
        val tasks = Chats.load(context, chat)?.tasks.orEmpty()
        val owner = MyVoice.load(context).name
        val p = plan(chat, tasks, links, gone, target != null && calendar(context, target) != null, System.currentTimeMillis()) { Reminders.isMine(it, owner) }
        for ((k, l) in p.delete) {
            delete(context, l.event)
            links.remove(k)
        }
        for ((t, l) in p.change) {
            val k = key(chat, t.id)
            if (!exists(context, l.event)) {
                // Deleted in the calendar: not made again.
                gone += k
                links.remove(k)
            } else {
                context.contentResolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, l.event), values(t, chat), null, null)
                links[k] = l.copy(sig = signature(t))
            }
        }
        for (t in p.add) insert(context, target!!, t, chat)?.let { links[key(chat, t.id)] = Link(it, target, signature(t)) }
        if (p.add.isNotEmpty() || p.change.isNotEmpty() || p.delete.isNotEmpty()) {
            Log.i(TAG, "$chat: +${p.add.size} ~${p.change.size} -${p.delete.size}")
            saveLinks(context, links, gone)
        }
    }

    /** "להוסיף ליומן" on one event, into `calendar`; it follows the event from then on. False if it couldn't. */
    @Synchronized
    fun add(context: Context, chat: String, task: ChatTask, calendar: Long): Boolean {
        if (!allowed(context) || task.at == null) return false
        val id = insert(context, calendar, task, chat) ?: return false
        val links = links(context)
        links[key(chat, task.id)] = Link(id, calendar, signature(task), manual = true)
        saveLinks(context, links, gone(context) - key(chat, task.id))
        return true
    }

    /** "להסיר מהיומן": its entry deleted, and not made again. */
    @Synchronized
    fun remove(context: Context, chat: String, task: ChatTask) {
        val links = links(context)
        val k = key(chat, task.id)
        links.remove(k)?.let { delete(context, it.event) }
        saveLinks(context, links, gone(context) + k)
    }

    private fun values(t: ChatTask, chat: String): ContentValues = ContentValues().apply {
        put(Events.TITLE, t.what)
        put(Events.DESCRIPTION, "מ-IFocus · $chat")
        val at = whenOf(t)!!
        if (t.timed) {
            put(Events.DTSTART, at)
            put(Events.DTEND, at + HOUR)
            put(Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
            put(Events.ALL_DAY, 0)
        } else {
            // A whole day: midnight to midnight in UTC, as calendars keep them.
            val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
            val start = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            put(Events.DTSTART, start)
            put(Events.DTEND, start + DAY)
            put(Events.EVENT_TIMEZONE, "UTC")
            put(Events.ALL_DAY, 1)
        }
    }

    private fun insert(context: Context, calendar: Long, t: ChatTask, chat: String): Long? = runCatching {
        val v = values(t, chat).apply {
            put(Events.CALENDAR_ID, calendar)
            put(Events.HAS_ALARM, 0)
        }
        context.contentResolver.insert(Events.CONTENT_URI, v)?.let { ContentUris.parseId(it) }
    }.onFailure { Log.w(TAG, "couldn't add an event", it) }.getOrNull()

    private fun delete(context: Context, event: Long) {
        runCatching { context.contentResolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, event), null, null) }
            .onFailure { Log.w(TAG, "couldn't delete an event", it) }
    }

    /** Still in the calendar: not deleted there (a deleted one waits, marked, until it's synced). */
    private fun exists(context: Context, event: Long): Boolean = runCatching {
        context.contentResolver.query(
            ContentUris.withAppendedId(Events.CONTENT_URI, event), arrayOf(Events._ID, Events.DELETED), null, null, null,
        )?.use { c -> c.moveToFirst() && c.getInt(1) == 0 } ?: false
    }.getOrDefault(false)
}
