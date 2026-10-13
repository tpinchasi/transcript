package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Messages from chats that aren't followed, kept [DAYS] days on the phone
 * (never anywhere else) and then deleted: WhatsApp's notifications are the
 * only way to its messages, so without these, adding someone would start
 * from their next message, and the one that made the user add them would be
 * lost. Nothing here is summarized or shown until its chat is added and the
 * user chooses to bring it in (CatchUp).
 *
 * WhatsApp's, and SMS (MessageListener) for when the app may not read the
 * phone's SMS (SmsInbox). One file per chat, a JSON line per message, added
 * to as messages come; [prune] drops what's older than [DAYS] days.
 *
 * With WhatsApp linked (WhatsAppLink), its messages come from there, and so
 * does the history WhatsApp sends when it's linked (up to a year back): that
 * is kept [DAYS] days from when it came, however old it is.
 */
object Recent {
    private const val TAG = "Recent"
    const val DAYS = 30
    private const val KEEP_MS = DAYS * 24 * 3600_000L
    private const val PRUNE_EVERY_MS = 12 * 3600_000L

    private fun dir(context: Context) = File(context.filesDir, "recent").apply { mkdirs() }
    private fun file(context: Context, name: String) = File(dir(context), URLEncoder.encode(name, "UTF-8") + ".jsonl")
    private fun prefs(context: Context) = context.getSharedPreferences("recent", Context.MODE_PRIVATE)

    /** What each chat's file has (a notification repeats the unread
     *  messages each time): read once per chat while the app runs. */
    private val keys = HashMap<String, HashSet<String>>()

    private fun key(time: Long, sender: String?, text: String) = "$time\u0001${sender.orEmpty()}\u0001${text.hashCode()}"

    /** `history`: WhatsApp's history, sent when it was linked (kept DAYS days from now). */
    @Synchronized
    fun add(context: Context, name: String, messages: List<ChatMessage>, history: Boolean = false) {
        if (messages.isEmpty()) return
        val f = file(context, name)
        val have = keys.getOrPut(name) { read(f).mapTo(HashSet()) { key(it.time, it.sender, it.text) } }
        val now = System.currentTimeMillis()
        val new = messages.filter { (history || now - it.time < KEEP_MS) && have.add(key(it.time, it.sender, it.text)) }
        if (new.isEmpty()) return
        val p = prefs(context)
        if (p.getLong("since", 0) == 0L) p.edit().putLong("since", now).apply()
        if (history) {
            val from = new.minOf { it.time }
            p.edit().putLong("historyUntil", now + KEEP_MS)
                .putLong("historyFrom", p.getLong("historyFrom", from).coerceAtMost(from)).apply()
        }
        try {
            f.appendText(new.joinToString("") { m -> line(m, if (history) now + KEEP_MS else null).toString() + "\n" })
        } catch (e: Exception) {
            Log.w(TAG, "couldn't keep a message", e)
        }
    }

    /** A message as a line: with its voice message or picture if it came from
     *  WhatsAppLink (to fetch them once brought in), and when to delete it
     *  (`until`, history), if not DAYS days after it was sent. */
    private fun line(m: ChatMessage, until: Long?): JSONObject = JSONObject().apply {
        put("t", m.time).put("s", m.sender ?: JSONObject.NULL).put("x", m.text).put("m", m.sms)
        if (m.linked) put("l", true)
        if (m.history) put("h", true)
        until?.let { put("k", it) }
        m.voice?.takeIf { m.linked }?.let { v ->
            put("v", JSONObject().put("n", v.seconds ?: JSONObject.NULL).put("w", v.source ?: JSONObject.NULL).put("e", v.error ?: JSONObject.NULL))
        }
        m.media?.takeIf { m.linked }?.let { d ->
            put("d", JSONObject().put("k", d.kind).put("n", d.name ?: JSONObject.NULL).put("w", d.source ?: JSONObject.NULL).put("e", d.error ?: JSONObject.NULL))
        }
    }

    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)

    private fun read(f: File): List<ChatMessage> {
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { l ->
            runCatching {
                val o = JSONObject(l)
                val sender = o.str("s")
                val v = o.optJSONObject("v")
                val d = o.optJSONObject("d")
                // From a notification, its text says what it is ("🎤 Voice message (0:12)").
                val m = if (v == null && d == null) Chats.message(o.getLong("t"), sender, o.getString("x"))
                else ChatMessage(
                    o.getLong("t"), sender, o.getString("x"),
                    voice = v?.let { VoiceNote(if (it.isNull("n")) null else it.getInt("n"), source = it.str("w"), error = it.str("e")) },
                    media = d?.let { MediaNote(it.getString("k"), it.str("n"), source = it.str("w"), error = it.str("e")) },
                )
                m.copy(sms = o.optBoolean("m"), linked = o.optBoolean("l"), history = o.optBoolean("h"))
            }.getOrNull()
        }
    }

    /** The chats kept, by name as their notifications showed it. */
    @Synchronized
    fun names(context: Context): List<String> =
        dir(context).listFiles { f -> f.name.endsWith(".jsonl") }?.map { URLDecoder.decode(it.name.removeSuffix(".jsonl"), "UTF-8") }.orEmpty()

    /** `name`'s messages from `since` (epoch ms), oldest first. */
    @Synchronized
    fun messages(context: Context, name: String, since: Long): List<ChatMessage> =
        read(file(context, name)).filter { it.time >= since }.distinctBy { key(it.time, it.sender, it.text) }.sortedBy { it.time }

    /** Since when WhatsApp's messages are here to bring in: since this version
     *  of the app (at most DAYS days back), or, for DAYS days after WhatsApp
     *  was linked, as far back as its history went. Before that, only an
     *  export from WhatsApp has them. */
    fun keptFrom(context: Context): Long {
        val now = System.currentTimeMillis()
        val p = prefs(context)
        val kept = maxOf(p.getLong("since", 0).takeIf { it > 0 } ?: now, now - KEEP_MS)
        val history = p.getLong("historyFrom", 0).takeIf { it > 0 && p.getLong("historyUntil", 0) > now }
        return history?.let { minOf(it, kept) } ?: kept
    }

    /** Drops what's older than [DAYS] days; at most twice a day. */
    @Synchronized
    fun prune(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - prefs(context).getLong("pruned", 0) < PRUNE_EVERY_MS) return
        prefs(context).edit().putLong("pruned", now).apply()
        for (f in dir(context).listFiles().orEmpty()) {
            if (now - f.lastModified() > KEEP_MS) {
                f.delete()
                continue
            }
            val lines = f.readLines()
            val kept = lines.filter { l ->
                runCatching {
                    val o = JSONObject(l)
                    if (o.has("k")) o.getLong("k") > now else now - o.getLong("t") < KEEP_MS
                }.getOrDefault(false)
            }
            if (kept.isEmpty()) f.delete()
            else if (kept.size < lines.size) f.writeText(kept.joinToString("") { it + "\n" })
        }
        keys.clear()
    }

    /** Everything about `name` was deleted: what's kept here too. */
    @Synchronized
    fun delete(context: Context, name: String) {
        file(context, name).delete()
        keys.remove(name)
    }

    @Synchronized
    fun deleteAll(context: Context) {
        dir(context).deleteRecursively()
        prefs(context).edit().remove("since").remove("historyFrom").remove("historyUntil").apply()
        keys.clear()
    }
}
