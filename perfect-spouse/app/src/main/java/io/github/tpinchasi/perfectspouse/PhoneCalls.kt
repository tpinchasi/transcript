package io.github.tpinchasi.perfectspouse

import android.app.Notification
import android.app.Person
import android.content.Context
import android.os.Build
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * The phone's calls as the app sees them: when each one rang or was placed,
 * was answered and ended (the phone state: CallReceiver), and who it was
 * with when that's someone followed (the Phone app's own call notification:
 * MessageListener). Only to tell which call a recording is when its file
 * name doesn't say (Asus's "Call recording 3"; one shared from Google's
 * Phone app): nothing is kept about calls with anyone else, and nothing
 * older than 30 days.
 */
object PhoneCalls {
    data class Call(val start: Long, val answered: Long, val end: Long, val who: String?) {
        /** How long it was talked: about a recording's length. */
        val talkMs: Long get() = if (answered > 0) end - answered else 0

        fun json(): JSONObject = JSONObject().put("start", start).put("answered", answered).put("end", end).apply { who?.let { put("who", it) } }

        companion object {
            fun of(o: JSONObject) = Call(o.getLong("start"), o.optLong("answered"), o.getLong("end"), o.optString("who").takeIf { it.isNotEmpty() })
        }
    }

    private const val PREFS = "phoneCalls"
    private const val KEEP_MS = 30 * 24 * 3600_000L
    private const val KEEP = 200

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Ringing, or being placed: a call begins (if one isn't going on already). */
    @Synchronized
    fun ringing(context: Context, now: Long = System.currentTimeMillis()) {
        val p = prefs(context)
        if (p.getLong("start", 0) == 0L) p.edit().putLong("start", now).putLong("answered", 0).remove("who").apply()
    }

    /** Answered, or placed (the phone goes off hook either way). */
    @Synchronized
    fun offHook(context: Context, now: Long = System.currentTimeMillis()) {
        ringing(context, now)
        val p = prefs(context)
        if (p.getLong("answered", 0) == 0L) p.edit().putLong("answered", now).apply()
    }

    /** Hung up: kept if it was answered (one that only rang left no recording). */
    @Synchronized
    fun idle(context: Context, now: Long = System.currentTimeMillis()) {
        val p = prefs(context)
        val start = p.getLong("start", 0)
        if (start == 0L) return
        val answered = p.getLong("answered", 0)
        val calls = if (answered > 0) (calls(context) + Call(start, answered, now, p.getString("who", null)))
            .filter { now - it.end < KEEP_MS }.takeLast(KEEP) else calls(context)
        p.edit().putString("calls", JSONArray(calls.map { it.json() }).toString())
            .putLong("start", 0).putLong("answered", 0).remove("who").apply()
    }

    /**
     * The Phone app's notification of the call going on (any maker's: by
     * its category): if it names someone followed, the call is with them.
     * Its title is the name or number on most; Android 12's call style
     * gives the person.
     */
    fun saw(context: Context, sbn: StatusBarNotification) {
        if (prefs(context).getLong("start", 0) == 0L) return
        val e = sbn.notification.extras
        val person = if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            (e.getParcelable(Notification.EXTRA_CALL_PERSON) as? Person)?.name?.toString()
        } else null
        val texts = listOfNotNull(
            person,
            e.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            e.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
        )
        whoIn(Settings.load(context), texts)?.let { synchronized(this) { prefs(context).edit().putString("who", it).apply() } }
    }

    private val NUMBER = Regex("""\+?\d[\d\s\-()]{6,}\d""")

    /** The followed person a call notification's texts name, by name or number. */
    fun whoIn(settings: Settings, texts: List<String>): String? {
        val clean = texts.map { t -> t.filterNot { it in "‎‏‪‫‬‭‮" }.trim() }.filter { it.isNotEmpty() }
        return clean.firstNotNullOfOrNull { settings.contactFor(it) }
            ?: clean.flatMap { t -> NUMBER.findAll(t).map { it.value } }.firstNotNullOfOrNull { settings.contactFor(it) }
    }

    fun calls(context: Context): List<Call> = runCatching {
        val a = JSONArray(prefs(context).getString("calls", "[]"))
        (0 until a.length()).map { Call.of(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    /** Lengths as close as recorders keep them: within 20 seconds, or a fifth of the call. */
    private fun sameLength(talkMs: Long, recordingMs: Long) = recordingMs <= 0 || abs(talkMs - recordingMs) <= maxOf(20_000, recordingMs / 5)

    /** The call a recording that turned up at `addedMs` is of: one that was
     *  talked about as long, and ended a little before (the recorder may
     *  also have listed it as it began). */
    fun match(calls: List<Call>, addedMs: Long, durationMs: Long): Call? =
        calls.filter { it.answered > 0 && addedMs in (it.answered - 60_000)..(it.end + 10 * 60_000) && sameLength(it.talkMs, durationMs) }
            .minByOrNull { abs(it.end - addedMs) }

    /** For a recording shared by hand, later: the recent calls as long as it, latest first. */
    fun likely(calls: List<Call>, durationMs: Long, now: Long = System.currentTimeMillis()): List<Call> =
        calls.filter { it.answered > 0 && now - it.end < 3 * 24 * 3600_000L && sameLength(it.talkMs, durationMs) }.sortedByDescending { it.end }

    /** The call matched to this recording before, kept by its name (calls are kept for a month). */
    fun matched(context: Context, fileName: String): Call? =
        prefs(context).getString("matched:$fileName", null)?.let { runCatching { Call.of(JSONObject(it)) }.getOrNull() }

    /** Which call a recording whose name doesn't say is: matched once, then kept. */
    fun forRecording(context: Context, fileName: String, addedMs: Long, durationMs: Long): Call? =
        matched(context, fileName) ?: match(calls(context), addedMs, durationMs)?.also {
            prefs(context).edit().putString("matched:$fileName", it.json().toString()).apply()
        }
}
