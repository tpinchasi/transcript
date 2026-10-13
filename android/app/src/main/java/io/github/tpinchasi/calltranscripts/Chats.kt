package io.github.tpinchasi.calltranscripts

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Environment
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
    /** WhatsApp's file, once matched (so it isn't matched twice). */
    val source: String? = null,
    /** The copy in Chats.voiceDir. */
    val file: String? = null,
    val transcript: String? = null,
    /** No file turned up for it, or it couldn't be transcribed. */
    val error: String? = null,
)

/** A picture or document. The notification says "📷 Photo" (with any
 *  caption) or "📄 name.pdf"; the file is the one WhatsApp saves (or one
 *  shared into the app), read by Gemma's vision part (ImageReader). */
data class MediaNote(
    /** "image" or "document". */
    val kind: String,
    /** A document's file name, or a picture's caption, from the notification. */
    val name: String? = null,
    /** WhatsApp's file, once matched (so it isn't matched twice). */
    val source: String? = null,
    /** The copy in Chats.mediaDir. */
    val file: String? = null,
    /** What was read in it. */
    val text: String? = null,
    val error: String? = null,
) {
    val isImage: Boolean get() = kind == "image"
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
) {
    val event: Boolean get() = at != null
}

/** A reminder (or an event, from the summary's "אירועים"/"Events") as the
 *  model wrote it; `timed`: `due` has a time of day, not just a date. */
data class ParsedTask(val who: String, val what: String, val due: Long? = null, val timed: Boolean = false, val event: Boolean = false)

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

/** The saved messages of one WhatsApp chat, by its name as the
 *  notifications show it (the contact, or the group). */
data class Chat(
    val name: String,
    val group: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    /** Oldest first: each burst of messages gets its own (ChatSummaryJob). */
    val summaries: List<ChatSummary> = emptyList(),
    val tasks: List<ChatTask> = emptyList(),
) {
    val summary: ChatSummary? get() = summaries.lastOrNull()

    /** Time of the last message summarized: later ones are new. */
    val watermark: Long get() = summaries.maxOfOrNull { it.to } ?: 0L

    /** The messages after the watermark. */
    val unsummarized: List<ChatMessage> get() = watermark.let { w -> messages.filter { it.time > w } }

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("group", group)
        put("messages", JSONArray().apply {
            messages.forEach { m ->
                put(JSONObject().apply {
                    put("time", m.time)
                    put("sender", m.sender ?: JSONObject.NULL)
                    put("text", m.text)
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
                        })
                    }
                })
            }
        })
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
        put("tasks", JSONArray().apply {
            tasks.forEach { t ->
                put(JSONObject().apply {
                    put("who", t.who)
                    put("what", t.what)
                    put("from", t.from)
                    put("to", t.to)
                    put("done", t.done)
                    put("due", t.due ?: JSONObject.NULL)
                    put("id", t.id)
                    put("source", t.source)
                    put("at", t.at ?: JSONObject.NULL)
                    put("timed", t.timed)
                })
            }
        })
    }

    companion object {
        private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)

        fun fromJson(o: JSONObject): Chat {
            val msgs = o.getJSONArray("messages")
            val tasks = o.optJSONArray("tasks") ?: JSONArray()
            return Chat(
                name = o.getString("name"),
                group = o.optBoolean("group"),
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
                            MediaNote(d.getString("kind"), d.str("name"), d.str("source"), d.str("file"), d.str("text"), d.str("error"))
                        },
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
                },
                // Without "nothing" reminders saved before Chats.isNone caught them all.
                tasks = List(tasks.length()) { i ->
                    val t = tasks.getJSONObject(i)
                    ChatTask(
                        t.getString("who"), t.getString("what"), t.getLong("from"), t.getLong("to"), t.optBoolean("done"),
                        if (t.isNull("due")) null else t.optLong("due"),
                        t.optLong("id", (t.getString("what") + t.getLong("from")).hashCode().toLong()),
                        t.optString("source"),
                        if (t.isNull("at")) null else t.optLong("at"),
                        t.optBoolean("timed"),
                    )
                }.filterNot { Chats.isNone(it.what) },
            )
        }
    }
}

/**
 * WhatsApp chats followed through their notifications (WhatsAppListener):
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
    /** Like Summarizer.MAX_LINE_CHARS: longer messages go on several lines. */
    private const val MAX_LINE_CHARS = 2000
    /** How long after a voice message its file may turn up (WhatsApp
     *  downloads it when the phone is online), and before: clocks differ. */
    private const val VOICE_WAIT_MS = 6 * 3600_000L
    private const val VOICE_EARLY_MS = 2 * 60_000L
    /** How long an automatic summary waits for a voice message's file. */
    private const val VOICE_GRACE_MS = 15 * 60_000L

    /** Where WhatsApp (and WhatsApp Business) save voice messages, in
     *  weekly subfolders; readable with "All files access". */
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

    /** "🎤 Voice message (0:12)" / "🎤 הודעה קולית (0:12)". */
    private val VOICE_TEXT = Regex("""^[\s\u200E\u200F\u202A-\u202E\u2066-\u2069]*🎤""")
    private val DURATION = Regex("""\((\d+):(\d{2})\)""")

    private fun dir(context: Context) = File(context.filesDir, "chats").apply { mkdirs() }
    fun voiceDir(context: Context) = File(dir(context), "voice").apply { mkdirs() }
    fun mediaDir(context: Context) = File(dir(context), "media").apply { mkdirs() }
    private fun file(context: Context, name: String) = File(dir(context), URLEncoder.encode(name, "UTF-8") + ".json")

    @Synchronized
    fun load(context: Context, name: String): Chat? = read(file(context, name))

    @Synchronized
    fun all(context: Context): List<Chat> =
        dir(context).listFiles { f -> f.name.endsWith(".json") }?.mapNotNull(::read) ?: emptyList()

    private fun read(f: File): Chat? {
        if (!f.exists()) return null
        return try {
            Chat.fromJson(JSONObject(f.readText()))
        } catch (e: Exception) {
            Log.w(TAG, "unreadable chat ${URLDecoder.decode(f.name, "UTF-8")}", e)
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
    }

    @Synchronized
    fun update(context: Context, name: String, change: (Chat) -> Chat): Chat =
        change(load(context, name) ?: Chat(name)).also { write(context, it) }

    @Synchronized
    fun delete(context: Context, name: String) {
        load(context, name)?.let { Reminders.sync(context, name, it.tasks, emptyList()) }
        load(context, name)?.messages?.forEach { m ->
            m.voice?.file?.let { File(voiceDir(context), it).delete() }
            m.media?.file?.let { File(mediaDir(context), it).delete() }
        }
        file(context, name).delete()
    }

    /** Adds the messages not saved yet (a notification repeats the earlier
     *  unread ones each time); returns those. */
    fun add(context: Context, name: String, group: Boolean, messages: List<ChatMessage>): List<ChatMessage> {
        var added = emptyList<ChatMessage>()
        update(context, name) { chat ->
            val have = chat.messages.map { Triple(it.time, it.sender, it.text) }.toHashSet()
            added = messages.filter { Triple(it.time, it.sender, it.text) !in have }.distinctBy { Triple(it.time, it.sender, it.text) }
            if (added.isEmpty()) chat else chat.copy(group = group, messages = (chat.messages + added).sortedBy { it.time })
        }
        return added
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
        }
        return ChatMessage(time, sender, text, voice, media)
    }

    /** A picture or document shared into the app, for `name`'s chat
     *  (ShareActivity): read and summarized with their messages. */
    fun addShared(context: Context, name: String, kind: String, file: String, label: String?): ChatMessage {
        val m = ChatMessage(System.currentTimeMillis(), null, "📎 ${label ?: file}", media = MediaNote(kind, label, source = "shared", file = file))
        update(context, name) { chat -> chat.copy(messages = (chat.messages + m).sortedBy { it.time }) }
        return m
    }

    // Chats seen in notifications but not followed: names only, to offer them.

    fun seen(context: Context): List<String> =
        prefs(context).all.entries.sortedByDescending { it.value as? Long ?: 0 }.map { it.key }

    fun saw(context: Context, name: String, group: Boolean = false) {
        val p = prefs(context)
        val e = p.edit().putLong(name, System.currentTimeMillis())
        seen(context).drop(MAX_SEEN).forEach { e.remove(it) }
        e.apply()
        if (group) groups(context).edit().putBoolean(name, true).apply()
    }

    /** Whether `name` is a WhatsApp group (from its notifications). */
    fun isGroup(context: Context, name: String): Boolean =
        groups(context).getBoolean(name, false) || load(context, name)?.group == true

    private fun groups(context: Context) = context.getSharedPreferences("whatsapp_groups", Context.MODE_PRIVATE)

    private fun prefs(context: Context) = context.getSharedPreferences(SEEN, Context.MODE_PRIVATE)

    fun canReadVoiceFiles(): Boolean = Environment.isExternalStorageManager()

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
        if (!canReadVoiceFiles()) return 0
        val chats = all(context)
        val pending = chats.flatMap { c ->
            c.messages.filter { it.voice != null && it.voice.source == null && it.voice.error == null }.map { c.name to it }
        }.sortedBy { it.second.time }
        if (pending.isEmpty()) return 0
        val used = chats.flatMap { c -> c.messages.mapNotNull { it.voice?.source } }.toHashSet()
        val root = Environment.getExternalStorageDirectory()
        val files = VOICE_DIRS.flatMap { d ->
            File(root, d).walk().maxDepth(2).filter { it.isFile && it.name.endsWith(".opus") }.toList()
        }
        val lengths = HashMap<File, Int?>()
        fun length(f: File) = lengths.getOrPut(f) { durationSeconds(f) }
        val now = System.currentTimeMillis()
        var matched = 0
        for ((name, m) in pending) {
            val want = m.voice!!.seconds
            val f = files
                .filter { it.path !in used && it.lastModified() in (m.time - VOICE_EARLY_MS)..(m.time + VOICE_WAIT_MS) }
                .filter { f -> want == null || length(f)?.let { abs(it - want) <= 1 } != false }
                .minByOrNull { abs(it.lastModified() - m.time) }
            val voice = when {
                f != null -> try {
                    val copy = "${m.time}-${f.name}"
                    f.copyTo(File(voiceDir(context), copy), overwrite = true)
                    used += f.path
                    matched++
                    m.voice.copy(source = f.path, file = copy)
                } catch (e: Exception) {
                    Log.w(TAG, "couldn't copy ${f.path}", e)
                    continue
                }
                now - m.time > VOICE_WAIT_MS -> m.voice.copy(error = "WhatsApp's file for this voice message wasn't found.")
                else -> continue  // not downloaded yet
            }
            updateMessage(context, name, m) { it.copy(voice = voice) }
        }
        return matched
    }

    /** Whether a voice message, picture or document from `since` on may
     *  still get its file (WhatsApp is usually quick; this waits a little). */
    fun waitingForVoice(chat: Chat, since: Long): Boolean = chat.messages.any { m ->
        m.time >= since && System.currentTimeMillis() - m.time < VOICE_GRACE_MS &&
            ((m.voice != null && m.voice.source == null && m.voice.error == null) ||
                (m.media != null && m.media.file == null && m.media.error == null))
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
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    /** Documents the app can read: PDFs (page by page) and pictures. */
    private val READABLE_DOCUMENTS = IMAGE_EXTENSIONS + "pdf"

    /**
     * Like [matchVoiceFiles], for pictures and documents: a document by its
     * name (from the notification), a picture by time — the received picture
     * WhatsApp saved closest to the message's time and not some other
     * message's. Pictures from chats that aren't followed land in the same
     * folder, so two arriving together could be swapped; the chat page shows
     * each picture, to see. Documents the app can't read (not a PDF or a
     * picture) are skipped. Returns how many were matched.
     */
    @Synchronized
    fun matchMediaFiles(context: Context): Int {
        if (!canReadVoiceFiles()) return 0
        val chats = all(context)
        val pending = chats.flatMap { c ->
            c.messages.filter { it.media != null && it.media.file == null && it.media.error == null }.map { c.name to it }
        }.sortedBy { it.second.time }
        if (pending.isEmpty()) return 0
        val used = chats.flatMap { c -> c.messages.mapNotNull { it.media?.source } }.toHashSet()
        val root = Environment.getExternalStorageDirectory()
        fun list(dirs: List<String>) = dirs.flatMap { d -> File(root, d).listFiles { f -> f.isFile }?.toList().orEmpty() }
        val images = list(IMAGE_DIRS).filter { it.extension.lowercase() in IMAGE_EXTENSIONS }
        val documents = list(DOCUMENT_DIRS)
        val now = System.currentTimeMillis()
        var matched = 0
        for ((name, m) in pending) {
            val media = m.media!!
            if (!media.isImage && media.name != null && media.name.substringAfterLast('.', "").lowercase() !in READABLE_DOCUMENTS) {
                updateMessage(context, name, m) { it.copy(media = media.copy(error = "Only PDFs and pictures are read.")) }
                continue
            }
            val window = (m.time - VOICE_EARLY_MS)..(m.time + VOICE_WAIT_MS)
            val f = (if (media.isImage) images else documents)
                .filter { it.path !in used && it.lastModified() in window }
                .filter { f ->
                    media.isImage || media.name == null ||
                        f.name == media.name || (f.nameWithoutExtension.startsWith(media.name.substringBeforeLast('.')) && f.extension == media.name.substringAfterLast('.'))
                }
                .minByOrNull { abs(it.lastModified() - m.time) }
            val note = when {
                f != null -> try {
                    val copy = "${m.time}-${f.name}"
                    f.copyTo(File(mediaDir(context), copy), overwrite = true)
                    used += f.path
                    matched++
                    media.copy(source = f.path, file = copy)
                } catch (e: Exception) {
                    Log.w(TAG, "couldn't copy ${f.path}", e)
                    continue
                }
                now - m.time > VOICE_WAIT_MS -> media.copy(
                    error = if (media.isImage) "WhatsApp's file for this picture wasn't found." else "WhatsApp's file wasn't found (download it in WhatsApp).",
                )
                else -> continue
            }
            updateMessage(context, name, m) { it.copy(media = note) }
        }
        return matched
    }

    private fun durationSeconds(f: File): Int? = try {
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
    fun summaryInput(chat: Chat, messages: List<ChatMessage>, hebrew: Boolean, about: String = ""): Pair<String, List<String>> {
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
        val header = if (hebrew) {
            "פרטי ההודעות: הודעות WhatsApp ${if (chat.group) "בקבוצה" else "עם"} ${chat.name}, מ-$from עד $to. היום $today. " +
                "נשמרו רק הודעות שהגיעו כהתראה, ולכן רוב התשובות שלי חסרות." +
                (if (who.isEmpty()) "" else "\nמי זה ${chat.name}: $who")
        } else {
            "Message details: WhatsApp messages ${if (chat.group) "in the group" else "with"} ${chat.name}, from $from to $to. Today is $today. " +
                "Only messages that arrived as notifications were saved, so most of my replies are missing." +
                (if (who.isEmpty()) "" else "\nWho ${chat.name} is: $who")
        }
        val me = if (hebrew) "אני" else "Me"
        val lines = mutableListOf<String>()
        var lastDay: java.time.LocalDate? = null
        for (m in messages) {
            val d = day(m.time)
            if (d != lastDay) lines += "--- ${d.format(dateFormat)} ---"
            lastDay = d
            val who = m.sender ?: me
            val media = m.media
            val (label, text) = when {
                media != null -> who to mediaLine(media, hebrew)
                m.voice == null -> who to m.text
                // Marked in the text, not the label: as "<name> (voice message):"
                // the model skipped what was asked in it (a payment due on
                // the 15th, every time), tried on sample chats with llama.cpp.
                m.voice.transcript != null ->
                    who to (if (hebrew) "[הודעה קולית] " else "[voice message] ") + m.voice.transcript
                else -> who to (if (hebrew) "[הודעה קולית שלא תומללה]" else "[voice message, not transcribed]")
            }
            pieces(annotateDates(text.replace('\n', ' '), d)).forEach { lines += "$label: $it" }
        }
        return header to lines
    }

    // Words like "tomorrow" or "יום שלישי" get their date after them, worked
    // out from the message's day: the model copies dates well but can't
    // count days (asked to, it put "by Tuesday", said on a Thursday, on
    // Saturday).
    /** A weekday followed by its date ("ביום שני, 26 באוקטובר", "Monday 26.10")
     *  already says which: leave it be. */
    private const val NO_DATE_AFTER = "(?!\\s*,?\\s*(?:ה-?|ב-?|the\\s+)?\\d)"
    private val HE_WEEKDAYS = listOf("ראשון", "שני", "שלישי", "רביעי", "חמישי", "שישי")  // Sunday…Friday
    private val DATE_WORDS: List<Pair<Regex, (LocalDate, MatchResult) -> LocalDate>> = listOf(
        Regex("""(?<!\p{L})[ובל]?מחרתיים(?!\p{L})""") to { d, _ -> d.plusDays(2) },
        Regex("""(?<!\p{L})[ובל]?מחר(?!\p{L})""") to { d, _ -> d.plusDays(1) },
        Regex("""(?<!\p{L})ו?היום(?!\p{L})""") to { d, _ -> d },
        Regex("""(?<!\p{L})[ובלמה]?יום\s+(ראשון|שני|שלישי|רביעי|חמישי|שישי)(?!\p{L})$NO_DATE_AFTER""") to { d, m ->
            next(d, DayOfWeek.SUNDAY.plus(HE_WEEKDAYS.indexOf(m.groupValues[1]).toLong()))
        },
        Regex("""(?<!\p{L})[ובלמה]?יום\s+([אבגדהו])['׳]$NO_DATE_AFTER""") to { d, m -> next(d, DayOfWeek.SUNDAY.plus("אבגדהו".indexOf(m.groupValues[1]).toLong())) },
        Regex("""(?<!\p{L})[ובלמה]?שבת(?!\p{L})$NO_DATE_AFTER""") to { d, _ -> next(d, DayOfWeek.SATURDAY) },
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

    private fun sunday(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
    private fun monday(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** The first `day` after `from` (a weekday named on that day means next week's). */
    private fun next(from: LocalDate, day: DayOfWeek): LocalDate = from.with(TemporalAdjusters.next(day))

    /** `text` (written on `day`) with " [YYYY-MM-DD]" after each date word. */
    fun annotateDates(text: String, day: LocalDate): String {
        val found = DATE_WORDS.flatMap { (re, date) -> re.findAll(text).map { it.range to date(day, it) } }
            .sortedWith(compareBy({ it.first.first }, { -it.first.last }))
        var end = -1
        val kept = found.filter { (r, _) -> (r.first > end).also { if (it) end = r.last } }
        val out = StringBuilder(text)
        for ((r, d) in kept.asReversed()) out.insert(r.last + 1, " [$d]")
        return out.toString()
    }

    /** A picture or document as the model sees it: marked, with its text. */
    private fun mediaLine(d: MediaNote, hebrew: Boolean): String {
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
    /** A date (and time) in a reminder line, with what led up to it: "| 2026-10-16 10:00",
     *  "עד 2026-10-16", "[2026-10-16]", "by 2026-10-16". The last one is when it's due. */
    private val DUE = Regex("""\s*(?:\||(?<!\p{L})(?:עד|ב-?|ביום|by|on|before))?\s*[\[(]?(\d{4}-\d{2}-\d{2})(?:[ T](\d{1,2}:\d{2}))?[\])]?""")
    /** An empty "| when": "| אין", "| None", "| -". */
    private val NO_DUE = Regex("""\s*\|\s*(?:אין|none|n/a|-|—)?\s*$""", RegexOption.IGNORE_CASE)
    /** A day without a time: remind at this hour. */
    const val DEFAULT_HOUR = 9

    /** Splits the model's reply into the summary and its reminders ("- who:
     *  what | when" lines under **תזכורות:** / **Reminders:**). */
    fun parseTasks(reply: String, zone: ZoneId = ZoneId.systemDefault()): Pair<String, List<ParsedTask>> {
        val lines = reply.lines()
        fun heading(l: String, names: List<String>) = l.trimStart('*', ' ', '#').let { t -> names.any { t.startsWith(it, ignoreCase = true) } }
        val starts = lines.indices.filter { heading(lines[it], HEADINGS) || heading(lines[it], EVENT_HEADINGS) }
        // The dates annotateDates added are for the model, not the reader.
        val annotation = Regex(""" ?[\[(]\d{4}-\d{2}-\d{2}[\])]""")
        if (starts.isEmpty()) return reply.replace(annotation, "").trim() to emptyList()
        val summary = lines.take(starts.first()).joinToString("\n").replace(annotation, "").trim()
        val tasks = starts.flatMap { start ->
            val event = heading(lines[start], EVENT_HEADINGS)
            val first = lines[start].substringAfter(":", "").trim().trim('*').trim()
            val body = listOf(first) + lines.drop(start + 1).takeWhile { !it.trimStart().startsWith("**") }
            body.map { it.trim().trimStart('-', '*', '•', ' ').replace(Regex("""^\d+[.)]\s*"""), "").replace("**", "").trim() }
                .filter { it.isNotEmpty() && !isNone(it) }
                .map { raw ->
                    // "what | when (any note)": the date from "when", else from "what".
                    val what = raw.substringBefore("|")
                    val m = DUE.findAll(raw.substringAfter("|", "")).lastOrNull() ?: DUE.findAll(what).lastOrNull()
                    val due = m?.let { due(it.groupValues[1], it.groupValues[2], zone) }
                    val timed = m != null && m.groupValues[2].isNotEmpty()
                    val line = what.replace(DUE, "").replace(NO_DUE, "").trim().trimEnd('|', ' ', ',', '.')
                    val who = line.substringBefore(":", "").trim()
                    when {
                        event -> ParsedTask("", line, due, timed, event = true)
                        who.isNotEmpty() && who.length <= 30 -> ParsedTask(who, line.substringAfter(":").trim(), due, timed)
                        else -> ParsedTask("", line, due, timed)
                    }
                }
                .filter { it.what.isNotEmpty() && !isNone(it.what) }
        }
        return summary to tasks
    }

    /** "Nothing", however the model wrote it: the prompt says `אם אין — "אין"`,
     *  and it was copied with the quotes; also "אין תזכורות", "None.", "(אין)". */
    private val NONE = Regex("""^(?:אין|לא|none|no|n/?a)(?:\s+(?:תזכורות|משימות|אירועים|reminders|tasks|events))?$""", RegexOption.IGNORE_CASE)

    fun isNone(text: String): Boolean = text.isBlank() || NONE.matches(text.replace(Regex("""[^\p{L}\s/]"""), "").trim())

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

    private fun due(date: String, time: String, zone: ZoneId): Long? = runCatching {
        val d = java.time.LocalDate.parse(date)
        val t = if (time.isEmpty()) java.time.LocalTime.of(DEFAULT_HOUR, 0)
        else java.time.LocalTime.parse(time.padStart(5, '0'))
        d.atTime(t).atZone(zone).toInstant().toEpochMilli()
    }.getOrNull()

    /** Adds a summary and its tasks. Earlier tasks from the messages it
     *  covers are replaced, except ones already ticked off; the rest stay
     *  until ticked off or removed. */
    fun saveSummary(context: Context, name: String, summary: ChatSummary, tasks: List<ParsedTask>) {
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(
                summaries = (chat.summaries + summary).takeLast(MAX_SUMMARIES),
                tasks = merge(chat.tasks, tasks, "", summary.from, summary.to),
            )
        }.tasks
        Reminders.sync(context, name, before, after)
    }

    /** A call's reminders, kept with the contact's (by `name`): they replace
     *  the open ones from an earlier summary of the same call. */
    fun saveCallReminders(context: Context, name: String, recording: Recording, tasks: List<ParsedTask>) {
        val from = recording.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(tasks = merge(chat.tasks, tasks, callSource(recording), from, from + recording.durationMs))
        }.tasks
        Reminders.sync(context, name, before, after)
    }

    fun callSource(recording: Recording) = "call:${recording.fileName}"

    /** `tasks` (from `source`, covering `from`…`to`) added to `old`: open
     *  reminders the new ones replace go; ticked-off ones, and ones from
     *  elsewhere, stay. */
    private fun merge(old: List<ChatTask>, tasks: List<ParsedTask>, source: String, from: Long, to: Long): List<ChatTask> {
        fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val kept = old.filter { it.done || it.source != source || (source.isEmpty() && (it.from < from || it.to > to)) }
        val ids = System.currentTimeMillis() * 100
        val new = tasks.filter { t -> kept.none { key(it.what) == key(t.what) } }
            .distinctBy { key(it.what) }
            .mapIndexed { i, t ->
                if (t.event && t.due != null) {
                    ChatTask("", t.what, from, to, due = eventReminder(t.due, t.timed), id = ids + i, source = source, at = t.due, timed = t.timed)
                } else {
                    ChatTask(t.who, t.what, from, to, due = t.due, id = ids + i, source = source)
                }
            }
        return kept + new
    }

    /** Ticks a reminder off (`done`), back on, or removes it (null). */
    fun setTask(context: Context, name: String, task: ChatTask, done: Boolean?) {
        var before = emptyList<ChatTask>()
        val after = update(context, name) { chat ->
            before = chat.tasks
            chat.copy(tasks = chat.tasks.mapNotNull { if (it.id == task.id) done?.let { d -> it.copy(done = d) } else it })
        }.tasks
        Reminders.sync(context, name, before, after)
    }
}
