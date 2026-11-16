package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs

/** A voice message. The notification only says "🎤 Voice message (0:12)";
 *  the audio is the file WhatsApp saves, matched by time and length
 *  (Chats.matchVoiceFiles), copied into app storage and transcribed. */
data class VoiceNote(
    /** Length from the notification, if it said. */
    val seconds: Int?,
    /** WhatsApp's file, once matched (so it isn't matched twice); or, from
     *  WhatsAppLink, what to fetch it with ("whatsapp:…"). */
    val source: String? = null,
    /** The copy in Chats.voiceDir. */
    val file: String? = null,
    val transcript: String? = null,
    /** No file turned up for it, or it couldn't be transcribed. */
    val error: String? = null,
)

/** A picture, document or short video. The notification says "📷 Photo"
 *  (with any caption), "📄 name.pdf" or "🎥 Video"; the file is the one
 *  WhatsApp saves (or one shared into the app), read by Gemma's vision part
 *  (ImageReader) — a video by its middle frame, and its sound transcribed;
 *  a Word, Excel or PowerPoint file by Documents. Or a Google document
 *  linked in the message (Links): its `source` is the link. */
data class MediaNote(
    /** "image", "document", "video", or "link" (Links.KIND). */
    val kind: String,
    /** A document's file name, or a picture's or video's caption, from the
     *  notification; a linked document's name, from Google. */
    val name: String? = null,
    /** WhatsApp's file, once matched (so it isn't matched twice); or, from
     *  WhatsAppLink, what to fetch it with ("whatsapp:…"). */
    val source: String? = null,
    /** The copy in Chats.mediaDir. */
    val file: String? = null,
    /** What was read in it. */
    val text: String? = null,
    val error: String? = null,
    /** What's said in a video (its sound, transcribed); "" if nothing is. */
    val speech: String? = null,
    /** A linked sign-up sheet: its free rows (turns, things to bring) when it
     *  was opened (SignUps); 0 once the user signed up in it here. */
    val free: Int? = null,
    /** Of a linked sign-up sheet, what the user's family is down for already
     *  (SignUps.Found.mine: "עופרי — שתייה"), as read last; null: nothing. */
    val mine: String? = null,
    /** "להתעלם" on the offer to sign up: not offered on the person's page (the messages page's button stays). */
    val ignored: Boolean = false,
    /** When `free` and `mine` were last read from the sheet (Links.refreshSignUps); 0: when it was opened. */
    val checked: Long = 0,
    /** A sign-up sheet told of in a notification already: once per sheet (TranscribeService.notifySignUp). */
    val notified: Boolean = false,
) {
    val isImage: Boolean get() = kind == "image"
    val isVideo: Boolean get() = kind == "video"
    val isLink: Boolean get() = kind == Links.KIND
}

/** A message as its notification showed it. `sender` null: the phone's
 *  owner (a reply sent from the notification, or something shared into
 *  the app). */
data class ChatMessage(
    val time: Long,
    val sender: String?,
    val text: String,
    val voice: VoiceNote? = null,
    val media: MediaNote? = null,
    /** An SMS (from the phone's messaging app), not WhatsApp (MessageListener). */
    val sms: Boolean = false,
    /** Brought in from before (the phone's SMS, a WhatsApp export: CatchUp),
     *  with the user's own messages, not from a notification. */
    val history: Boolean = false,
    /** From WhatsApp as a linked device (WhatsAppLink), not a notification:
     *  every message is there, the user's own too. */
    val linked: Boolean = false,
    /** An email, from Gmail's notification (Mail.kt): its subject, then its first lines. */
    val email: Boolean = false,
    /** Forwarded (WhatsApp says so to a linked device only): someone else wrote it, the sender
     *  passed it on. Marked in what the model reads (the user, 11.11.2026: it was read as the
     *  sender's own words). */
    val forwarded: Boolean = false,
)

/** A reminder from a summary of the messages between `from` and `to`
 *  (epoch ms), or of a call. `due`: when to notify (Reminders), if said. */
data class ChatTask(
    val who: String,
    val what: String,
    val from: Long,
    val to: Long,
    val done: Boolean = false,
    val due: Long? = null,
    val id: Long = 0,
    /** Where it came from: "" WhatsApp messages, "call:<recording file name>" a call. */
    val source: String = "",
    /** An event (a wedding, a meeting) rather than something to do: when it
     *  is (`due` is when to be reminded, see Chats.eventReminder). */
    val at: Long? = null,
    /** `at` has a time of day. */
    val timed: Boolean = false,
    /** Cancelled by later messages or a call (Chats.parseChanges): done, shown "לא מתקיים". */
    val cancelled: Boolean = false,
    /** The event (its id) this is for (Chats.eventFor): shown and notified
     *  with it, not on its own, and cancelled with it. */
    val of: Long? = null,
    /** It repeats (Repeat.encode()): ticked off, it moves on to its next time. */
    val repeat: String? = null,
    /** The messages said it repeats ("כל יום שלישי"): waits for the user's
     *  yes (ReminderSheet) before it does. */
    val repeatSuggested: String? = null,
    /** The heads-up before it, in minutes, chosen for this one (ReminderSheet);
     *  null: Settings' (eventLeadMinutes, taskLeadMinutes); 0: none. */
    val lead: Int? = null,
    /** An event the user wants no reminders of (ReminderSheet). */
    val quiet: Boolean = false,
    /** A task the user marked as a favourite: first on משימות (UX review, 21.10.2026). */
    val favorite: Boolean = false,
    /** The model's reason for it ("למה: …" on its line), a few words. */
    val why: String? = null,
    /** The messages it came from, as "who: what they wrote" (a picture: what
     *  was read in it), found by their words (Chats.withSources); up to a few. */
    val sources: List<String> = emptyList(),
    /** Signed up in a sheet by the app, for this (SignUps.Registration.encode: the sheet, the cell, the text). */
    val signUp: String? = null,
    /** Changed by the user (ReminderSheet, "עריכה"): the words it was made with. Kept as the user
     *  wrote it: summarized again, it isn't replaced, and its old words don't bring it back (merge). */
    val original: String? = null,
) {
    val event: Boolean get() = at != null
}

/** A personal detail worth remembering about the person ("loves peonies",
 *  "her boss is giving her a hard time"), from a summary's "לזכור" section
 *  (Chats.parseNotes). `time`: when it was said; `source` as in ChatTask. */
data class PersonNote(val text: String, val time: Long, val source: String = "", val id: Long = 0)

/** A reminder (or an event, from the summary's "אירועים"/"Events") as the
 *  model wrote it; `timed`: `due` has a time of day, not just a date. */
data class ParsedTask(
    val who: String, val what: String, val due: Long? = null, val timed: Boolean = false, val event: Boolean = false,
    /** "| חוזר: כל שבוע" on its line (Repeat.encode()): suggested, not set. */
    val repeat: String? = null,
    /** "| למה: …" on its line: the model's reason, a few words. */
    val why: String? = null,
    /** The messages it came from (Chats.withSources), as ChatTask.sources. */
    val sources: List<String> = emptyList(),
    /** The same day a week on, when the model left both ("2026-10-28 או 2026-11-04": a day's
     *  name said on that day, Chats.annotateDates); `due` is the first. Settled by Chats.settle. */
    val other: Long? = null,
    /** The last check wasn't sure of it (RealTask): saved apart, for the user to keep or not (Chat.review). */
    val review: Boolean = false,
)

/** A reminder or event already saved that new messages cancel, or move to
 *  `at` (Chats.parseChanges). */
data class Change(val task: ChatTask, val cancelled: Boolean, val at: Long? = null, val timed: Boolean = false)

data class ChatSummary(
    val text: String,
    val model: String,
    val ms: Long,
    val passes: Int,
    /** The messages summarized: first and last time, and how many. */
    val from: Long,
    val to: Long,
    val messages: Int,
    /** Of `ms`, loading the model (0: it was still loaded). */
    val loadMs: Long = 0,
)

/** A task as it's saved in its chat's file. */
internal fun ChatTask.toJson(): JSONObject = JSONObject().apply {
    put("who", who)
    put("what", what)
    put("from", from)
    put("to", to)
    put("done", done)
    put("due", due ?: JSONObject.NULL)
    put("id", id)
    put("source", source)
    put("at", at ?: JSONObject.NULL)
    put("timed", timed)
    if (cancelled) put("cancelled", true)
    put("of", of ?: JSONObject.NULL)
    repeat?.let { put("repeat", it) }
    repeatSuggested?.let { put("repeatSuggested", it) }
    lead?.let { put("lead", it) }
    if (quiet) put("quiet", true)
    if (favorite) put("favorite", true)
    why?.let { put("why", it) }
    if (sources.isNotEmpty()) put("sources", JSONArray(sources))
    signUp?.let { put("signUp", it) }
    original?.let { put("original", it) }
}

/** A task as read from its chat's file. */
internal fun chatTaskOf(t: JSONObject): ChatTask {
    fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)
    return ChatTask(
        t.getString("who"), t.getString("what"), t.getLong("from"), t.getLong("to"), t.optBoolean("done"),
        if (t.isNull("due")) null else t.optLong("due"),
        t.optLong("id", (t.getString("what") + t.getLong("from")).hashCode().toLong()),
        t.optString("source"),
        if (t.isNull("at")) null else t.optLong("at"),
        t.optBoolean("timed"),
        t.optBoolean("cancelled"),
        if (t.isNull("of")) null else t.optLong("of"),
        t.str("repeat"),
        t.str("repeatSuggested"),
        if (t.has("lead")) t.optInt("lead") else null,
        t.optBoolean("quiet"),
        t.optBoolean("favorite"),
        t.str("why"),
        t.optJSONArray("sources")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(),
        t.str("signUp"),
        t.str("original"),
    )
}

/** The saved messages of one WhatsApp chat, by its name as the
 *  notifications show it (the contact, or the group). */
data class Chat(
    val name: String,
    val group: Boolean = false,
    /** A service, not a person: a clinic, a bank — SMS with appointments
     *  and deadlines, saved without the user following the sender (Sms.kt). */
    val service: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    /** Oldest first: each burst of messages gets its own (ChatSummaryJob). */
    val summaries: List<ChatSummary> = emptyList(),
    val tasks: List<ChatTask> = emptyList(),
    /** Newest last. */
    val notes: List<PersonNote> = emptyList(),
    /** Messages up to this time were taken off the queue by the user
     *  (TranscribeService.remove): not summarized by themselves. */
    val skippedTo: Long = 0,
    /** Tasks the last check wasn't sure of (RealTask): "לבדיקה", for the user to keep or not; no
     *  reminders, lists or notifications until kept (Chats.keepReview). */
    val review: List<ChatTask> = emptyList(),
    /** Tasks the user said aren't tasks ("לא משימה"), as Chats.taskKey: not made again. */
    val dismissed: List<String> = emptyList(),
) {
    val summary: ChatSummary? get() = summaries.lastOrNull()

    /** Time of the last message summarized, or skipped: later ones are new. */
    val watermark: Long get() = maxOf(summaries.maxOfOrNull { it.to } ?: 0L, skippedTo)

    /** The messages after the watermark. */
    val unsummarized: List<ChatMessage> get() = watermark.let { w -> messages.filter { it.time > w } }

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("group", group)
        put("service", service)
        put("messages", JSONArray().apply {
            messages.forEach { m ->
                put(JSONObject().apply {
                    put("time", m.time)
                    put("sender", m.sender ?: JSONObject.NULL)
                    put("text", m.text)
                    if (m.sms) put("sms", true)
                    if (m.history) put("history", true)
                    if (m.linked) put("linked", true)
                    if (m.email) put("email", true)
                    if (m.forwarded) put("forwarded", true)
                    m.voice?.let { v ->
                        put("voice", JSONObject().apply {
                            put("seconds", v.seconds ?: JSONObject.NULL)
                            put("source", v.source ?: JSONObject.NULL)
                            put("file", v.file ?: JSONObject.NULL)
                            put("transcript", v.transcript ?: JSONObject.NULL)
                            put("error", v.error ?: JSONObject.NULL)
                        })
                    }
                    m.media?.let { d ->
                        put("media", JSONObject().apply {
                            put("kind", d.kind)
                            put("name", d.name ?: JSONObject.NULL)
                            put("source", d.source ?: JSONObject.NULL)
                            put("file", d.file ?: JSONObject.NULL)
                            put("text", d.text ?: JSONObject.NULL)
                            put("error", d.error ?: JSONObject.NULL)
                            d.speech?.let { put("speech", it) }
                            d.free?.let { put("free", it) }
                            d.mine?.let { put("mine", it) }
                            if (d.ignored) put("ignored", true)
                            if (d.checked > 0) put("checked", d.checked)
                            if (d.notified) put("notified", true)
                        })
                    }
                })
            }
        })
        if (skippedTo > 0) put("skippedTo", skippedTo)
        put("summaries", JSONArray().apply {
            summaries.forEach { s ->
                put(JSONObject().apply {
                    put("text", s.text)
                    put("model", s.model)
                    put("ms", s.ms)
                    put("passes", s.passes)
                    put("from", s.from)
                    put("to", s.to)
                    put("messages", s.messages)
                    put("load_ms", s.loadMs)
                })
            }
        })
        put("tasks", JSONArray().apply { tasks.forEach { put(it.toJson()) } })
        if (review.isNotEmpty()) put("review", JSONArray().apply { review.forEach { put(it.toJson()) } })
        if (dismissed.isNotEmpty()) put("dismissed", JSONArray(dismissed))
        put("notes", JSONArray().apply {
            notes.forEach { n ->
                put(JSONObject().put("text", n.text).put("time", n.time).put("source", n.source).put("id", n.id))
            }
        })
    }

    companion object {
        private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)

        fun fromJson(o: JSONObject): Chat {
            val msgs = o.getJSONArray("messages")
            val tasks = o.optJSONArray("tasks") ?: JSONArray()
            val notes = o.optJSONArray("notes") ?: JSONArray()
            return Chat(
                name = o.getString("name"),
                group = o.optBoolean("group"),
                service = o.optBoolean("service"),
                skippedTo = o.optLong("skippedTo"),
                review = o.optJSONArray("review")?.let { a -> List(a.length()) { chatTaskOf(a.getJSONObject(it)) } }.orEmpty(),
                dismissed = o.optJSONArray("dismissed")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(),
                messages = List(msgs.length()) { i ->
                    val m = msgs.getJSONObject(i)
                    ChatMessage(
                        m.getLong("time"), m.str("sender"), m.getString("text"),
                        m.optJSONObject("voice")?.let { v ->
                            VoiceNote(
                                if (v.isNull("seconds")) null else v.getInt("seconds"),
                                v.str("source"), v.str("file"), v.str("transcript"), v.str("error"),
                            )
                        },
                        m.optJSONObject("media")?.let { d ->
                            MediaNote(
                                d.getString("kind"), d.str("name"), d.str("source"), d.str("file"), d.str("text"), d.str("error"), d.optString("speech", null),
                                if (d.has("free")) d.optInt("free") else null,
                                d.str("mine"),
                                d.optBoolean("ignored"),
                                d.optLong("checked"),
                                d.optBoolean("notified"),
                            )
                        },
                        m.optBoolean("sms"),
                        m.optBoolean("history"),
                        m.optBoolean("linked"),
                        m.optBoolean("email"),
                        m.optBoolean("forwarded"),
                    )
                },
                // One "summary" in chats saved before there were several.
                summaries = (o.optJSONArray("summaries") ?: JSONArray().apply { o.optJSONObject("summary")?.let { put(it) } }).let { a ->
                    List(a.length()) { i ->
                        val s = a.getJSONObject(i)
                        ChatSummary(
                            s.getString("text"), s.optString("model"), s.optLong("ms"), s.optInt("passes", 1),
                            s.getLong("from"), s.getLong("to"), s.optInt("messages"), s.optLong("load_ms"),
                        )
                    }
                    // Two of the same messages (saved before saveSummary replaced them,
                    // 18.10.2026): the later one.
                }.asReversed().distinctBy { it.from to it.to }.asReversed(),
                // "אין" saved as a reminder or a detail before Chats.isNothing caught every
                // form of it; reminders saved before they went with events, linked now.
                tasks = List(tasks.length()) { i ->
                    val t = tasks.getJSONObject(i)
                    chatTaskOf(t) to t.has("of")
                }.filterNot { Chats.isNothing(it.first.what) }.let { all ->
                    val list = all.map { it.first }
                    // An event already cancelled takes what's for it along ("לא מתקיים").
                    all.map { (t, linked) ->
                        if (linked) t
                        else Chats.eventFor(t, list, cancelledToo = true)?.let { e -> t.copy(of = e.id, done = t.done || e.cancelled, cancelled = e.cancelled) } ?: t
                    }
                },
                notes = List(notes.length()) { i ->
                    val n = notes.getJSONObject(i)
                    PersonNote(n.getString("text"), n.getLong("time"), n.optString("source"), n.optLong("id"))
                }.filterNot { Chats.isNothing(it.text) },
            )
        }
    }
}

/**
 * Chats followed through their notifications (MessageListener): WhatsApp, SMS;
 * each is <name>.json in app storage. Only the chats the user follows are
 * saved; for the rest, only the names are kept, to offer them.
 *
 * Changes go through [update], which holds the lock while it reads and
 * writes: the listener, the service and the UI all change chats.
 */
object Chats {
    private const val TAG = "Chats"
    private const val SEEN = "whatsapp_seen"
    private const val MAX_SEEN = 30
    private const val MAX_SUMMARIES = 100
    private const val MAX_NOTES = 300
    /** The same message seen twice (its notification, the phone's SMS): this close in time. */
    private const val SAME_MESSAGE_MS = 10 * 60_000L
    /** Like Summarizer.MAX_LINE_CHARS: longer messages go on several lines. */
    private const val MAX_LINE_CHARS = 2000
    /** How long after a voice message its file may turn up (WhatsApp
     *  downloads it when the phone is online), and before: clocks differ. */
    private const val VOICE_WAIT_MS = 6 * 3600_000L
    private const val VOICE_EARLY_MS = 2 * 60_000L
    /** How long an automatic summary waits for a voice message's file. */
    private const val VOICE_GRACE_MS = 15 * 60_000L

    /** Where WhatsApp (and WhatsApp Business) save voice messages, in
     *  weekly subfolders (read through WhatsAppFolder). */
    private val VOICE_DIRS = listOf(
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Voice Notes",
        "WhatsApp/Media/WhatsApp Voice Notes",  // Android 10
    )

    private const val MARKS = "\\s\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069"
    /** "📷 Photo", "📷 <caption>"; "📄 name.pdf (3 pages)". */
    private val PHOTO_TEXT = Regex("""^[$MARKS]*📷\uFE0F?(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val DOCUMENT_TEXT = Regex("""^[$MARKS]*📄\uFE0F?(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val PAGES = Regex("""\s*[(•·]\s*\d+\s*(?:pages?|עמודים|עמוד)\s*\)?\s*$""", RegexOption.IGNORE_CASE)
    private val PHOTO_WORDS = setOf("photo", "תמונה", "image", "picture")
    /** "🎥 Video", "🎥 <caption>". */
    private val VIDEO_TEXT = Regex("""^[$MARKS]*🎥\uFE0F?(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val VIDEO_WORDS = setOf("video", "סרטון", "וידאו", "סרטון וידאו")

    /** "🎤 Voice message (0:12)" / "🎤 הודעה קולית (0:12)". */
    private val VOICE_TEXT = Regex("""^[\s\u200E\u200F\u202A-\u202E\u2066-\u2069]*🎤""")
    private val DURATION = Regex("""\((\d+):(\d{2})\)""")

    private fun dir(context: Context) = File(context.filesDir, "chats").apply { mkdirs() }
    fun voiceDir(context: Context) = File(dir(context), "voice").apply { mkdirs() }
    fun mediaDir(context: Context) = File(dir(context), "media").apply { mkdirs() }
    private fun file(context: Context, name: String) = File(dir(context), fileName(name))

    /** Room left for ".tmp" (write) in a file name's 255 bytes. */
    private const val MAX_FILE_NAME = 200

    /**
     * A chat's file name: its name, URL-encoded; when that's too long for a
     * file name (a Hebrew letter takes 6 bytes), shortened, with a hash of the
     * name to tell it apart. A group named "הורים | קבוצת מתחילות - יום א |
     * אוניברסיטת תל אביב | קווין בי" couldn't be saved, and each of its
     * messages crashed the app (14.10.2026). Chats are read by what's in
     * them (all), so the name in the file is the chat's.
     */
    internal fun fileName(name: String): String {
        val encoded = URLEncoder.encode(name, "UTF-8")
        if (encoded.length + 5 <= MAX_FILE_NAME) return "$encoded.json"
        val hash = java.security.MessageDigest.getInstance("SHA-1").digest(name.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        var head = encoded.take(MAX_FILE_NAME - hash.length - 6)
        // Not cut in the middle of a "%D7".
        head.lastIndexOf('%').takeIf { it > head.length - 3 }?.let { head = head.substring(0, it) }
        return "$head~$hash.json"
    }

    @Synchronized
    fun load(context: Context, name: String): Chat? = read(file(context, name))

    @Synchronized
    fun all(context: Context): List<Chat> =
        dir(context).listFiles { f -> f.name.endsWith(".json") }?.mapNotNull(::read) ?: emptyList()

    private fun read(f: File): Chat? = parsed.get(f)

    /** Parsed once while unchanged (ParsedFiles): every tab reads them all. */
    private val parsed = ParsedFiles { f ->
        if (!f.exists()) null
        else try {
            Chat.fromJson(JSONObject(f.readText()))
        } catch (e: Exception) {
            Log.w(TAG, "unreadable chat ${runCatching { URLDecoder.decode(f.name, "UTF-8") }.getOrDefault(f.name)}", e)
            null
        }
    }

    /** Written like Store.save: via a synced temp file, never half-written. */
    private fun write(context: Context, chat: Chat) {
        val f = file(context, chat.name)
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(chat.toJson().toString().toByteArray())
            out.fd.sync()
        }
        tmp.renameTo(f)
        parsed.forget(f)
    }

    @Synchronized
    fun update(context: Context, name: String, change: (Chat) -> Chat): Chat =
        change(load(context, name) ?: Chat(name)).also { write(context, it) }

    /** The user took `name`'s messages up to `upTo` off the queue: they
     *  aren't summarized by themselves ("לסכם" still does). */
    fun skip(context: Context, name: String, upTo: Long) {
        if (load(context, name) == null) return
        update(context, name) { it.copy(skippedTo = maxOf(it.skippedTo, upTo)) }
    }

    @Synchronized
    fun delete(context: Context, name: String) {
        load(context, name)?.let { Reminders.sync(context, name, it.tasks, emptyList()) }
        load(context, name)?.messages?.forEach { m ->
            m.voice?.file?.let { File(voiceDir(context), it).delete() }
            m.media?.file?.let { File(mediaDir(context), it).delete() }
        }
        file(context, name).delete()
        redoBackup(context, name).delete()
    }

    /**
     * `chat` with its messages from `from` to `to` to be summarized again
     * ("לסכם מחדש"): the summaries of that time go (written again after), with
     * their open reminders and events and their details ("לזכור"), and with
     * `fresh` (asked of WhatsApp again) those messages are replaced, keeping
     * what was already heard or read in each one still there — all of them,
     * and what WhatsApp didn't send again stays as it was: it doesn't send
     * all (a week asked for on 14.10.2026 came without its last nine
     * messages, a video among them, and they were lost). From notifications,
     * a message with nothing noted gets its voice message, picture or video
     * noted from its text, as this version reads them.
     */
    fun redone(chat: Chat, from: Long, to: Long, fresh: List<ChatMessage>?): Chat {
        fun key(m: ChatMessage) = Triple(m.time, m.sender, m.text)
        val old = chat.messages.filter { it.time in from..to }
        // A linked document is opened again: it may have changed (a sheet of turns filled in).
        val now = if (fresh.isNullOrEmpty()) {
            old.map { m ->
                if (m.media?.isLink == true) m.copy(media = null)
                else if (m.linked || m.voice != null || m.media != null) m
                else message(m.time, m.sender, m.text).let { p -> m.copy(voice = p.voice, media = p.media) }
            }
        } else {
            val incoming = fresh.distinctBy(::key)
            // The same message as saved (from a notification, maybe): what was
            // heard or read in it stays; an empty note gets WhatsApp's file.
            val again = incoming.map { m ->
                (old.firstOrNull { same(it, m) } ?: old.firstOrNull { reworded(it, m) })?.let { o ->
                    m.copy(
                        voice = o.voice?.takeIf { it.file != null || it.transcript != null } ?: m.voice,
                        media = o.media?.takeIf { !it.isLink && (it.file != null || it.text != null || it.speech != null) } ?: m.media,
                    )
                } ?: m
            }
            again + old.filter { o -> incoming.none { same(o, it) || reworded(o, it) } }.map { if (it.media?.isLink == true) it.copy(media = null) else it }
        }
        val stale = chat.summaries.filter { it.to >= from && it.from <= to }
        fun within(a: Long, b: Long) = (a >= from && b <= to) || stale.any { a >= it.from && b <= it.to }
        return chat.copy(
            messages = (chat.messages.filter { it.time !in from..to } + now).sortedBy { it.time },
            summaries = chat.summaries - stale.toSet(),
            // Asked for again: not left out because a job of theirs was once
            // taken off the queue (skip). Left marked, a week asked for again
            // came to its last 5 messages, or to none (30.10.2026).
            skippedTo = minOf(chat.skippedTo, from - 1),
            // Written again from the messages: left, the summary copied them as
            // they were (in English, from before the summaries were all Hebrew).
            tasks = chat.tasks.filterNot { !it.done && it.source.isEmpty() && within(it.from, it.to) },
            notes = chat.notes.filterNot { it.source.isEmpty() && within(it.time, it.time) },
        )
    }

    /** `o` as WhatsApp sends it again in other words: from the same side,
     *  and — read from WhatsApp, in an earlier version's words ("🎥 סרטון:
     *  מהטיול") — at WhatsApp's own time; saved from a notification ("🎥
     *  Video"), the same kind about then. */
    private fun reworded(o: ChatMessage, m: ChatMessage): Boolean {
        if ((o.sender == null) != (m.sender == null)) return false
        if (o.linked) return o.time == m.time && (o.media == null || m.media == null || o.media.kind == m.media.kind)
        return abs(o.time - m.time) <= 2 * 60_000L && o.media?.kind == m.media?.kind && (o.voice == null) == (m.voice == null)
    }

    /** The same message: the same text, from the same side, within [SAME_MESSAGE_MS] (fresh). */
    private fun same(a: ChatMessage, b: ChatMessage): Boolean {
        fun norm(s: String) = s.filter { it.isLetterOrDigit() }
        return norm(a.text) == norm(b.text) && (a.sender == null) == (b.sender == null) && abs(a.time - b.time) <= SAME_MESSAGE_MS
    }

    /** `name`'s messages from `from` to `to` to be summarized again (redone),
     *  with the files of those replaced. */
    @Synchronized
    fun redo(context: Context, name: String, from: Long, to: Long, fresh: List<ChatMessage>?) {
        val chat = load(context, name) ?: return
        val again = redone(chat, from, to, fresh)
        // What it takes away, until written again (undoRedo); with what one
        // asked for again meanwhile took away already.
        val earlier = redoBackup(context, name).takeIf { it.exists() }?.let { runCatching { Chat.fromJson(JSONObject(it.readText())) }.getOrNull() }
        val removed = Chat(
            name,
            summaries = earlier?.summaries.orEmpty() + (chat.summaries - again.summaries.toSet()),
            tasks = earlier?.tasks.orEmpty() + chat.tasks.filter { t -> again.tasks.none { it.id == t.id } },
            notes = earlier?.notes.orEmpty() + (chat.notes - again.notes.toSet()),
            skippedTo = maxOf(earlier?.skippedTo ?: 0L, chat.skippedTo),
        )
        redoBackup(context, name).writeText(removed.toJson().toString())
        val kept = again.messages.mapNotNull { it.voice?.file ?: it.media?.file }.toSet()
        chat.messages.forEach { m ->
            m.voice?.file?.takeIf { it !in kept }?.let { File(voiceDir(context), it).delete() }
            m.media?.file?.takeIf { it !in kept }?.let { File(mediaDir(context), it).delete() }
        }
        write(context, again)
        Reminders.sync(context, name, chat.tasks, again.tasks)
    }

    /** What "לסכם מחדש" took away (redo), kept until it's written again. */
    private fun redoBackup(context: Context, name: String) = File(file(context, name).path + ".before-redo")

    /**
     * "לסכם מחדש" stopped or taken off the queue before it was written again
     * (TranscribeService.stop): the summaries, open reminders and details it
     * took away are back, rather than lost; false if there was none. Stopping
     * one had left the chat without its summary, its reminders gone, and its
     * messages marked as not to be summarized (17.10.2026, on the emulator).
     */
    @Synchronized
    fun undoRedo(context: Context, name: String): Boolean {
        val f = redoBackup(context, name)
        if (!f.exists()) return false
        val removed = runCatching { Chat.fromJson(JSONObject(f.readText())) }.getOrNull()
        f.delete()
        removed ?: return false
        var before = emptyList<ChatTask>()
        val after = update(context, name) { c ->
            before = c.tasks
            c.copy(
                summaries = (c.summaries + removed.summaries.filter { s -> c.summaries.none { it.from == s.from && it.to == s.to } }).sortedBy { it.to },
                tasks = c.tasks + removed.tasks.filter { t -> c.tasks.none { it.id == t.id } },
                notes = c.notes + removed.notes.filter { n -> c.notes.none { it.id == n.id && it.text == n.text } },
                skippedTo = maxOf(c.skippedTo, removed.skippedTo),
            )
        }.tasks
        Reminders.sync(context, name, before, after)
        return true
    }

    /** Messages not summarized yet are kept this much longer than a week,
     *  waiting for their summary; then they go too. */
    private const val UNSUMMARIZED_GRACE_MS = 7 * 24 * 3600_000L

    /**
     * `chat` kept from `cutoff` (epoch ms) on (People.pruneHistory): older
     * messages that a summary covers (or long left without one), older
     * summaries, and reminders done that were said before it, go. Open
     * reminders, events and details stay. Null if nothing goes.
     */
    fun pruned(chat: Chat, cutoff: Long): Chat? {
        fun covered(m: ChatMessage) = chat.summaries.any { m.time in it.from..it.to }
        val gone = chat.messages.filter { it.time < cutoff && (covered(it) || it.time < cutoff - UNSUMMARIZED_GRACE_MS) }.toSet()
        val summaries = chat.summaries.filter { it.to >= cutoff }
        val tasks = chat.tasks.filter { !it.done || it.to >= cutoff }
        if (gone.isEmpty() && summaries.size == chat.summaries.size && tasks.size == chat.tasks.size) return null
        return chat.copy(messages = chat.messages.filter { it !in gone }, summaries = summaries, tasks = tasks)
    }

    /** Keeps `name`'s chat from `cutoff` on (pruned), with the voice
     *  messages', pictures' and videos' files of what goes. */
    @Synchronized
    fun pruneBefore(context: Context, name: String, cutoff: Long) {
        val chat = load(context, name) ?: return
        val kept = pruned(chat, cutoff) ?: return
        val keptTimes = kept.messages.map { Triple(it.time, it.sender, it.text) }.toHashSet()
        chat.messages.filter { Triple(it.time, it.sender, it.text) !in keptTimes }.forEach { m ->
            m.voice?.file?.let { File(voiceDir(context), it).delete() }
            m.media?.file?.let { File(mediaDir(context), it).delete() }
        }
        write(context, kept)
    }

    /** Adds the messages not saved yet (a notification repeats the earlier
     *  unread ones each time); returns those. A list in them, from someone
     *  the user marked, goes on the shopping list (Shopping.messagesArrived):
     *  new messages only, not what's brought in from before (addHistory). */
    fun add(context: Context, name: String, group: Boolean, messages: List<ChatMessage>, service: Boolean = false): List<ChatMessage> {
        var added = emptyList<ChatMessage>()
        update(context, name) { chat ->
            val have = chat.messages.map { Triple(it.time, it.sender, it.text) }.toHashSet()
            added = messages.filter { Triple(it.time, it.sender, it.text) !in have }.distinctBy { Triple(it.time, it.sender, it.text) }
            if (added.isEmpty()) chat
            else chat.copy(group = group, service = service || chat.service, messages = (chat.messages + added).sortedBy { it.time })
        }
        if (!group && !service) Shopping.messagesArrived(context, name, added)
        return added
    }

    /** Messages from before (CatchUp) not saved yet. They may have been
     *  seen differently already: an SMS from its notification has the
     *  notification's time, a little off the SMS's own. Returns those added. */
    fun addHistory(context: Context, name: String, group: Boolean, messages: List<ChatMessage>, service: Boolean = false): List<ChatMessage> {
        var added = emptyList<ChatMessage>()
        val forwarded = messages.filter { it.forwarded }
        update(context, name) { chat ->
            added = fresh(chat.messages, messages)
            // Saved from its notification already, and forwarded (WhatsApp says so to the link only): marked.
            val have = if (forwarded.isEmpty()) chat.messages
            else chat.messages.map { o -> if (!o.forwarded && forwarded.any { same(o, it) }) o.copy(forwarded = true) else o }
            if (added.isEmpty() && have == chat.messages) chat
            else chat.copy(group = group || chat.group, service = service || chat.service, messages = (have + added).sortedBy { it.time })
        }
        return added
    }

    /** Of `incoming`, the ones not in `have`: the same text, from the same
     *  side (theirs or the user's), within [SAME_MESSAGE_MS]. */
    fun fresh(have: List<ChatMessage>, incoming: List<ChatMessage>): List<ChatMessage> {
        fun norm(s: String) = s.filter { it.isLetterOrDigit() }
        val byText = have.groupBy { norm(it.text) }
        val out = mutableListOf<ChatMessage>()
        for (m in incoming.sortedBy { it.time }) {
            val same = (byText[norm(m.text)].orEmpty() + out.filter { norm(it.text) == norm(m.text) })
                .any { (it.sender == null) == (m.sender == null) && abs(it.time - m.time) <= SAME_MESSAGE_MS }
            if (!same) out += m
        }
        return out
    }

    /** Where a reminder came from, in words: "בשיחה", "ב-SMS", "בוואטסאפ"
     *  ("" for one the user added). */
    fun via(chat: Chat?, t: ChatTask): String {
        if (t.source.startsWith("call:")) return "בשיחה"
        if (t.source == Reminders.MANUAL) return ""
        if (t.source == Reminders.VOICE) return "בקול"
        if (chat == null) return "בהודעות"
        val those = chat.messages.filter { it.time in t.from..t.to }
        if (those.isNotEmpty() && those.all { it.email }) return "במייל"
        val sms = chat.service && those.none { it.email } || those.isNotEmpty() && those.all { it.sms }
        val mixed = !sms && those.any { it.sms || it.email }
        return when {
            sms -> "ב-SMS"
            mixed -> "בהודעות"
            else -> "בוואטסאפ"
        }
    }

    /** A message from a notification's text: notes voice messages. */
    fun message(time: Long, sender: String?, text: String): ChatMessage {
        val voice = if (VOICE_TEXT.containsMatchIn(text)) {
            VoiceNote(DURATION.find(text)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() })
        } else {
            null
        }
        val media = PHOTO_TEXT.find(text)?.let { m ->
            // "📷 Photo" / "📷 תמונה", or "📷 <caption>".
            MediaNote("image", m.groupValues[1].trim().takeUnless { it.isEmpty() || it.lowercase() in PHOTO_WORDS })
        } ?: DOCUMENT_TEXT.find(text)?.let { m ->
            MediaNote("document", m.groupValues[1].replace(PAGES, "").trim().takeIf { it.isNotEmpty() })
        } ?: VIDEO_TEXT.find(text)?.let { m ->
            MediaNote("video", m.groupValues[1].replace(DURATION, "").trim().takeUnless { it.isEmpty() || it.lowercase() in VIDEO_WORDS })
        }
        return ChatMessage(time, sender, text, voice, media)
    }

    /** Shared into the app for `name`'s chat (SharedFiles): read and
     *  summarized with their messages, as theirs, not as something the user
     *  sent (which is only background: Summarizer.MINE_SENT_HE). */
    fun addShared(context: Context, name: String, messages: List<ChatMessage>) {
        update(context, name) { chat -> chat.copy(messages = (chat.messages + messages).sortedBy { it.time }) }
    }

    // Chats seen in notifications but not followed: names only, to offer them.

    fun seen(context: Context): List<String> =
        prefs(context).all.entries.sortedByDescending { it.value as? Long ?: 0 }.map { it.key }

    /** `time`: when its last message was (WhatsApp's history comes all at once). */
    fun saw(context: Context, name: String, group: Boolean = false, time: Long = System.currentTimeMillis()) {
        if (group) groups(context).edit().putBoolean(name, true).apply()
        val p = prefs(context)
        if (p.getLong(name, 0) >= time) return
        val e = p.edit().putLong(name, time)
        seen(context).drop(MAX_SEEN).forEach { e.remove(it) }
        e.apply()
    }

    /** Who sent an SMS lately, not followed (names only, newest first):
     *  offered in "להוסיף", as WhatsApp chats are. A positive time: it looked
     *  like a service; negative: like a contact (Sms.isService). */
    fun smsSeen(context: Context): List<Pair<String, Boolean>> =
        smsPrefs(context).all.entries.sortedByDescending { kotlin.math.abs(it.value as? Long ?: 0) }
            .map { it.key to ((it.value as? Long ?: 0) > 0) }

    fun smsSaw(context: Context, name: String, service: Boolean) {
        val p = smsPrefs(context)
        val now = System.currentTimeMillis()
        val e = p.edit().putLong(name, if (service) now else -now)
        smsSeen(context).drop(MAX_SEEN).forEach { e.remove(it.first) }
        e.apply()
    }

    private fun smsPrefs(context: Context) = context.getSharedPreferences("sms_seen", Context.MODE_PRIVATE)

    /** Who emailed lately, by the name Gmail shows (no address in its
     *  notifications), the latest first: to follow from "להוסיף". Names only. */
    fun emailSeen(context: Context): List<String> =
        emailPrefs(context).all.entries.sortedByDescending { it.value as? Long ?: 0 }.map { it.key }

    fun emailSaw(context: Context, name: String) {
        val e = emailPrefs(context).edit().putLong(name, System.currentTimeMillis())
        emailSeen(context).drop(MAX_SEEN).forEach { e.remove(it) }
        e.apply()
    }

    private fun emailPrefs(context: Context) = context.getSharedPreferences("email_seen", Context.MODE_PRIVATE)

    /** Whether `name` is a WhatsApp group (from its notifications). */
    fun isGroup(context: Context, name: String): Boolean =
        groups(context).getBoolean(name, false) || load(context, name)?.group == true

    private fun groups(context: Context) = context.getSharedPreferences("whatsapp_groups", Context.MODE_PRIVATE)

    private fun prefs(context: Context) = context.getSharedPreferences(SEEN, Context.MODE_PRIVATE)


    /**
     * Finds the file of each voice message that doesn't have one yet: a
     * voice-message file WhatsApp saved around the message's time (from a
     * little before, to [VOICE_WAIT_MS] after), as long as the notification
     * said (±1s), and not already some other message's. Files of chats that
     * aren't followed are there too; the length tells them apart. Matched
     * files are copied into app storage, so they can be played even after
     * WhatsApp's copy is gone. Returns how many were matched.
     */
    @Synchronized
    fun matchVoiceFiles(context: Context): Int {
        if (!WhatsAppFolder.canRead(context)) return 0
        val chats = all(context)
        val pending = chats.flatMap { c ->
            c.messages.filter { it.voice != null && it.voice.source == null && it.voice.error == null }.map { c.name to it }
        }.sortedBy { it.second.time }
        if (pending.isEmpty()) return 0
        val used = chats.flatMap { c -> c.messages.mapNotNull { it.voice?.source } }.toHashSet()
        val files = VOICE_DIRS.flatMap { d -> WhatsAppFolder.list(context, d, depth = 2).filter { it.name.endsWith(".opus") } }
        val lengths = HashMap<String, Int?>()
        fun length(f: WhatsAppFolder.Saved) = lengths.getOrPut(f.id) { f.seconds(context) }
        val now = System.currentTimeMillis()
        var matched = 0
        for ((name, m) in pending) {
            val want = m.voice!!.seconds
            val f = files
                .filter { it.id !in used && it.modified in (m.time - VOICE_EARLY_MS)..(m.time + VOICE_WAIT_MS) }
                .filter { f -> want == null || length(f)?.let { abs(it - want) <= 1 } != false }
                .minByOrNull { abs(it.modified - m.time) }
            val voice = when {
                f != null -> try {
                    val copy = "${m.time}-${f.name}"
                    f.copyTo(context, File(voiceDir(context), copy))
                    used += f.id
                    matched++
                    m.voice.copy(source = f.id, file = copy)
                } catch (e: Exception) {
                    Log.w(TAG, "couldn't copy ${f.name}", e)
                    continue
                }
                now - m.time > VOICE_WAIT_MS -> m.voice.copy(error = "ההודעה הקולית לא נמצאה בטלפון")
                else -> continue  // not downloaded yet
            }
            updateMessage(context, name, m) { it.copy(voice = voice) }
        }
        return matched
    }

    /** Whether a voice message, picture or document from `since` on may
     *  still get its file (WhatsApp is usually quick; this waits a little):
     *  WhatsApp's, or fetched by WhatsAppLink. */
    fun waitingForVoice(chat: Chat, since: Long): Boolean = chat.messages.any { m ->
        m.time >= since && System.currentTimeMillis() - m.time < VOICE_GRACE_MS &&
            ((m.voice != null && m.voice.file == null && m.voice.error == null) ||
                (m.media != null && !m.media.isLink && m.media.file == null && m.media.error == null))
    }

    /** Where WhatsApp saves pictures and documents it receives: Private/
     *  for chats whose media is hidden from the gallery ("Media visibility"
     *  off — often the groups one doesn't read); sent ones go in Sent/,
     *  skipped. */
    private val IMAGE_DIRS = listOf(
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Private",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Images",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Images/Private",
        "WhatsApp/Media/WhatsApp Images",
    )
    private val DOCUMENT_DIRS = listOf(
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/Private",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Documents",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Documents/Private",
        "WhatsApp/Media/WhatsApp Documents",
    )
    private val VIDEO_DIRS = listOf(
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Private",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Video",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Video/Private",
        "WhatsApp/Media/WhatsApp Video",
    )
    private val VIDEO_EXTENSIONS = setOf("mp4", "3gp", "mov", "mkv", "webm")
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")
    /** Documents the app can read: PDFs (page by page) and pictures, by the
     *  vision part; Word, Excel and PowerPoint files, and text (Documents). */
    private val READABLE_DOCUMENTS = IMAGE_EXTENSIONS + "pdf" + Documents.EXTENSIONS

    fun canRead(fileName: String): Boolean = fileName.substringAfterLast('.', "").lowercase() in READABLE_DOCUMENTS

    /** Read with the vision part (ImageReader), not as text. */
    fun isPicture(fileName: String): Boolean = fileName.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS

    const val UNSUPPORTED = "אפשר לקרוא רק תמונות, PDF וקובצי Word, Excel ו-PowerPoint"

    /** A picture or document the vision part couldn't read. */
    const val UNREADABLE = "לא הצלחנו לקרוא את הקובץ הזה"

    /**
     * Pictures and documents that couldn't be read, still on the phone, to be
     * read again: their error goes, and so do the summaries they're in, which
     * are returned (chat, from, to) to be written again with what's in them.
     * Every one failed before the engine passed the prompt whole (llama_jni,
     * 13.10.2026), so an invitation's date never became an event.
     */
    @Synchronized
    fun retryUnreadable(context: Context): List<Triple<String, Long, Long>> {
        fun failed(m: ChatMessage) = m.media?.error == UNREADABLE && m.media.file != null
        val redo = mutableListOf<Triple<String, Long, Long>>()
        for (c in all(context)) {
            val times = c.messages.filter(::failed).map { it.time }
            if (times.isEmpty()) continue
            val stale = c.summaries.filter { s -> times.any { it in s.from..s.to } }.toSet()
            update(context, c.name) { chat ->
                chat.copy(
                    messages = chat.messages.map { m -> if (failed(m)) m.copy(media = m.media!!.copy(error = null)) else m },
                    summaries = chat.summaries - stale,
                )
            }
            stale.forEach { redo += Triple(c.name, it.from, it.to) }
        }
        return redo
    }

    /**
     * Like [matchVoiceFiles], for pictures and documents: a document by its
     * name (from the notification), a picture by time — the received picture
     * WhatsApp saved closest to the message's time and not some other
     * message's. Pictures from chats that aren't followed land in the same
     * folder, so two arriving together could be swapped; the chat page shows
     * each picture, to see. Documents the app can't read (not a PDF or a
     * picture) are skipped. Ones from WhatsAppLink (a source already) are
     * fetched instead. Returns how many were matched.
     */
    @Synchronized
    fun matchMediaFiles(context: Context): Int {
        if (!WhatsAppFolder.canRead(context)) return 0
        val chats = all(context)
        val pending = chats.flatMap { c ->
            c.messages.filter { it.media != null && it.media.source == null && it.media.file == null && it.media.error == null }.map { c.name to it }
        }.sortedBy { it.second.time }
        if (pending.isEmpty()) return 0
        val used = chats.flatMap { c -> c.messages.mapNotNull { it.media?.source } }.toHashSet()
        fun list(dirs: List<String>) = dirs.flatMap { d -> WhatsAppFolder.list(context, d) }
        val images = list(IMAGE_DIRS).filter { it.extension.lowercase() in IMAGE_EXTENSIONS }
        val videos = list(VIDEO_DIRS).filter { it.extension.lowercase() in VIDEO_EXTENSIONS }
        val documents = list(DOCUMENT_DIRS)
        val now = System.currentTimeMillis()
        var matched = 0
        for ((name, m) in pending) {
            val media = m.media!!
            if (media.kind == "document" && media.name != null && !canRead(media.name)) {
                updateMessage(context, name, m) { it.copy(media = media.copy(error = UNSUPPORTED)) }
                continue
            }
            val window = (m.time - VOICE_EARLY_MS)..(m.time + VOICE_WAIT_MS)
            val f = (if (media.isImage) images else if (media.isVideo) videos else documents)
                .filter { it.id !in used && it.modified in window }
                .filter { f ->
                    media.kind != "document" || media.name == null ||
                        f.name == media.name || (f.nameWithoutExtension.startsWith(media.name.substringBeforeLast('.')) && f.extension == media.name.substringAfterLast('.'))
                }
                .minByOrNull { abs(it.modified - m.time) }
            val note = when {
                // Only short videos are watched: a longer one isn't copied.
                f != null && media.isVideo && (f.seconds(context) ?: 0) > MAX_VIDEO_SECONDS -> {
                    used += f.id
                    media.copy(source = f.id, error = VIDEO_TOO_LONG)
                }
                f != null -> try {
                    val copy = "${m.time}-${f.name}"
                    f.copyTo(context, File(mediaDir(context), copy))
                    used += f.id
                    matched++
                    media.copy(source = f.id, file = copy)
                } catch (e: Exception) {
                    Log.w(TAG, "couldn't copy ${f.name}", e)
                    continue
                }
                now - m.time > VOICE_WAIT_MS -> media.copy(
                    error = when {
                        media.isImage -> "התמונה לא נמצאה בטלפון"
                        media.isVideo -> "הסרטון לא נמצא בטלפון"
                        else -> "הקובץ לא נמצא בטלפון (אפשר להוריד אותו בוואטסאפ)"
                    },
                )
                else -> continue
            }
            updateMessage(context, name, m) { it.copy(media = note) }
        }
        return matched
    }

    /** Videos the app watches: up to this long (its sound transcribed, its
     *  middle frame read — about a minute and a half on an S25). */
    const val MAX_VIDEO_SECONDS = 10
    const val VIDEO_TOO_LONG = "סרטון ארוך מ-10 שניות — לא נצפה"

    /** A video's middle frame, as a picture to read (ImageReader), in the cache; null if there's none. */
    fun videoFrame(context: Context, video: File): File? = runCatching {
        MediaMetadataRetriever().use { r ->
            r.setDataSource(video.path)
            val middleUs = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) * 500
            val frame = r.getFrameAtTime(middleUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return@use null
            File(context.cacheDir, "frame-${video.nameWithoutExtension}.jpg").also { out ->
                out.outputStream().use { frame.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                frame.recycle()
            }
        }
    }.getOrNull()

    fun durationSeconds(f: File): Int? = try {
        MediaMetadataRetriever().use { r ->
            r.setDataSource(f.path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { ((it + 500) / 1000).toInt() }
        }
    } catch (e: Exception) {
        null
    }

    /** Changes one message, found by time, sender and text. */
    fun updateMessage(context: Context, name: String, m: ChatMessage, change: (ChatMessage) -> ChatMessage) {
        update(context, name) { chat ->
            chat.copy(messages = chat.messages.map {
                if (it.time == m.time && it.sender == m.sender && it.text == m.text) change(it) else it
            })
        }
    }

    fun isHebrew(messages: List<ChatMessage>): Boolean {
        val text = messages.joinToString(" ") { it.voice?.transcript ?: it.text }
        return text.count { it in '֐'..'׿' } > text.count { it in 'A'..'z' }
    }

    /** The summary's header (what these messages are) and one line per
     *  message, with a line for each new day. */
    /** `about`: who the contact is, in the user's words (ContactProfile). */
    /** `open`: the reminders and events already saved (openItems), numbered,
     *  so the summary can say which the messages cancel or move. */
    /** `shopping`: the user marked them (ContactProfile.shopping): a list
     *  they sent is on the shopping list already, and only said here. */
    /** `family`: a group's, who of the user's family it's about (Family.describe). */
    /** `names`: the user's and their family's, whose lines of a long document come first (Documents.condense). */
    /** `earlier`: messages before these, already summarized (earlierThan, or the conversation's
     *  start when it rolls: rolling), above a line "=== הודעות חדשות ===" (Summarizer.Earlier). */
    fun summaryInput(
        chat: Chat, messages: List<ChatMessage>, hebrew: Boolean, about: String = "", open: List<ChatTask> = emptyList(), owner: String = "",
        shopping: Boolean = false, family: String = "", names: List<String> = emptyList(), earlier: List<ChatMessage> = emptyList(),
        breaks: Boolean = false,
    ): Pair<String, List<String>> {
        val zone = ZoneId.systemDefault()
        fun day(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
        val locale = if (hebrew) Locale.forLanguageTag("he") else Locale.ENGLISH
        // Days with their weekday and as YYYY-MM-DD, the form reminders' times
        // are asked in, so "on Thursday" or "tomorrow" can be worked out.
        val dateFormat = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd", locale)
        val longDate = DateTimeFormatter.ofPattern("d MMMM yyyy", locale)
        val from = day(messages.first().time).format(longDate)
        val to = day(messages.last().time).format(longDate)
        val today = day(System.currentTimeMillis()).format(dateFormat)
        val who = about.trim().replace('\n', ' ')
        // What they are: WhatsApp, SMS, or both; from a service (a clinic, a
        // bank) rather than a person.
        val sms = messages.all { it.sms }
        val emails = messages.all { it.email }
        // Both sides: brought in (the phone's SMS, a WhatsApp export), or from
        // WhatsApp as a linked device. An email is whole too: it's a message of its own.
        val whole = messages.all { it.history || it.linked || it.email }
        val kind = when {
            hebrew && emails -> "מיילים"
            hebrew && sms -> "הודעות SMS"
            hebrew && messages.any { it.email } -> "הודעות ומיילים"
            hebrew && messages.any { it.sms } -> "הודעות WhatsApp ו-SMS"
            hebrew -> "הודעות WhatsApp"
            emails -> "emails"
            sms -> "SMS messages"
            messages.any { it.email } -> "messages and emails"
            messages.any { it.sms } -> "WhatsApp and SMS messages"
            else -> "WhatsApp messages"
        }
        val header = when {
            chat.service && hebrew -> "פרטי ההודעות: $kind מ-${chat.name} (גוף או שירות, לא אדם), מ-$from עד $to. היום $today."
            chat.service -> "Message details: $kind from ${chat.name} (an organisation or a service, not a person), from $from to $to. Today is $today."
            hebrew -> "פרטי ההודעות: $kind ${if (chat.group) "בקבוצה" else "עם"} ${chat.name}, מ-$from עד $to. היום $today. " +
                (if (owner.isBlank()) "" else "\"אני\" (בעל הטלפון) הוא ${owner.trim()}. ") +
                (if (whole) "" else "נשמרו רק הודעות שהגיעו כהתראה, ולכן רוב התשובות שלי חסרות.") +
                (if (who.isEmpty()) "" else "\nמי זה ${chat.name}: $who") +
                (if (family.isEmpty()) "" else "\nהקבוצה קשורה למשפחה שלי: $family.")
            else -> "Message details: $kind ${if (chat.group) "in the group" else "with"} ${chat.name}, from $from to $to. Today is $today. " +
                (if (owner.isBlank()) "" else "\"Me\" (the phone's owner) is ${owner.trim()}. ") +
                (if (whole) "" else "Only messages that arrived as notifications were saved, so most of my replies are missing.") +
                (if (who.isEmpty()) "" else "\nWho ${chat.name} is: $who") +
                (if (family.isEmpty()) "" else "\nThe group is about my family: $family.")
        } + saved(open, hebrew) + (
            // What a forwarded message is (its mark, forwardedMark): another's words, passed on.
            if ((messages + earlier).none { it.forwarded }) ""
            else if (hebrew) "\nהודעה במירכאות אחרי $FORWARDED_HE נכתבה על ידי מישהו אחר, ומי ששלח אותה רק העביר אותה. בתוכה, \"אני\" הוא מי שכתב אותה במקור, " +
                "ו\"אתה\" הוא מי שהיא נשלחה אליו במקור — לא בעל הטלפון. מה שמבקשים בה הוא משימה של בעל הטלפון רק אם היא פונה לכולם (כמו הודעה להורים) " +
                "או אם השולח מבקש ממנו לטפל בזה; אחרת זה מידע על מה שמבקשים מאחרים."
            else "\nA message in quotes after $FORWARDED_EN was written by someone else and only passed on by its sender. In it, \"I\" is its writer and \"you\" whoever " +
                "it was first sent to — not the phone's owner. What it asks is the owner's to do only if it's addressed to everyone (a notice to parents) or the " +
                "sender asks the owner to see to it; otherwise it's news of what others are asked."
            )
        val me = if (hebrew) "אני" else "Me"
        val lines = mutableListOf<String>()
        if (earlier.isNotEmpty()) {
            linesOf(earlier, lines, hebrew, me, shopping, names, dateFormat, zone, null, breaks)
            lines += if (hebrew) NEW_HE else NEW_EN
        }
        linesOf(messages, lines, hebrew, me, shopping, names, dateFormat, zone, null, breaks)
        return header to lines
    }

    /** A pause this long, at least, starts a new talk (summaryInput's `breaks`). */
    const val BREAK_MS = 60 * 60_000L
    private val BREAK_TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val DAY_LINE = Regex("""^--- .*\d{4}-\d{2}-\d{2} ---$""")
    private val BREAK_LINE = Regex("""^--- \d{2}:\d{2} ---$""")

    /** Of summaryInput's lines: 2 a new day's, 1 a break's (`breaks`), else 0 (Summarizer.splitAtBreaks). */
    fun breakRank(line: String) = when {
        DAY_LINE.matches(line) -> 2
        BREAK_LINE.matches(line) -> 1
        else -> 0
    }

    /** `messages` as summaryInput's lines, into `lines`, a line for each new day
     *  (and with `breaks`, for each pause of BREAK_MS or more: its time); returns the last day. */
    private fun linesOf(
        messages: List<ChatMessage>, lines: MutableList<String>, hebrew: Boolean, me: String, shopping: Boolean, names: List<String>,
        dateFormat: DateTimeFormatter, zone: ZoneId, startDay: java.time.LocalDate?, breaks: Boolean = false,
    ): java.time.LocalDate? {
        fun day(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
        var lastDay = startDay
        var last = 0L
        for (m in messages) {
            val d = day(m.time)
            if (d != lastDay) lines += "--- ${d.format(dateFormat)} ---"
            // A break: the time the talk went on, so what was said hours apart isn't read as one talk.
            else if (breaks && m.time - last >= BREAK_MS) lines += "--- ${Instant.ofEpochMilli(m.time).atZone(zone).toLocalTime().format(BREAK_TIME)} ---"
            lastDay = d
            last = m.time
            val who = m.sender ?: me
            val media = m.media
            // A document read as text (Word, Excel, a linked sheet): a line
            // each, quoted, so a sheet's rows stay rows; of a sheet, the rows
            // naming the user or their family (Documents.sheetPart).
            if (media?.text != null && isText(media)) {
                // The link itself is only long: what it is says more.
                val said = if (media.isLink) m.text.replace(media.source.orEmpty(), "").replace('\n', ' ').trim() + " " else ""
                val sheet = if (isSheet(media)) Documents.sheetPart(media.text, names) else null
                val part = when {
                    sheet == null || sheet.total == 0 -> ""
                    sheet.named -> if (hebrew) " — רק השורות שמופיעים בהן אני או המשפחה שלי, מתוך ${sheet.total}" else " — only the rows naming me or my family, of ${sheet.total}"
                    names.isEmpty() -> if (hebrew) ": ${sheet.total} שורות. הכותרות שלו" else ": ${sheet.total} rows. Its headings"
                    else -> if (hebrew) ": ${sheet.total} שורות, ואני והמשפחה שלי לא מופיעים באף אחת. הכותרות שלו" else ": ${sheet.total} rows, none naming me or my family. Its headings"
                }
                lines += "$who: " + forwarded(m, hebrew, annotateDates(said + "[" + documentName(media, hebrew) + part + "]", d))
                (sheet?.lines ?: Documents.condense(media.text, names, DOCUMENT_CHARS).lines()).filter { it.isNotBlank() }.forEach { l ->
                    pieces(annotateDates(l, d)).forEach { lines += "> $it" }
                }
                continue
            }
            val (label, text) = when {
                // Its subject, then its first lines.
                m.email -> who to (if (hebrew) "[מייל] " else "[email] ") + Mail.clean(m.text).lines().joinToString(" — ")
                media?.isLink == true && media.error != null ->
                    who to m.text.replace(media.source.orEmpty(), if (hebrew) "[קישור שלא נפתח]" else "[a link that couldn't be opened]")
                media?.isLink == true -> who to m.text
                media != null -> who to mediaLine(media, hebrew)
                m.voice == null && shopping && m.sender != null && m.media == null -> who to (
                    Shopping.readList(m.text)?.takeIf { it.sure }?.let { list ->
                        (list.rest.lines().filter { it.isNotBlank() } + "[רשימת קניות: ${list.items.size} פריטים — כבר ברשימת הקניות]").joinToString(" ")
                    } ?: m.text
                    )
                m.voice == null -> who to m.text
                // Marked in the text, not the label: as "<name> (voice message):"
                // the model skipped what was asked in it (a payment due on
                // the 15th, every time), tried on sample chats with llama.cpp.
                m.voice.transcript != null ->
                    who to (if (hebrew) "[הודעה קולית] " else "[voice message] ") + m.voice.transcript
                else -> who to (if (hebrew) "[הודעה קולית שלא תומללה]" else "[voice message, not transcribed]")
            }
            pieces(annotateDates(text.replace('\n', ' '), d)).forEach { lines += "$label: " + forwarded(m, hebrew, it) }
        }
        return lastDay
    }

    /** A source line as shown ("מה יצר"): a forwarded one as "הועברה על ידי מיכל: «…»", not the model's
     *  mark (UX capture of 0.9.59: I18 showed "[העביר/ה הודעה שמישהו אחר כתב:]" as it is). */
    fun shownSource(line: String): String {
        val mark = "$FORWARDED_HE "
        if (mark !in line) return line
        return "הועברה על ידי " + line.substringBefore(": ") + ": " + line.substringAfter(mark)
    }

    /** Whether a source line is a forwarded message's. */
    fun fromForwarded(line: String) = FORWARDED_HE in line

    /** A forwarded message's words, on each of its lines: quoted, after whose they aren't. As the sender's
     *  line with a mark before it, a forwarded "שתשלח לי את הדוח" from someone's manager still came out as
     *  the sender's request (Gemma on the Mac, 11.11.2026). */
    private fun forwarded(m: ChatMessage, hebrew: Boolean, words: String) =
        if (!m.forwarded) words else if (hebrew) "$FORWARDED_HE «$words»" else "$FORWARDED_EN «$words»"

    private const val FORWARDED_HE = "[העביר/ה הודעה שמישהו אחר כתב:]"
    private const val FORWARDED_EN = "[passed on a message someone else wrote:]"

    /** A conversation goes on if its last summary ended this long before its new messages, at most:
     *  then it's summarized again, whole (rolling). A minute's quiet is enough to summarize (ChatSummaryJob). */
    const val ROLL_MS = 30 * 60_000L
    /** Nor if that summary had more messages than this: its last ones are read for context instead. */
    const val ROLL_MAX = 40
    private const val CONTEXT_MESSAGES = 12
    private const val CONTEXT_MS = 3 * 3600_000L

    private const val NEW_HE = "=== הודעות חדשות ==="
    private const val NEW_EN = "=== New messages ==="

    /** Of summaryInput's lines, the new messages' (after the earlier ones, if there are). */
    fun newLines(lines: List<String>): List<String> {
        val i = lines.indexOfFirst { it == NEW_HE || it == NEW_EN }
        return if (i < 0) lines else lines.drop(i + 1)
    }

    /** The summary `messages` continue (its last ended less than ROLL_MS before them, of up to ROLL_MAX messages), if any. */
    fun rolling(chat: Chat, messages: List<ChatMessage>): ChatSummary? {
        val first = messages.firstOrNull()?.time ?: return null
        return chat.summary?.takeIf { it.to < first && first - it.to <= ROLL_MS && it.messages <= ROLL_MAX }
    }

    /** What's read before `messages` (summaryInput's `earlier`): the rolling summary's messages, or else the
     *  last CONTEXT_MESSAGES of the CONTEXT_MS before them. */
    fun earlier(chat: Chat, messages: List<ChatMessage>, rolling: ChatSummary?): List<ChatMessage> {
        val first = messages.firstOrNull()?.time ?: return emptyList()
        if (rolling != null) return chat.messages.filter { it.time in rolling.from..rolling.to }
        return chat.messages.filter { it.time < first && first - it.time <= CONTEXT_MS }.takeLast(CONTEXT_MESSAGES)
    }

    /** At most this many saved reminders and events are listed (soonest first). */
    private const val MAX_OPEN = 15

    /** `chat`'s open reminders and events, not long past: what new messages
     *  may cancel or move. Not the ones the summary of `source` (from `from`
     *  to `to`) replaces (merge): summarized again, they're written anew —
     *  listed, the model copied them word for word, English ones too. */
    fun openItems(chat: Chat, now: Long = System.currentTimeMillis(), source: String? = null, from: Long = 0, to: Long = 0): List<ChatTask> =
        chat.tasks.filter { t -> !t.done && (t.at ?: t.due)?.let { it >= now - 24 * 3600_000L } != false }
            .filterNot { t -> source != null && t.source == source && (source.isNotEmpty() || (t.from >= from && t.to <= to)) }
            .sortedBy { it.at ?: it.due ?: Long.MAX_VALUE }
            .take(MAX_OPEN)

    private fun saved(open: List<ChatTask>, hebrew: Boolean): String {
        if (open.isEmpty()) return ""
        val zone = ZoneId.systemDefault()
        fun time(t: ChatTask): String = (t.at ?: t.due)?.let {
            val withTime = if (t.at != null) t.timed else true
            Instant.ofEpochMilli(it).atZone(zone).format(DateTimeFormatter.ofPattern(if (withTime) "yyyy-MM-dd HH:mm" else "yyyy-MM-dd"))
        }?.let { " | $it" }.orEmpty()
        return "\n" + (if (hebrew) "אירועים ותזכורות שכבר נשמרו:" else "Events and reminders already saved:") + "\n" +
            open.mapIndexed { i, t -> "${i + 1}. ${t.what}${time(t)}" }.joinToString("\n")
    }

    // Words like "tomorrow" or "יום שלישי" get their date after them, worked
    // out from the message's day: the model copies dates well but can't
    // count days (asked to, it put "by Tuesday", said on a Thursday, on
    // Saturday).
    /** A weekday followed by its date ("ביום שני, 26 באוקטובר", "Monday 26.10")
     *  already says which: leave it be. */
    private const val NO_DATE_AFTER = "(?!\\s*,?\\s*(?:ה-?|ב-?|the\\s+)?\\d)"
    private val HE_WEEKDAYS = listOf("ראשון", "שני", "שלישי", "רביעי", "חמישי", "שישי")  // Sunday…Friday
    /** Dates written out: in numbers, or with the month's name. */
    private val EXPLICIT_DATES: List<Pair<Regex, (LocalDate, MatchResult) -> LocalDate?>> = listOf(
        // Dates in numbers, day first (Israel): "20/10", "20/10/2026", "20.10.26",
        // "20.10" — not "1.5" (more likely an amount), nor times ("10:30").
        Regex("""(?<![\d/.:,])(\d{1,2})/(\d{1,2})(?:/(\d{4}|\d{2}))?(?![\d/])""") to { d, m -> numericDate(d, m) },
        Regex("""(?<![\d/.:,])(?<!שעה\s{0,2})(\d{1,2})\.(\d{1,2})(?:\.(\d{4}|\d{2}))?(?![\d.]*\d)""") to { d, m ->
            numericDate(d, m)?.takeIf { m.groupValues[3].isNotEmpty() || m.groupValues[1].length == 2 || m.groupValues[2].length == 2 }
        },
        // Dates with the month's name: "24 באוקטובר", "ה-24 לאוקטובר 2026",
        // "31 בדצמ׳ 2026" (Airbnb's and Google's emails), "24 October", "October 24th, 2026".
        Regex("""(?<![\d/.:])(\d{1,2})\s+[בל]?($HE_MONTHS|(?:$HE_SHORT_MONTHS)['׳])(?:\s+(\d{4}))?(?!\p{L})""") to { d, m ->
            date(d, m.groupValues[1].toInt(), heMonth(m.groupValues[2]), m.groupValues[3])
        },
        Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?($EN_MONTHS)\b(?:,?\s+(\d{4}))?""") to { d, m ->
            date(d, m.groupValues[1].toInt(), enMonth(m.groupValues[2]), m.groupValues[3])
        },
        Regex("""(?i)\b($EN_MONTHS)\s+(\d{1,2})(?:st|nd|rd|th)?\b(?:,?\s+(\d{4}))?""") to { d, m ->
            date(d, m.groupValues[2].toInt(), enMonth(m.groupValues[1]), m.groupValues[3])
        },
    )
    private val DATE_WORDS: List<Pair<Regex, (LocalDate, MatchResult) -> LocalDate?>> = EXPLICIT_DATES + listOf(
        Regex("""(?<!\p{L})[ובל]?מחרתיים(?!\p{L})""") to { d, _ -> d.plusDays(2) },
        Regex("""(?<!\p{L})[ובל]?מחר(?!\p{L})""") to { d, _ -> d.plusDays(1) },
        Regex("""(?<!\p{L})ו?היום(?!\p{L})""") to { d, _ -> d },
        Regex("""(?<!\p{L})[ובלמה]?יום\s+(ראשון|שני|שלישי|רביעי|חמישי|שישי)(?!\p{L})$NO_DATE_AFTER""") to { d, m ->
            next(d, DayOfWeek.SUNDAY.plus(HE_WEEKDAYS.indexOf(m.groupValues[1]).toLong()))
        },
        Regex("""(?<!\p{L})[ובלמה]?יום\s+([אבגדהו])['׳]$NO_DATE_AFTER""") to { d, m -> next(d, DayOfWeek.SUNDAY.plus("אבגדהו".indexOf(m.groupValues[1]).toLong())) },
        // "שבת" as a day: "בשבת", "השבת", "ביום שבת", "עד שבת", "שבת בבוקר".
        // Not a word in a name: a flyer's "מסיבת סיום שבת" (the vision part's
        // misreading of "שכבת ו'") became an event that Saturday (24.10.2026);
        // nor "שבת שלום", or "לשבת" (to sit).
        Regex("""(?<!\p{L})(?:ו?[במה]|ו|(?:[ובלמה]?יום|עד|לפני|אחרי|[ובמ]?מוצאי)\s+)שבת(?!\p{L})$NO_DATE_AFTER""") to { d, _ -> next(d, DayOfWeek.SATURDAY) },
        Regex("""(?<!\p{L})שבת(?=\s+(?:הקרובה|הבאה|הזאת|הזו|בבוקר|בצהריים|בצהרים|אחה["״]צ|בערב)(?!\p{L}))""") to { d, _ -> next(d, DayOfWeek.SATURDAY) },
        // Weeks and months. Hebrew: weeks run Sunday to Thursday, so "end of
        // the week" is Thursday; English: Monday to Friday.
        Regex("""(?<!\p{L})[בלו]?סוף\s+ה?שבוע\s+ה?בא(?!\p{L})""") to { d, _ -> sunday(d).plusDays(11) },
        Regex("""(?<!\p{L})[בלו]?(?:תחילת\s+)?ה?שבוע\s+ה?בא(?!\p{L})""") to { d, _ -> sunday(d).plusDays(7) },
        Regex("""(?<!\p{L})[בלו]?סוף\s+ה?שבוע(?!\p{L})""") to { d, _ -> maxOf(sunday(d).plusDays(4), d) },
        Regex("""(?<!\p{L})(?:במהלך\s+)?השבוע(?!\p{L})""") to { d, _ -> maxOf(sunday(d).plusDays(4), d) },
        Regex("""(?<!\p{L})[בלו]?עוד\s+שבועיים(?!\p{L})""") to { d, _ -> d.plusDays(14) },
        Regex("""(?<!\p{L})[בלו]?עוד\s+שבוע(?!\p{L})""") to { d, _ -> d.plusDays(7) },
        Regex("""(?<!\p{L})[בלו]?עוד\s+יומיים(?!\p{L})""") to { d, _ -> d.plusDays(2) },
        Regex("""(?<!\p{L})[בלו]?עוד\s+(\d{1,2})\s+ימים(?!\p{L})""") to { d, m -> d.plusDays(m.groupValues[1].toLong()) },
        Regex("""(?<!\p{L})[בלו]?סוף\s+ה?חודש\s+ה?בא(?!\p{L})""") to { d, _ -> d.plusMonths(1).with(TemporalAdjusters.lastDayOfMonth()) },
        Regex("""(?<!\p{L})[בלו]?סוף\s+ה?חודש(?!\p{L})""") to { d, _ -> d.with(TemporalAdjusters.lastDayOfMonth()) },
        Regex("""(?<!\p{L})[בלו]?(?:תחילת\s+)?ה?חודש\s+ה?בא(?!\p{L})""") to { d, _ -> d.with(TemporalAdjusters.firstDayOfNextMonth()) },
        Regex("""(?i)\bend of (?:the )?next week\b""") to { d, _ -> monday(d).plusDays(11) },
        Regex("""(?i)\b(?:early |(?:the )?(?:beginning|start) of )?next week\b""") to { d, _ -> monday(d).plusDays(7) },
        Regex("""(?i)\bend of (?:the |this )?week\b""") to { d, _ -> maxOf(monday(d).plusDays(4), d) },
        Regex("""(?i)\bthis week\b""") to { d, _ -> maxOf(monday(d).plusDays(4), d) },
        Regex("""(?i)\bin (?:a|one) week\b""") to { d, _ -> d.plusDays(7) },
        Regex("""(?i)\bin two weeks\b""") to { d, _ -> d.plusDays(14) },
        Regex("""(?i)\bin two days\b""") to { d, _ -> d.plusDays(2) },
        Regex("""(?i)\bin (\d{1,2}) days\b""") to { d, m -> d.plusDays(m.groupValues[1].toLong()) },
        Regex("""(?i)\bend of next month\b""") to { d, _ -> d.plusMonths(1).with(TemporalAdjusters.lastDayOfMonth()) },
        Regex("""(?i)\bend of (?:the |this )?month\b""") to { d, _ -> d.with(TemporalAdjusters.lastDayOfMonth()) },
        Regex("""(?i)\bnext month\b""") to { d, _ -> d.with(TemporalAdjusters.firstDayOfNextMonth()) },
        Regex("""(?i)\bday after tomorrow\b""") to { d, _ -> d.plusDays(2) },
        Regex("""(?i)\btomorrow\b""") to { d, _ -> d.plusDays(1) },
        Regex("""(?i)\btoday\b""") to { d, _ -> d },
        Regex("""(?i)\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b$NO_DATE_AFTER""") to { d, m ->
            next(d, DayOfWeek.valueOf(m.groupValues[1].uppercase()))
        },
    )

    /** Day/month(/year) as a date: without a year, the next one from `d` (a
     *  date a couple of months back is next year's). */
    private fun numericDate(d: LocalDate, m: MatchResult): LocalDate? =
        date(d, m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3])

    private fun date(d: LocalDate, day: Int, month: Int, y: String): LocalDate? = runCatching {
        when {
            y.length == 4 -> LocalDate.of(y.toInt(), month, day)
            y.length == 2 -> LocalDate.of(2000 + y.toInt(), month, day)
            else -> LocalDate.of(d.year, month, day).let { if (it.isBefore(d.minusMonths(2))) it.plusYears(1) else it }
        }
    }.getOrNull()

    private const val HE_MONTHS = "ינואר|פברואר|מרץ|מרס|אפריל|מאי|יוני|יולי|אוגוסט|ספטמבר|אוקטובר|נובמבר|דצמבר"
    /** Shortened, with a geresh: "דצמ׳", "אוק'". */
    private const val HE_SHORT_MONTHS = "ינו|פבר|אפר|אוג|ספט|אוק|נוב|דצמ"
    private const val EN_MONTHS = "january|february|march|april|may|june|july|august|september|october|november|december|" +
        "jan|feb|mar|apr|jun|jul|aug|sept|sep|oct|nov|dec"

    private fun heMonth(name: String): Int = when (val n = name.trimEnd('\'', '׳')) {
        "מרס" -> 3
        else -> HE_MONTHS.split('|').filter { it != "מרס" }.indexOfFirst { it.startsWith(n) } + 1
    }

    private fun enMonth(name: String): Int =
        listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec").indexOf(name.lowercase().take(3)) + 1

    private fun sunday(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
    private fun monday(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** The first `day` after `from` (a weekday named on that day means next week's). */
    private fun next(from: LocalDate, day: DayOfWeek): LocalDate = from.with(TemporalAdjusters.next(day))

    /** `text` (written on `day`) with " [YYYY-MM-DD]" after each date word. */
    fun annotateDates(text: String, day: LocalDate): String = annotate(text, day, DATE_WORDS)

    private fun annotate(text: String, day: LocalDate, words: List<Pair<Regex, (LocalDate, MatchResult) -> LocalDate?>>): String {
        // `words` starts with EXPLICIT_DATES (DATE_WORDS does, or is it).
        val explicit = mutableSetOf<IntRange>()
        val found = words.flatMapIndexed { i, (re, date) ->
            re.findAll(text).mapNotNull { m -> date(day, m)?.let { if (i < EXPLICIT_DATES.size) explicit += m.range; m.range to it } }
        }.sortedWith(compareBy({ it.first.first }, { -it.first.last }))
        var end = -1
        val kept = found.filter { (r, _) -> (r.first > end).also { if (it) end = r.last } }
            // A weekday after its date ("ב-25/10/2026, יום א'") is that date's,
            // not the next one: on 13.10 that Sunday became the 18th.
            .filterNot { (r, _) -> r !in explicit && explicit.any { e -> e.last < r.first && text.substring(e.last + 1, r.first).matches(Regex("""[\s,()\-–]{0,4}""")) } }
        val out = StringBuilder(text)
        for ((r, d) in kept.asReversed()) out.insert(r.last + 1, " [${both(text.substring(r), day, d)}]")
        return out.toString()
    }

    private val WEEKDAY_WORD = Regex("""יום\s+(?:ראשון|שני|שלישי|רביעי|חמישי|שישי)|יום\s+[אבגדהו]['׳]|שבת""")

    /**
     * A day's name on that very day may mean it or the same day a week on:
     * "היום יום רביעי" is today, "נתראה ביום רביעי" most likely next week.
     * Which, only what was said tells, so both are given, and the model picks
     * (the prompts say to). Said on a Wednesday, "היום יום רביעי" had become
     * the Wednesday after, and an ultrasound that day an event then (28.10.2026).
     */
    private fun both(word: String, day: LocalDate, d: LocalDate): String =
        if (d == day.plusDays(7) && WEEKDAY_WORD.containsMatchIn(word)) "$day או $d" else "$d"

    /** Words for the day itself, as people say it on that day. */
    private val TODAY_WORDS = Regex("""(?<!\p{L})(?:ו?היום|הערב|הבוקר|הצהריים|הלילה|עכשיו|עוד מעט)(?!\p{L})""")

    /**
     * An item the model left with both days (`other`): settled by how people
     * speak. On the day itself they say "היום", "הערב"; its name alone means
     * the week after. So: the later day if the earlier one's hour had passed
     * when it was said (`saidAt`); else that day if what it came from
     * (`texts`: its messages or sentences) speaks of the day itself; else the
     * later. On the Mac, the summary model settled most itself from the whole
     * conversation, and left "נתראה ביום רביעי" (said on a Wednesday) open.
     */
    fun settle(t: ParsedTask, saidAt: Long, texts: List<String>): ParsedTask {
        val other = t.other ?: return t
        val first = t.due ?: return t.copy(other = null)
        val later = (t.timed && first < saidAt) || texts.none(::saysToday)
        return t.copy(due = if (later) other else first, other = null)
    }

    /** Whether `text` speaks of the day itself ("היום", "הערב", "הבוקר"…). */
    fun saysToday(text: String) = TODAY_WORDS.containsMatchIn(text)

    /** Of a document read as text, this much goes into a summary (Documents.condense). */
    private const val DOCUMENT_CHARS = 4000

    /** Read as text (Documents, Links), not by the vision part: shown a line at a time. */
    private fun isText(d: MediaNote): Boolean = d.isLink || (d.kind == "document" && Documents.canRead(d.file ?: d.name ?: ""))

    /** A sheet: a linked one, or an Excel or CSV file. */
    private fun isSheet(d: MediaNote): Boolean =
        if (d.isLink) Links.type(d.source.orEmpty()) == Links.Type.SHEET || d.name.orEmpty().substringAfterLast('.', "").lowercase() in setOf("xlsx", "csv")
        else (d.file ?: d.name ?: "").substringAfterLast('.', "").lowercase() in setOf("xlsx", "csv")

    /** "גיליון ״תורות נשק וסע״ מהקישור", "מסמך הזמנה.docx". */
    private fun documentName(d: MediaNote, hebrew: Boolean): String {
        if (!d.isLink) return (if (hebrew) "מסמך" else "document") + (d.name?.let { " $it" } ?: "")
        val type = Links.type(d.source.orEmpty())
        val what = if (hebrew) type?.label ?: "מסמך" else type?.name?.lowercase() ?: "document"
        return what + (d.name?.let { if (hebrew) " ״$it״" else " \"$it\"" } ?: "") + (if (hebrew) " מהקישור" else " from the link")
    }

    /** A picture, document or video as the model sees it: marked, with its text. */
    private fun mediaLine(d: MediaNote, hebrew: Boolean): String {
        if (d.isVideo) {
            val what = (if (hebrew) "סרטון" else "video") + (d.name?.let { ": $it" } ?: "")
            val parts = listOfNotNull(
                d.speech?.takeIf { it.isNotBlank() }?.let { (if (hebrew) "נשמע בו: " else "said in it: ") + it },
                d.text?.let { (if (hebrew) "רואים בו: " else "seen in it: ") + it },
            )
            return if (parts.isEmpty()) "[$what, " + (if (hebrew) "לא נצפה" else "not watched") + "]" else "[$what] " + parts.joinToString(" ")
        }
        val what = when {
            d.isImage -> (if (hebrew) "תמונה" else "picture") + (d.name?.let { ": $it" } ?: "")
            else -> (if (hebrew) "מסמך" else "document") + (d.name?.let { " $it" } ?: "")
        }
        return if (d.text != null) "[$what] ${d.text}"
        else "[$what, " + (if (hebrew) "לא נקרא" else "not read") + "]"
    }

    /** `text` in pieces of at most MAX_LINE_CHARS, cut between words. */
    private fun pieces(text: String): List<String> {
        val out = mutableListOf<String>()
        var rest = text.trim()
        while (rest.length > MAX_LINE_CHARS) {
            val cut = rest.lastIndexOf(' ', MAX_LINE_CHARS).takeIf { it > MAX_LINE_CHARS / 2 } ?: MAX_LINE_CHARS
            out += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty() || out.isEmpty()) out += rest
        return out
    }

    private val HEADINGS = listOf("תזכורות", "משימות", "Reminders", "Tasks")
    private val EVENT_HEADINGS = listOf("אירועים", "Events")
    private val NOTE_HEADINGS = listOf("לזכור", "To remember")
    private val CHANGE_HEADINGS = listOf("ביטולים ושינויים", "Changes")
    private val CANCELLED = Regex("""(?i)^(?:בוטלה?|מבוטלת?|cancel+ed)\s*:?\s*(\d+)""")
    private val MOVED = Regex("""(?i)^(?:זזה?|הוזזה?|נדחתה?|שונתה?|moved|rescheduled)\s*:?\s*(\d+)""")
    /** A whole line in the form asked: "בוטל: 1", "זז: 2 | 2026-10-18 17:00". */
    private val CHANGE_LINE = Regex("""(?i)^(?:בוטלה?|מבוטלת?|cancel+ed|זזה?|הוזזה?|נדחתה?|שונתה?|moved|rescheduled)\s*:\s*\d+\s*(?:\|.*)?""")
    /** Messages that say something is off: only then is a cancellation the summary lists applied. */
    private val CANCEL_WORDS = Regex("""(?i)בוטל|מבוטל|ביטול|לבטל|מבטל|לא\s+(?:מתקיי|יתקיי|תתקיי)|cancel|called\s+off""")

    /**
     * The saved reminders and events (`open`, as numbered in the summary's
     * input) that the reply's "ביטולים ושינויים" says were cancelled or moved:
     * "- בוטל: 2", "- זז: 1 | 2026-10-18 17:00". A number not on the list, or a
     * move to the same time or to none, isn't a change. A line just so under
     * another heading is one too: "- בוטל: 1" among the reminders (the Mac's
     * Gemma, summarizing a conversation going on, 4.11.2026).
     */
    fun parseChanges(reply: String, open: List<ChatTask>, zone: ZoneId = ZoneId.systemDefault()): List<Change> {
        if (open.isEmpty()) return emptyList()
        val lines = reply.lines()
        val start = lines.indexOfFirst { heading(it, CHANGE_HEADINGS) }
        val elsewhere = lines.map { it.trim().trimStart('-', '*', '•', ' ').trim('*', ' ') }.filter { CHANGE_LINE.matches(it) }
        return ((if (start < 0) emptyList() else section(lines, start)) + elsewhere).mapNotNull { l ->
            CANCELLED.find(l)?.let { m -> open.getOrNull(m.groupValues[1].toInt() - 1)?.let { Change(it, cancelled = true) } }
                ?: MOVED.find(l)?.let { m ->
                    val t = open.getOrNull(m.groupValues[1].toInt() - 1) ?: return@let null
                    val d = DUE.findAll(l.substringAfter("|", l.substring(m.range.last + 1))).lastOrNull() ?: return@let null
                    val time = timeOf(d.groupValues[2])
                    val at = due(d.groupValues[1], time, zone) ?: return@let null
                    Change(t, cancelled = false, at = at, timed = time.isNotEmpty()).takeIf { at != (t.at ?: t.due) }
                }
        }.distinctBy { it.task.id }
    }

    /** The summary's new reminders and events without the ones it cancelled or
     *  moved: the model lists them again too (a cancelled appointment, at its
     *  old time, would come back); a moved one has its new time already. */
    fun withoutChanged(tasks: List<ParsedTask>, changes: List<Change>): List<ParsedTask> {
        fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val changed = changes.map { key(it.task.what) }.toSet()
        // A moved one listed at its new time in other words, too (SavedChanges.relisted).
        return tasks.filter { t -> key(t.what) !in changed && changes.none { c -> c.at != null && c.at == t.due && c.task.event == t.event && alike(c.task.what, t.what) } }
    }

    /** Whether `messages` (or a call's words) say something is cancelled (the guard on the summary's cancellations). */
    fun saysCancelled(messages: List<ChatMessage>): Boolean =
        messages.any { m -> listOfNotNull(m.text, m.voice?.transcript, m.media?.text, m.media?.speech).any(::saysCancelled) }

    fun saysCancelled(text: String): Boolean = CANCEL_WORDS.containsMatchIn(text)

    /** The saved reminders and events, numbered, for a summary's input (calls: Summarizer). */
    fun savedList(open: List<ChatTask>, hebrew: Boolean): String = saved(open, hebrew)

    /** `tasks` with `changes` made: the cancelled done and marked so (struck
     *  through in the done list, "לא מתקיים"), the moved at their new time. */
    fun changed(tasks: List<ChatTask>, changes: List<Change>): List<ChatTask> = tasks.map { t ->
        // What's for a cancelled event is off with it (for a moved one there's
        // nothing to do: it's reminded of with the event).
        val c = changes.firstOrNull { it.task.id == t.id }
            ?: changes.firstOrNull { it.cancelled && it.task.event && t.of == it.task.id && !t.done }
            ?: return@map t
        when {
            c.cancelled -> t.copy(done = true, cancelled = true)
            t.event -> t.copy(at = c.at, timed = c.timed, due = eventReminder(c.at!!, c.timed))
            else -> t.copy(due = c.at)
        }
    }

    /** Cancels and moves what `changes` say, with their alarms. */
    fun applyChanges(context: Context, name: String, changes: List<Change>) {
        if (changes.isEmpty()) return
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat -> before = chat.tasks; chat.copy(tasks = changed(chat.tasks, changes)) }.tasks
        Reminders.sync(context, name, before, after)
    }
    /** What a section lists (or that there's none of): "אין אירועים שנקבעו בשיחה";
     *  one of them ("אין תזכורת", "לא נדרשת פעולה"); or anything at all ("אין
     *  צורך לעשות דבר", "אין מה לעשות"). */
    private const val LISTED = """(?:תי?זכ\S*|משימות|משימה|אירועים|אירוע|פרטים|פרט|בקשות|בקשה|מידע|פעולות|פעולה|נושאים|נושא|""" +
        """מועדים|מועד|תאריכים|תאריך|ביטולים|ביטול|שינויים|שינוי|דברים|דבר|משהו|צורך|מה|תוכניות|תוכנית|תכניות|תכנית)"""

    /** The model saying there's nothing — as asked, "אין", but also quoted
     *  ("\"אין\""), with a word ("אין תזכורות."), for someone ("אני: אין"),
     *  or in a sentence of its own: "אין אירועים שנקבעו בשיחה", "אין פרטים
     *  נוספים על אנשים", "לא נקבעו אירועים" (each saved as a reminder or a
     *  detail, and notified, until 14.10.2026), "אין לך שום דבר לעשות", and
     *  misspelled: "אין תזכירות" (a reminder of its own, 14.10.2026). The
     *  prompt asks for "0" now, which can't be misspelled; these are for when
     *  the model writes words anyway. */
    private val NOTHING = Regex(
        """(?:אין|ללא|none|nothing|n/?a|0)(?:\s+(?:תי?זכ\S*|משימות|אירועים|פרטים|בקשות|כאלה|כאלו|מיוחד\S*|חדש\S*|נוספ\S*|reminders?|tasks?|events?|details?|new|more))*""" +
            """|(?:אין|ללא)\s+(?:(?:כרגע|עדיין|שום|עוד|כל|לי|לך|לנו|לו|לה|להם)\s+){0,2}$LISTED(?:\s.*)?""" +
            """|לא\s+(?:נקבע\S*|הוזכר\S*|נאמר\S*|על[וה]|הי[וה]|צוינ?\S*|נמצא\S*|התקבל\S*|ניתנ?\S*|נדרש\S*|נקבע)\s+(?:\S+\s+)?$LISTED(?:\s.*)?""" +
            """|no\s+(?:new\s+|other\s+|more\s+)?(?:reminders?|tasks?|events?|details?|information|actions?)(?:\s.*)?""",
        RegexOption.IGNORE_CASE,
    )

    /** Whether a line the model wrote says there's nothing (or is only punctuation). */
    fun isNothing(line: String): Boolean {
        val t = line.filter { it.isLetterOrDigit() || it.isWhitespace() || it == '/' }.trim().replace(Regex("""\s+"""), " ")
        return t.isEmpty() || NOTHING.matches(t)
    }

    private fun heading(l: String, names: List<String>) = l.trimStart('*', ' ', '#').let { t -> names.any { t.startsWith(it, ignoreCase = true) } }

    /** A section's lines: what follows its heading on the same line, then
     *  the lines up to the next bold heading; bullets and numbers removed.
     *  A line wholly in brackets is the model's aside, not an item: one
     *  became the task "(אירועים חדשים מההודעות)" (S25, 14.11.2026). */
    private fun section(lines: List<String>, start: Int): List<String> {
        val first = lines[start].substringAfter(":", "").trim().trim('*').trim()
        val body = listOf(first) + lines.drop(start + 1).takeWhile { !it.trimStart().startsWith("**") }
        return body.map { it.trim().trimStart('-', '*', '•', ' ').replace(LIST_NUMBER, "").replace("**", "").trim() }
            .filter { it.isNotEmpty() && !isNothing(it) && !ASIDE.matches(it) }
    }

    /** "(…)" or "[…]", and nothing else: a note in brackets, not something to do. */
    private val ASIDE = Regex("""\([^()]*\)|\[[^\[\]]*]""")

    /** A list's number at a line's start ("1. ", "2)"), not a date's day ("03.11.2026"):
     *  taken for one, the date was cut to "11.2026", and that was the task (3.11.2026). */
    internal val LIST_NUMBER = Regex("""^\d+[.)](?!\d)\s*""")

    /** "מי: מה": who's to do it, before the first colon that isn't a time's ("ב-20:03"). */
    private val DOER = Regex("""^([^:]{1,30}):(?!\d)""")

    /** The personal details in the model's reply ("- detail" lines under
     *  **לזכור:** / **To remember:**). */
    fun parseNotes(reply: String): List<String> {
        val lines = reply.lines()
        val start = lines.indexOfFirst { heading(it, NOTE_HEADINGS) }
        if (start < 0) return emptyList()
        return section(lines, start).map { it.replace(Regex(""" ?[\[(]\d{4}-\d{2}-\d{2}[\])]"""), "").trim() }.filter { it.isNotEmpty() }
    }
    /** A date (and time) in a reminder line, with what led up to it: "| 2026-10-16 10:00" (or "2026-10-16, 10:00"),
     *  "עד 2026-10-16", "[2026-10-16]", "by 2026-10-16". The last one is when it's due; an event's first, when it starts. */
    private val DUE = Regex("""\s*(?:\||(?<!\p{L})(?:עד|ב-?|ביום|by|on|before))?\s*[\[(]?(\d{4}-\d{2}-\d{2})(?:,?[ T](\d{1,2}:\d{2}))?[\])]?""")
    /** A reminder line's "| חוזר: …" (Repeat). */
    private val REPEAT_MARK = Regex("""(?i)חוזר|repeats?\b""")
    /** A time of day on a reminder's line: "17:00", "10:00-12:30" (its start). */
    private val TIME = Regex("""(?<![\d:])([01]?\d|2[0-3]):[0-5]\d(?![\d:])""")
    /** An empty "| when": "| אין", "| None", "| -". */
    private val NO_DUE = Regex("""\s*\|\s*(?:אין|none|n/a|-|—)?\s*$""", RegexOption.IGNORE_CASE)
    /** A day without a time: remind at this hour. */
    const val DEFAULT_HOUR = 9

    /** Splits the model's reply into the summary and its reminders ("- who:
     *  what | when" lines under **תזכורות:** / **Reminders:**). */
    /** A group's request to everyone, as the model words it ("כולנו", "כל ההורים"): "כולם". */
    const val EVERYONE = "כולם"
    private val ALL = Regex("""^(?:כולם|כולנו|כל\s+ה\S+|ה?הורים|המשתתפים|המוזמנים|האורחים|everyone|all(?:\s+of\s+us)?|guests)$""", RegexOption.IGNORE_CASE)
    private fun everyone(who: String) = if (ALL.matches(who.trim())) EVERYONE else who

    /** Words that tell where a line came from, or what it's about: not the
     *  commonest small ones; "מסיבת" as "מסיבה" (as in "מסיבת יום הולדת"). */
    private fun stems(s: String): Set<String> = s.lowercase().split(Regex("""[^\p{L}\p{N}]+"""))
        .map { if (it.length > 3 && it.endsWith('ת')) it.dropLast(1) + "ה" else it }
        .filter { it.length > 1 && it !in SMALL_WORDS }.toSet()
    private val SMALL_WORDS = setOf("את", "של", "על", "עם", "לא", "זה", "יש", "אני", "היום", "מחר", "גם", "או", "כל", "מה", "אם", "the", "to", "and", "of")

    /** The same word, but for up to two of Hebrew's prefixes: "ההולדת" and "הולדת", "ובקבוצות" and "קבוצות". */
    private fun sameWord(a: String, b: String): Boolean {
        if (a == b) return true
        val (long, short) = if (a.length >= b.length) a to b else b to a
        val extra = long.length - short.length
        return short.length >= 3 && extra <= 2 && long.endsWith(short) && long.take(extra).all { it in "והלבמשכ" }
    }

    /** How many of `words` are in `other` (sameWord). */
    private fun shared(words: Set<String>, other: Set<String>): Int = words.count { w -> other.any { sameWord(w, it) } }

    /**
     * `tasks` without the ones that came from what the owner sent: what I
     * write or send is background for the others' replies, not something
     * for me to do — a picture of the app's reminders, sent to a wife, became
     * nine reminders (13.10.2026), however the prompt put it. Gone: anything
     * whose words are from a picture or document I sent, and my own reminders
     * whose words are from my messages, rather than the others'. What I asked
     * someone else to do stays theirs. Events stay: an invitation I forward
     * is an event for both of us (a wedding's Save the Date, 22.10.2026;
     * one made twice is caught by Dedup). Counted by the words that say
     * which ("הדר וטל", "בטבת"), not what kind ("אירוע", "משימה").
     */
    fun withoutSent(tasks: List<ParsedTask>, messages: List<ChatMessage>, owner: String): List<ParsedTask> {
        val mine = messages.filter { it.sender == null }
        if (mine.isEmpty()) return tasks
        fun media(m: ChatMessage) = listOfNotNull(m.media?.text, m.media?.speech).joinToString(" ")
        val sentMedia = stems(mine.joinToString(" ") { media(it) })
        val sent = sentMedia + stems(mine.joinToString(" ") { if (it.media == null) it.text else "" })
        val others = stems(messages.filter { it.sender != null }.joinToString(" ") { it.text + " " + media(it) + " " + (it.voice?.transcript ?: "") })
        fun from(t: ParsedTask, words: Set<String>): Boolean {
            val w = specific(t.what)
            val there = shared(w, words)
            return there >= 2 && there > 2 * shared(w, others)
        }
        return tasks.filterNot { t -> !t.event && (from(t, sentMedia) || (Reminders.isMine(t.who, owner) && from(t, sent))) }
    }

    /**
     * A call's `tasks` without the owner's own: what I say on a call (asking
     * someone, or saying something needs doing) is background, not mine to
     * do, as what I send is (withoutSent; 17.10.2026). Gone: my reminders
     * whose words are from what I said rather than the other side. Events
     * stay: one agreed on is both sides'. Needs the speaker that's me, `me`
     * as the transcript names them (MyVoice); without it, only the prompt says so.
     */
    fun withoutSaid(tasks: List<ParsedTask>, segments: List<Segment>, speakers: List<String>, me: String): List<ParsedTask> {
        val i = speakers.indexOf(me).takeIf { me.isNotBlank() && it >= 0 } ?: return tasks
        val said = stems(segments.filter { it.speaker == i }.joinToString(" ") { it.text })
        val others = stems(segments.filter { it.speaker != null && it.speaker != i }.joinToString(" ") { it.text })
        return tasks.filterNot { t ->
            val w = specific(t.what)
            val there = shared(w, said)
            !t.event && Reminders.isMine(t.who, me) && there >= 2 && there > 2 * shared(w, others)
        }
    }

    fun parseTasks(reply: String, zone: ZoneId = ZoneId.systemDefault()): Pair<String, List<ParsedTask>> {
        val lines = reply.lines()
        val starts = lines.indices.filter {
            heading(lines[it], HEADINGS) || heading(lines[it], EVENT_HEADINGS) || heading(lines[it], NOTE_HEADINGS) || heading(lines[it], CHANGE_HEADINGS)
        }
        // The dates annotateDates added are for the model, not the reader.
        val annotation = Regex(""" ?[\[(]\d{4}-\d{2}-\d{2}(?: או \d{4}-\d{2}-\d{2})?[\])]""")
        if (starts.isEmpty()) return reply.replace(annotation, "").trim() to emptyList()
        val summary = lines.take(starts.first()).joinToString("\n").replace(annotation, "").trim()
        val tasks = starts.filter { !heading(lines[it], NOTE_HEADINGS) && !heading(lines[it], CHANGE_HEADINGS) }.flatMap { start ->
            val event = heading(lines[start], EVENT_HEADINGS)
            section(lines, start)
                .map { raw ->
                    // "what | when (any note)": the date from "when", else from "what"; else
                    // a date written as in the messages ("16/10", "20 בנובמבר") rather than
                    // as asked, worked out the same way, with a time on the line if any.
                    val what = raw.substringBefore("|")
                    // An event's is its start ("2026-12-31 – 2027-01-01": a stay, from the 31st).
                    fun pick(found: Sequence<MatchResult>) = if (event) found.firstOrNull() else found.lastOrNull()
                    val asked = pick(DUE.findAll(raw.substringAfter("|", ""))) ?: pick(DUE.findAll(what))
                    val m = asked ?: pick(DUE.findAll(annotate(raw, LocalDate.now(zone), EXPLICIT_DATES)))
                    val time = timeOf(m?.groupValues?.get(2)?.ifEmpty { if (asked == null) TIME.find(raw)?.value.orEmpty() else "" }.orEmpty())
                    // Both days of a day's name said on that day, left for us to settle (settle).
                    val whenField = raw.split('|').getOrNull(1).orEmpty()
                    val two = DUE.findAll(whenField).toList().takeIf { it.size == 2 && whenField.substring(it[0].range.last + 1, it[1].range.first).trim() == "או" }
                    val due = (two?.first() ?: m)?.let { due(it.groupValues[1], time, zone) }
                    val other = two?.last()?.let { due(it.groupValues[1], time, zone) }
                    val timed = m != null && time.isNotEmpty()
                    val line = what.replace(DUE, "").replace(NO_DUE, "").trim().trimEnd('|', ' ', ',', '.')
                    // A date before the colon ("03.11.2026: תשלום") is when, not who: it's read above.
                    val split = DOER.find(line)
                    val who = split?.groupValues?.get(1)?.trim().orEmpty().takeIf { w -> w.any { it.isLetter() } }.orEmpty()
                    val rest = split?.let { line.substring(it.range.last + 1).trim() } ?: line
                    // "| חוזר: כל יום שלישי ב-17:00": a suggestion, for the user to say yes to.
                    // Its day gave the date above; "כל ערב ב-21:00" has none: its hour,
                    // from today (Repeat.first moves it on once it repeats).
                    val repeat = raw.split('|').drop(1).firstOrNull { REPEAT_MARK.containsMatchIn(it) }
                        ?.let { Repeat.parse(it.substringAfter(':', it))?.encode() }
                    val hour = if (due == null && repeat != null) TIME.find(raw)?.value?.let(::timeOf)?.takeIf { it.isNotEmpty() } else null
                    val first = hour?.let { due(LocalDate.now(zone).toString(), it, zone) } ?: due
                    val firstTimed = timed || hour != null
                    val why = whyOf(raw)
                    when {
                        event -> ParsedTask("", line, due, timed, event = true, why = why, other = other)
                        who.isNotEmpty() -> ParsedTask(everyone(who), rest, first, firstTimed, repeat = repeat, why = why, other = other.takeIf { first == due })
                        else -> ParsedTask("", rest, first, firstTimed, repeat = repeat, why = why, other = other.takeIf { first == due })
                    }
                }
                // Something to do has words: not a date or a number alone.
                .filter { it.what.isNotEmpty() && !isNothing(it.what) && it.what.any { c -> c.isLetter() } }
        }
        return summary to tasks
    }

    /** When to be reminded of an event at `at`: that morning, or the evening
     *  before if it starts early. */
    fun eventReminder(at: Long, timed: Boolean, zone: ZoneId = ZoneId.systemDefault()): Long {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        val r = if (timed && t.hour < EARLY_EVENT_HOUR) t.minusDays(1).withHour(EVENING_BEFORE_HOUR).withMinute(0)
        else t.withHour(DEFAULT_HOUR).withMinute(0)
        return r.toInstant().toEpochMilli()
    }

    /** Events before this hour are reminded of the evening before, at EVENING_BEFORE_HOUR. */
    private const val EARLY_EVENT_HOUR = 11
    private const val EVENING_BEFORE_HOUR = 20

    /** "למה: …" on a line (asked for, 22.10.2026), or the part after the
     *  time that isn't a time, a repeat or "0": the model wrote the reason
     *  without its label in one run of two. */
    internal fun whyOf(raw: String): String? = raw.split('|').drop(1).map { it.trim() }
        .firstOrNull { p -> WHY_MARK.containsMatchIn(p) || (p.isNotEmpty() && !DUE.containsMatchIn(p) && !REPEAT_MARK.containsMatchIn(p) && !isNothing(p) && p.any { it.isLetter() }) }
        ?.replace(WHY_MARK, "")?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }

    private val WHY_MARK = Regex("""^\s*(?:למה|why)\s*:\s*""", RegexOption.IGNORE_CASE)

    /** How many messages a task keeps as its sources, and the most of each. */
    private const val MAX_SOURCES = 3
    private const val SOURCE_CHARS = 220

    /**
     * `tasks`, each with the messages it came from (ChatTask.sources): the
     * ones sharing the most words with it and its reason — a picture by what
     * was read in it, a voice message by its transcript — so the user sees
     * what made it ("מה יצר את האירוע?"), and the model can tell two events
     * apart or together (Dedup). Asked for after a wedding's invitation,
     * sent twice as pictures, became two events (22.10.2026).
     */
    /** Of `tasks` (a summary's, with `earlier` messages read before `messages`), not those only the
     *  earlier ones are behind: told not to, the model may write one of theirs again. Kept when no
     *  message has its words (said in other words): the merge's and Dedup's to tell. */
    fun notFromEarlier(tasks: List<ParsedTask>, earlier: List<ChatMessage>, messages: List<ChatMessage>, owner: String = ""): List<ParsedTask> {
        if (earlier.isEmpty()) return tasks
        val inNew = withSources(tasks, messages, owner)
        val inEarlier = withSources(tasks, earlier, owner)
        return tasks.filterIndexed { i, _ -> inNew[i].sources.isNotEmpty() || inEarlier[i].sources.isEmpty() }
    }

    fun withSources(tasks: List<ParsedTask>, messages: List<ChatMessage>, owner: String = ""): List<ParsedTask> {
        if (messages.isEmpty()) return tasks
        val me = if (owner.isBlank()) "אני" else owner.trim()
        val lines = messages.map { m -> sourceLine(m, me) }
        val words = lines.map { stems(it) }
        return tasks.map { t ->
            val w = specific(t.what + " " + t.why.orEmpty())
            val scores = words.map { shared(w, it) }
            val best = scores.max()
            if (best == 0) return@map t
            val picked = lines.indices.filter { scores[it] == best || scores[it] >= 2 }
                .sortedByDescending { scores[it] }.take(MAX_SOURCES).sorted()
            t.copy(sources = picked.map { lines[it] })
        }
    }

    /** A message as a source reads: "who: what", a picture or document by what was read in it. */
    internal fun sourceLine(m: ChatMessage, me: String): String {
        val who = m.sender ?: me
        val media = m.media
        val text = when {
            media?.text != null -> (if (media.isImage) "[תמונה] " else if (media.isVideo) "[סרטון] " else "[מסמך] ") + media.text
            m.voice?.transcript != null -> "[הודעה קולית] " + m.voice.transcript
            else -> m.text
        }.replace('\n', ' ').trim()
        val cut = if (text.length > SOURCE_CHARS) text.take(SOURCE_CHARS).trimEnd() + "…" else text
        // Forwarded: marked here too, for the checks asked about it (MessageTasks, RealTask) and its "מה יצר".
        return "$who: " + forwarded(m, true, cut)
    }

    /** The model's time, or none for "00:00": it wrote that for "עד 13:00"
     *  (a courier's SMS, 16.10.2026), and hardly anything is at midnight. */
    private fun timeOf(time: String): String = if (time.matches(Regex("""0?0:00"""))) "" else time

    private fun due(date: String, time: String, zone: ZoneId): Long? = runCatching {
        val d = java.time.LocalDate.parse(date)
        val t = if (time.isEmpty()) java.time.LocalTime.of(DEFAULT_HOUR, 0)
        else java.time.LocalTime.parse(time.padStart(5, '0'))
        d.atTime(t).atZone(zone).toInstant().toEpochMilli()
    }.getOrNull()

    /** Adds a summary and its tasks. Earlier tasks from the messages it
     *  covers are replaced, except ones already ticked off; the rest stay
     *  until ticked off or removed. */
    /** `names`: not to link a reminder to an event by (Family: the child's
     *  name is in most of what's about them). */
    /** `replaces`: the summary this one continues (rolling), written again whole: it goes. The tasks
     *  are merged over `tasksFrom`…`tasksTo` (the new messages' only): the earlier part's, the user's
     *  by now (ticked, moved, kept), stay as they are. */
    fun saveSummary(
        context: Context, name: String, summary: ChatSummary, tasks: List<ParsedTask>, notes: List<String> = emptyList(), names: Set<String> = emptySet(),
        replaces: ChatSummary? = null, tasksFrom: Long = summary.from, tasksTo: Long = summary.to,
    ) {
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(
                // By time: one of earlier messages (CatchUp) may come after later ones.
                // One of the same messages already (summarized twice: asked for
                // twice): replaced, not kept beside it — two crashed the person's page.
                summaries = (chat.summaries.filterNot { it.from == summary.from && it.to == summary.to || it == replaces } + summary)
                    .sortedBy { it.to }.takeLast(MAX_SUMMARIES),
            ).let { withTasks(it, if (chat.service) forService(tasks) else forEvents(tasks), "", tasksFrom, tasksTo, names) }.copy(
                // A group's details have no one subject, a service's aren't personal: not kept.
                notes = if (chat.group || chat.service) chat.notes else mergeNotes(chat.notes, notes, "", summary.to),
            )
        }.tasks
        // Written again: what "לסכם מחדש" took away isn't needed any more.
        redoBackup(context, name).delete()
        Reminders.sync(context, name, before, after)
    }

    /** A call's reminders, kept with the contact's (by `name`): they replace
     *  the open ones from an earlier summary of the same call. */
    fun saveCallReminders(context: Context, name: String, recording: Recording, tasks: List<ParsedTask>, notes: List<String> = emptyList()) {
        val from = recording.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(
                notes = mergeNotes(chat.notes, notes, callSource(recording), from),
            ).let { withTasks(it, forEvents(tasks), callSource(recording), from, from + recording.durationMs) }
        }.tasks
        Reminders.sync(context, name, before, after)
    }

    fun callSource(recording: Recording) = "call:${recording.fileName}"

    /** How two tasks' words are told apart: letters and digits only. */
    fun taskKey(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** `tasks` into `chat`: not one the user said isn't a task; the ones the last check wasn't sure of
     *  (ParsedTask.review) waiting apart, once (Chat.review); the rest merged (merge). */
    internal fun withTasks(chat: Chat, tasks: List<ParsedTask>, source: String, from: Long, to: Long, names: Set<String> = emptySet()): Chat {
        val (unsure, sure) = tasks.filter { taskKey(it.what) !in chat.dismissed }.partition { it.review }
        val merged = merge(chat.tasks, sure, source, from, to, names)
        val have = (merged + chat.review).map { taskKey(it.what) }.toSet()
        val ids = System.currentTimeMillis() * 100 + 90
        val waiting = unsure.filter { taskKey(it.what) !in have }.distinctBy { taskKey(it.what) }.mapIndexed { i, t ->
            ChatTask(t.who, t.what, from, to, due = t.due, id = ids + i, source = source, timed = t.timed && t.due != null, repeatSuggested = t.repeat, why = t.why, sources = t.sources)
        }
        return chat.copy(tasks = merged, review = chat.review + waiting)
    }

    /** "לבדיקה": kept — one of the chat's tasks, with its reminder. */
    fun keepReview(context: Context, name: String, task: ChatTask) {
        var before = emptyList<ChatTask>()
        val after = update(context, name) { c ->
            before = c.tasks
            c.copy(review = c.review.filterNot { it.id == task.id }, tasks = if (c.tasks.any { it.id == task.id }) c.tasks else c.tasks + task)
        }.tasks
        Reminders.sync(context, name, before, after)
        // An event (Wanted's, 0.9.55): into their calendar too, if theirs go to one.
        if (task.event) CalendarSync.later(context, name)
    }

    /** "לא משימה": gone, from "לבדיקה" or the tasks, and not made again from what's summarized later. */
    fun dismiss(context: Context, name: String, task: ChatTask) {
        var before = emptyList<ChatTask>()
        val after = update(context, name) { c ->
            before = c.tasks
            c.copy(
                review = c.review.filterNot { it.id == task.id },
                tasks = c.tasks.filterNot { it.id == task.id || task.event && it.of == task.id },
                dismissed = (c.dismissed + listOfNotNull(taskKey(task.what), task.original?.let(::taskKey))).distinct().takeLast(MAX_DISMISSED),
            )
        }.tasks
        Reminders.sync(context, name, before, after)
    }

    /** "לבטל" after keeping or dismissing one in "לבדיקה": waiting there again. */
    fun backToReview(context: Context, name: String, task: ChatTask) {
        var before = emptyList<ChatTask>()
        val after = update(context, name) { c ->
            before = c.tasks
            c.copy(
                tasks = c.tasks.filterNot { it.id == task.id },
                review = c.review.filterNot { it.id == task.id } + task,
                dismissed = c.dismissed - taskKey(task.what),
            )
        }.tasks
        Reminders.sync(context, name, before, after)
    }

    /** Words of tasks not made again, a chat's newest. */
    private const val MAX_DISMISSED = 200

    /** Every chat's tasks waiting in "לבדיקה", newest first. */
    fun toReview(context: Context): List<Pair<String, ChatTask>> =
        all(context).flatMap { c -> c.review.map { c.name to it } }.sortedByDescending { it.second.to }

    /** `tasks` (from `source`, covering `from`…`to`) added to `old`: open
     *  reminders the new ones replace go; ticked-off ones, and ones from
     *  elsewhere, stay. */
    internal fun merge(old: List<ChatTask>, tasks: List<ParsedTask>, source: String, from: Long, to: Long, names: Set<String> = emptySet()): List<ChatTask> {
        fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        fun day(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
        // The same one: the same words; an event, also on the same day (two
        // "יום הולדת" on different days are two).
        fun same(a: ChatTask, t: ParsedTask) = (key(a.what) == key(t.what) || a.original?.let { key(it) == key(t.what) } == true) &&
            (!t.event || a.at == null || day(a.at) == day(t.due))
        // The same event in other words (said again later, or twice at once):
        // at the same time; or, not both with a time, on the same day, one
        // saying all the other does. A group's "מפגש גיבוש ראשון, כיתה ח'3"
        // and, a day later, its "פיקניק משפחות", both Friday 11:00 (21.10.2026).
        fun words(s: String) = stems(s).filter { w -> ANY_EVENT.none { sameWord(w, it) } }.toSet()
        fun within(a: String, b: String) = words(a).let { w -> w.isNotEmpty() && shared(w, words(b)) == w.size }
        fun sameEvent(a: Long, aTimed: Boolean, aWhat: String, b: Long, bTimed: Boolean, bWhat: String) =
            if (aTimed && bTimed) a == b else day(a) == day(b) && (within(aWhat, bWhat) || within(bWhat, aWhat))
        fun again(a: ChatTask, t: ParsedTask) = !a.done && a.at != null && t.event && t.due != null && sameEvent(a.at, a.timed, a.what, t.due, t.timed, t.what)
        // Said again with more: all its words, and others ("מסיבת סיום" →
        // "מסיבת סיום אצל דנה"). The saved one takes the new words; otherwise
        // it stays as it is, and the new one isn't added.
        fun more(a: ChatTask, t: ParsedTask) = within(a.what, t.what) && words(t.what).size > words(a.what).size
        // One the user changed stays as they wrote it.
        val kept = old.filter { it.done || it.original != null || it.source != source || (source.isEmpty() && (it.from < from || it.to > to)) }
            // Open and without a date, and here again with one (summarized
            // again, its date now read): the new one replaces it.
            .filterNot { k -> !k.done && k.at == null && k.due == null && tasks.any { t -> t.due != null && key(t.what) == key(k.what) } }
            .map { k -> tasks.firstOrNull { t -> k.original == null && again(k, t) && more(k, t) }?.let { k.copy(what = it.what) } ?: k }
        val ids = System.currentTimeMillis() * 100
        // To be done by a day already gone (said in messages or a call from
        // before, brought in by CatchUp): past, not a reminder.
        val today = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val new = tasks.filter { t -> kept.none { same(it, t) || again(it, t) } }
            .filter { t -> t.event || t.due == null || t.due >= today }
            .distinctBy { key(it.what) + if (it.event) "@" + day(it.due) else "" }
            .let { ts ->
                ts.filterIndexed { i, t ->
                    !t.event || t.due == null ||
                        ts.take(i).none { e -> e.event && e.due != null && sameEvent(e.due, e.timed, e.what, t.due, t.timed, t.what) }
                }
            }
            .mapIndexed { i, t ->
                if (t.event && t.due != null) {
                    ChatTask("", t.what, from, to, due = eventReminder(t.due, t.timed), id = ids + i, source = source, at = t.due, timed = t.timed, why = t.why, sources = t.sources)
                } else {
                    ChatTask(t.who, t.what, from, to, due = t.due, id = ids + i, source = source, timed = t.timed && t.due != null, repeatSuggested = t.repeat, why = t.why, sources = t.sources)
                }
            }
        val events = kept + new
        return kept + new.map { t -> eventFor(t, events, ignore = names)?.let { t.copy(of = it.id) } ?: t }
    }

    /** Words a reminder and an event can share that don't say which event. */
    private val ANY_EVENT = setOf("יום", "אירוע", "אירועים", "event")

    /** One says all the other does, in other words or with more ("ארוחת ערב עם אבא",
     *  "ארוחת ערב עם אבא בבית של אבא"): merge's test for an event said again. */
    fun alike(a: String, b: String): Boolean {
        fun words(s: String) = stems(s).filter { w -> ANY_EVENT.none { sameWord(w, it) } }.toSet()
        fun within(x: String, y: String) = words(x).let { w -> w.isNotEmpty() && shared(w, words(y)) == w.size }
        return within(a, b) || within(b, a)
    }

    /** Words that say what kind of thing it is, not which. */
    private val ANY_KIND = ANY_EVENT + setOf("משימה", "משימות", "תזכורת", "תזכורות", "task", "reminder")

    /** The words of `what` that say which one it is. */
    private fun specific(what: String): Set<String> = stems(what).filter { w -> ANY_KIND.none { sameWord(w, it) } }.toSet()

    /** Done before the event, not at it ("להירשם לסדנה", "לקנות מתנה"): undated, a reminder of its own. */
    private val BEFORE = Regex("""^(?:ל?הירשם|ל?הרשם|ל?אשר|ל?שלם|ל?קנות|ל?הזמין|ל?רכוש|ל?שלוח|ל?העביר|register|sign\s+up|rsvp|confirm|pay|buy|order|book|send)(?!\p{L})""", RegexOption.IGNORE_CASE)

    /**
     * The event, of `events`, that reminder `t` is for: it's shown with the
     * event, in its notification and its row, rather than on its own, and
     * goes if the event is cancelled — an invitation's "bring swimsuits" with
     * the birthday, a clinic's "cancel or change it if you can't come" with
     * the appointment (two notifications each, 13.10.2026). One due on the
     * event's day, not before the event's own reminder; or, undated, one it
     * names (not one to do before it): a word of it, said together; two,
     * said later. `cancelledToo`: one already cancelled may be it.
     */
    fun eventFor(t: ChatTask, events: List<ChatTask>, cancelledToo: Boolean = false, ignore: Set<String> = emptySet()): ChatTask? {
        if (t.event || t.done) return null
        val open = events.filter { it.event && (!it.done || cancelledToo && it.cancelled) && it.at != null && it.id != t.id }
        val zone = ZoneId.systemDefault()
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        t.due?.let { due -> return open.firstOrNull { e -> day(e.at!!) == day(due) && due >= (e.due ?: e.at) } }
        if (BEFORE.containsMatchIn(t.what.trim())) return null
        val ignored = ignore.flatMap { stems(it) }
        val words = stems(t.what).filter { w -> ANY_EVENT.none { sameWord(w, it) } && ignored.none { sameWord(w, it) } }.toSet()
        return open.filter { e ->
            shared(words, stems(e.what)) >= (if (e.from == t.from && e.to == t.to && e.source == t.source) 1 else 2)
        }.minByOrNull { e -> (if (e.from == t.from && e.to == t.to) 0L else 1L shl 62) + e.at!! }
    }

    /** The event `t` is shown with, if it's still there. */
    fun eventOf(t: ChatTask, tasks: List<ChatTask>): ChatTask? = t.of?.let { id -> tasks.firstOrNull { it.id == id && it.event } }

    /** The reminders shown with `event`. */
    fun parts(event: ChatTask, tasks: List<ChatTask>): List<ChatTask> = if (event.event) tasks.filter { it.of == event.id } else emptyList()

    /** `notes` (from `source`, said at `time`) added to `old`: a call summarized
     *  again replaces its earlier notes; ones already there, however worded
     *  (sameNote), aren't added twice. */
    private fun mergeNotes(old: List<PersonNote>, notes: List<String>, source: String, time: Long): List<PersonNote> {
        val kept = if (source.isEmpty()) old else old.filter { it.source != source }
        val ids = System.currentTimeMillis() * 100
        val new = mutableListOf<PersonNote>()
        for (n in notes) {
            if ((kept + new).none { sameNote(it.text, n) }) new += PersonNote(n, time, source, ids + new.size)
        }
        return (kept + new).takeLast(MAX_NOTES)
    }

    private fun words(s: String) = s.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length > 1 }.toSet()

    /** The same detail in other words: "היא אוהבת שוקולד מריר" and "אוהבת
     *  שוקולד מריר" — nearly all the words of the shorter one are in the other. */
    fun sameNote(a: String, b: String): Boolean {
        val x = words(a)
        val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return a.trim() == b.trim()
        val common = x.intersect(y).size
        return common == minOf(x.size, y.size) || (common >= 2 && common.toDouble() / minOf(x.size, y.size) >= 0.8)
    }

    /** Forgets a personal detail. */
    fun removeNote(context: Context, name: String, note: PersonNote) {
        update(context, name) { chat -> chat.copy(notes = chat.notes.filter { it.id != note.id }) }
    }

    /** Puts back a detail removed by mistake. */
    fun restoreNote(context: Context, name: String, note: PersonNote) {
        update(context, name) { chat -> if (chat.notes.any { it.id == note.id }) chat else chat.copy(notes = (chat.notes + note).sortedBy { it.time }) }
    }

    /** A detail the user adds by hand. */
    fun addNote(context: Context, name: String, text: String) {
        val now = System.currentTimeMillis()
        update(context, name) { chat -> chat.copy(notes = chat.notes + PersonNote(text.trim(), now, Reminders.MANUAL, now * 100)) }
    }

    /** A service's requests come without a time of their own: the model
     *  gives "לאשר הגעה" the appointment's time (as it should "buy flowers
     *  for the visit", in a chat), which is too late to be of use; the
     *  appointment is reminded of anyway. Tried with llama.cpp on a clinic's
     *  SMS ("לאישור השב 1") and a blood test's ("יש להגיע 10 דקות לפני"). */
    fun forService(tasks: List<ParsedTask>): List<ParsedTask> {
        val events = tasks.filter { it.event }
        val times = events.mapNotNull { it.due }.toSet()
        return tasks
            // "לרופא משפחה", "attend appointment": the appointment again, as a task.
            .filter { t -> t.event || !(t.due in times && (events.any { sameNote(it.what, t.what) } || GO.containsMatchIn(t.what) && !EARLY.containsMatchIn(t.what))) }
            .map { if (!it.event && it.due in times) it.copy(due = null, timed = false) else it }
    }

    /** Something to do for an event, at the event's time ("להביא בגדי ים ליום
     *  ההולדת" | the party's 10:00, as the prompt asks): reminded with the
     *  event — that morning, or the evening before an early one — not once
     *  it has started. */
    fun forEvents(tasks: List<ParsedTask>): List<ParsedTask> {
        val events = tasks.filter { it.event && it.due != null && it.timed }.mapNotNull { it.due }.toSet()
        return tasks.map { t -> if (!t.event && t.due != null && t.timed && t.due in events) t.copy(due = eventReminder(t.due, true), timed = false) else t }
    }

    private val GO = Regex("""(?i)^\s*(?:ל?הגיע|ללכת|להיות\s+ב|attend|go\s+to|be\s+at)""")
    private val EARLY = Regex("""(?i)לפני|מוקדם|להביא|before|early|bring""")

    /** A new time for a reminder (snoozed, or the date fixed: the model's
     *  dates can be wrong). For an event, `at` is when it is, and the
     *  reminder follows (eventReminder). For a task, `ownTime`: `at` is when
     *  it's to be done (a heads-up rings before it, Reminders.aheadOf), not
     *  only when to be reminded ("בעוד שעה", "מחר ב-9:00"). */
    fun setDue(context: Context, name: String, task: ChatTask, at: Long, timed: Boolean = true, ownTime: Boolean = false) {
        editTask(context, name, task) {
            if (it.event) it.copy(at = at, timed = timed, due = eventReminder(at, timed))
            else it.copy(due = at, done = false, timed = ownTime)
        }
    }

    /** A task's reminder taken away ("להסיר את התזכורת"): it's in משימות again. */
    fun clearDue(context: Context, name: String, task: ChatTask) = editTask(context, name, task) { it.copy(due = null, timed = false) }

    /** The heads-up before it, for this one: minutes, 0 for none, null for Settings'. */
    fun setLead(context: Context, name: String, task: ChatTask, minutes: Int?) = editTask(context, name, task) { it.copy(lead = minutes) }

    /** An event with no reminders at all, or with them again. */
    fun setQuiet(context: Context, name: String, task: ChatTask, quiet: Boolean) = editTask(context, name, task) { it.copy(quiet = quiet) }

    /** "סימון כמועדפת": first on משימות. */
    fun setFavorite(context: Context, name: String, task: ChatTask, favorite: Boolean) = editTask(context, name, task) { it.copy(favorite = favorite) }

    /**
     * A task made an event, or the other way (asked for, 20.10.2026: what
     * the model decided, the user can change). A task becomes an event at its
     * time (`at`, when it had none); an event becomes a task rung at its time.
     * The reminders follow; tasks that went with the event stay, on their own.
     */
    fun toEvent(context: Context, name: String, task: ChatTask, at: Long = task.due ?: 0, timed: Boolean = task.timed || task.due != null) =
        editTask(context, name, task) { it.copy(at = at, timed = timed, due = eventReminder(at, timed), repeat = null, lead = null) }

    fun toTask(context: Context, name: String, task: ChatTask) =
        editTask(context, name, task) { it.copy(due = it.at ?: it.due, timed = it.timed, at = null, lead = null, quiet = false) }

    /** Its words, and whose it is, as the user corrects them ("עריכה"); the model's words kept in `original`. */
    fun setText(context: Context, name: String, task: ChatTask, what: String, who: String) = editTask(context, name, task) {
        if (it.what == what.trim() && it.who == who) it else it.copy(what = what.trim(), who = who, original = it.original ?: it.what)
    }

    /** One task changed by `edit`, its alarms following. */
    fun editTask(context: Context, name: String, task: ChatTask, edit: (ChatTask) -> ChatTask) {
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(tasks = chat.tasks.map { if (it.id == task.id) edit(it) else it })
        }.tasks
        Reminders.sync(context, name, before, after)
    }

    /** An event of the user's own (said, VoiceReminder), at `at`; returns it. */
    fun addEvent(context: Context, name: String, what: String, at: Long, timed: Boolean): ChatTask {
        val now = System.currentTimeMillis()
        val event = ChatTask("", what.trim(), now, now, due = eventReminder(at, timed), id = now * 100, source = Reminders.MANUAL, at = at, timed = timed)
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(tasks = chat.tasks + event)
        }.tasks
        Reminders.sync(context, name, before, after)
        return event
    }

    /** A reminder the user adds by hand. */
    /** Adds a reminder (or, without `due`, a task) of the user's own; returns it.
     *  `timed`: `due` is when it's to be done, said (a heads-up rings before). */
    fun addTask(context: Context, name: String, what: String, due: Long?, repeat: Repeat? = null, timed: Boolean = false): ChatTask {
        val now = System.currentTimeMillis()
        val task = ChatTask("", what.trim(), now, now, due = due, id = now * 100, source = Reminders.MANUAL, repeat = repeat?.encode(), timed = timed && due != null)
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(tasks = chat.tasks + task)
        }.tasks
        Reminders.sync(context, name, before, after)
        return task
    }

    /** A task asked of the user out loud by `name` (VoiceRequests): theirs to do, on `name`'s
     *  page, with what was said (`said`, "who: what") as its source; returns it. */
    fun addVoiceTask(context: Context, name: String, what: String, due: Long?, timed: Boolean, said: String): ChatTask {
        val now = System.currentTimeMillis()
        val task = ChatTask("", what.trim(), now, now, due = due, id = now * 100, source = Reminders.VOICE, timed = timed && due != null, sources = listOf(said))
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(tasks = chat.tasks + task)
        }.tasks
        Reminders.sync(context, name, before, after)
        return task
    }

    /** Makes a reminder repeat (`rule`), or not (null); a suggestion from the
     *  messages is answered either way. One without a time gets its first. */
    fun setRepeat(context: Context, name: String, task: ChatTask, rule: Repeat?) {
        val now = System.currentTimeMillis()
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(tasks = chat.tasks.map {
                when {
                    it.id != task.id -> it
                    rule == null -> it.copy(repeat = null, repeatSuggested = null)
                    else -> it.copy(repeat = rule.encode(), repeatSuggested = null, due = rule.first(it.due ?: Repeat.defaultFrom(now), now), done = false)
                }
            })
        }.tasks
        Reminders.sync(context, name, before, after)
    }

    /** Puts back a reminder removed by mistake (the "לבטל" after deleting). */
    fun restoreTask(context: Context, name: String, task: ChatTask) {
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            // Or as it was before ("לבטל" after a repeating one moved on).
            // Back after "זו לא משימה" too: its words may be made again.
            if (chat.tasks.any { it.id == task.id }) chat.copy(tasks = chat.tasks.map { if (it.id == task.id) task else it })
            else chat.copy(tasks = chat.tasks + task, dismissed = chat.dismissed - taskKey(task.what))
        }.tasks
        Reminders.sync(context, name, before, after)
    }

    /** Ticks a reminder off (`done`), back on, or removes it (null). A
     *  repeating one ticked off moves on to its next time instead. An event
     *  removed takes what's for it with it ([parts]): left, they showed on
     *  their own, its event gone ("כולם: …" for a carnival long past, 0.9.39,
     *  5.11.2026). */
    fun setTask(context: Context, name: String, task: ChatTask, done: Boolean?) {
        val now = System.currentTimeMillis()
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(tasks = chat.tasks.mapNotNull {
                val rule = Repeat.decode(it.repeat)
                when {
                    it.id == task.id && done == true && rule != null && !it.event ->
                        it.copy(due = rule.next(it.due ?: Repeat.defaultFrom(now), maxOf(now, it.due ?: now)), done = false)
                    it.id == task.id -> done?.let { d -> it.copy(done = d, cancelled = it.cancelled && d) }
                    // An event taking place after all ("מתקיים בכל זאת"): what's for it is back too.
                    task.event && task.cancelled && done == false && it.of == task.id && it.cancelled -> it.copy(done = false, cancelled = false)
                    task.event && done == null && it.of == task.id -> null
                    else -> it
                }
            })
        }.tasks
        Reminders.sync(context, name, before, after)
    }
}
