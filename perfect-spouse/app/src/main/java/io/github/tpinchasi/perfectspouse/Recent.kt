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

    @Synchronized
    fun add(context: Context, name: String, messages: List<ChatMessage>) {
        if (messages.isEmpty()) return
        val f = file(context, name)
        val have = keys.getOrPut(name) { read(f).mapTo(HashSet()) { key(it.time, it.sender, it.text) } }
        val now = System.currentTimeMillis()
        val new = messages.filter { now - it.time < KEEP_MS && have.add(key(it.time, it.sender, it.text)) }
        if (new.isEmpty()) return
        if (prefs(context).getLong("since", 0) == 0L) prefs(context).edit().putLong("since", now).apply()
        try {
            f.appendText(new.joinToString("") { m ->
                JSONObject().put("t", m.time).put("s", m.sender ?: JSONObject.NULL).put("x", m.text).put("m", m.sms).toString() + "\n"
            })
        } catch (e: Exception) {
            Log.w(TAG, "couldn't keep a message", e)
        }
    }

    private fun read(f: File): List<ChatMessage> {
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { l ->
            runCatching {
                val o = JSONObject(l)
                val sender = if (o.isNull("s")) null else o.getString("s")
                Chats.message(o.getLong("t"), sender, o.getString("x")).copy(sms = o.optBoolean("m"))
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

    /** Since when messages are kept (this version of the app): before that,
     *  only an export from WhatsApp has them. 0: nothing kept yet. */
    fun keptSince(context: Context): Long = prefs(context).getLong("since", 0)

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
            val kept = lines.filter { l -> runCatching { now - JSONObject(l).getLong("t") < KEEP_MS }.getOrDefault(false) }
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
        prefs(context).edit().remove("since").apply()
        keys.clear()
    }
}
