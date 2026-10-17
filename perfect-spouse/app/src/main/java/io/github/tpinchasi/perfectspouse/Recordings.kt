package io.github.tpinchasi.perfectspouse

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.zip.CRC32

data class Recording(
    val id: Long,
    val uri: Uri,
    val fileName: String,
    val durationMs: Long,
    val addedSec: Long,
    /** The call it was, for a recording whose file name doesn't say (PhoneCalls). */
    val call: PhoneCalls.Call? = null,
) {
    /** Who the call was with: the contact's name, or the number if they're
     *  not a contact; from the file name (CallName), else from the call it
     *  was matched to. Null if neither says. */
    val contact: String?
        get() = (parsed?.who ?: parsed?.number ?: call?.who)?.takeIf { it.isNotEmpty() }

    val title: String get() = contact ?: CallName.base(fileName).replace('_', ' ')

    /** Call time from the file name, else from the call it was matched to, else when the file was added. */
    val time: LocalDateTime
        get() = parsed?.time
            ?: call?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.start), ZoneId.systemDefault()) }
            ?: LocalDateTime.ofEpochSecond(addedSec, 0, java.time.OffsetDateTime.now().offset)

    private val parsed: CallName.Parsed? by lazy { CallName.parse(fileName) }
}

/**
 * Who and when, from a call recording's file name, as each maker's Phone
 * app writes it (ROADMAP §9):
 *  - Samsung: "מיכל_241017_101500.m4a", with "Call " or "שיחה " in front
 *    on some versions;
 *  - OPPO, OnePlus, Realme: "מיכל-2410171015.mp3";
 *  - Huawei, Honor: "מיכל@0501234567_20241017101500.amr";
 *  - others (Xiaomi, vivo: names not confirmed): the name or the number,
 *    maybe a number in brackets, then the time, as 14 digits or with
 *    separators ("_20241017_101500", " 2024-10-17 10-15-00").
 * A name without a time ("Call recording 3", Asus since Android 13) says
 * nothing: which call it was is found from the phone's calls (PhoneCalls).
 */
object CallName {
    data class Parsed(val who: String?, val number: String?, val time: LocalDateTime)

    /** Direction marks around numbers. */
    private const val MARKS = "‎‏‪‫‬‭‮"
    private val SAMSUNG = Regex("""^(.+?)_(\d{6}_\d{6})(?:_\d+)?$""")
    /** A time at the end of the name (a copy's "_1" or " (1)" after it is
     *  dropped first), with its digits' format. */
    private val TIMES = listOf(
        Regex("""(?<!\d)(\d{4})-?(\d{2})-?(\d{2})[ _T-]?(\d{2})[-.:]?(\d{2})[-.:]?(\d{2})$""") to "uuuuMMddHHmmss",
        Regex("""(?<!\d)(\d{12})$""") to "uuMMddHHmmss",
        Regex("""(?<![\d+])(\d{10})$""") to "uuMMddHHmm",
    )
    private val COPY = Regex("""(?:[ _-]\(\d{1,3}\)|\(\d{1,3}\)|_\d{1,2})$""")
    private val PREFIX = Regex("""^(?:call\s*recording|call|record|הקלטת\s+שיחה|שיחה)(?:[\s_@-]+)""", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("""^\+?[\d\s\-()]{7,}$""")
    private val BRACKETS = Regex("""\s*\(([^()]*)\)\s*$""")

    fun base(fileName: String) = fileName.substringBeforeLast('.').filterNot { it in MARKS }.trim()

    fun parse(fileName: String, now: LocalDateTime = LocalDateTime.now()): Parsed? {
        val base = base(fileName)
        SAMSUNG.find(base)?.let { m ->
            time(m.groupValues[2].filter(Char::isDigit), "uuMMddHHmmss", now)?.let { return of(m.groupValues[1], it) }
        }
        for (name in listOf(base, base.replace(COPY, ""))) {
            for ((re, pattern) in TIMES) {
                val m = re.find(name) ?: continue
                val t = time(m.groupValues.drop(1).joinToString(""), pattern, now) ?: continue
                return of(name.substring(0, m.range.first), t)
            }
        }
        return null
    }

    /** A time from the last ten years, up to a day ahead (clocks differ):
     *  a phone number's digits mostly aren't one. */
    private fun time(digits: String, pattern: String, now: LocalDateTime): LocalDateTime? = runCatching {
        LocalDateTime.parse(digits, DateTimeFormatter.ofPattern(pattern).withResolverStyle(ResolverStyle.STRICT))
    }.getOrNull()?.takeIf { it.isAfter(now.minusYears(10)) && it.isBefore(now.plusDays(1)) }

    /** "מיכל", "Call מיכל", "מיכל@0501234567", "מיכל(0501234567)",
     *  "john smith (home)", "0501234567", "מיכל 0501234567". */
    private fun of(before: String, time: LocalDateTime): Parsed {
        var s = before.trim().trimEnd('_', '-', '@', ' ').replace(PREFIX, "").replace('_', ' ').trim()
        var number: String? = null
        BRACKETS.find(s)?.let { m ->
            if (NUMBER.matches(m.groupValues[1])) number = m.groupValues[1].trim()
            s = s.substring(0, m.range.first).trim()
        }
        if ('@' in s) {
            val after = s.substringAfterLast('@').trim()
            if (NUMBER.matches(after)) {
                number = after
                s = s.substringBeforeLast('@').trim()
            }
        }
        if (NUMBER.matches(s)) return Parsed(null, s.trim(), time)
        // "מיכל 0501234567": a number after the name.
        Regex("""^(.*\D)\s+(\+?\d[\d\-]{6,})$""").find(s)?.let { m ->
            number = number ?: m.groupValues[2]
            s = m.groupValues[1].trim()
        }
        return Parsed(s.takeIf { it.isNotEmpty() }, number, time)
    }
}

/** A call whose recording is gone (deleted in the Phone app), from its
 *  transcript: what the file name says, and the transcript's length. */
fun recordingFromName(fileName: String, durationMs: Long, savedAtMs: Long, call: PhoneCalls.Call? = null): Recording {
    val r = Recording(-1, android.net.Uri.EMPTY, fileName, durationMs, savedAtMs / 1000, call)
    val t = r.time.atZone(java.time.ZoneId.systemDefault()).toEpochSecond()
    return r.copy(addedSec = t)
}

object Recordings {
    /**
     * Where Phone apps save call recordings (ROADMAP §9): Samsung's
     * Recordings/Call/ (One UI 4+) and Call/ (older); OPPO's, OnePlus's and
     * Realme's (Music/)Recordings/Call Recordings/; Huawei's and Honor's
     * Sounds/CallRecord/; Xiaomi's MIUI/sound_recorder/call_rec/; vivo's
     * Record/Call/; Asus's Recordings/callrecordings/; older OnePlus's
     * Record/PhoneRecord/. Matched loosely (a folder with "call" and "rec"
     * in its path), as makers rename them between versions; never the
     * voice recorder's own ("Recordings/Voice Recorder/").
     */
    private val FOLDERS = listOf("Call/%", "%rec%call%", "%call%rec%", "%PhoneRecord%")

    fun list(context: Context): List<Recording> {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
        )
        val selection = FOLDERS.joinToString(" OR ") { "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?" }
        val args = FOLDERS.toTypedArray()
        val out = mutableListOf<Recording>()
        context.contentResolver.query(
            collection, projection, selection, args, "${MediaStore.Audio.Media.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                val r = Recording(id, ContentUris.withAppendedId(collection, id), name, c.getLong(2), c.getLong(3))
                // A name that doesn't say who or when: the call it was.
                out += if (CallName.parse(name) == null) r.copy(call = PhoneCalls.forRecording(context, name, r.addedSec * 1000, r.durationMs)) else r
            }
        }
        return (out + SharedCalls.list(context)).sortedByDescending { it.addedSec }
    }

    fun get(context: Context, id: Long): Recording? = list(context).firstOrNull { it.id == id }

    /** The call by its file name: its recording, or what its transcript says if the recording is gone. */
    fun byName(context: Context, fileName: String): Recording? =
        runCatching { list(context) }.getOrDefault(emptyList()).firstOrNull { it.fileName == fileName }
            ?: Store.load(context, fileName)?.let { t ->
                recordingFromName(fileName, (t.duration * 1000).toLong(), Store.savedAt(context, fileName), PhoneCalls.matched(context, fileName))
            }
}

/**
 * Call recordings shared into the app by hand (SharedCallSheet): from
 * Google's Phone app (its Share, on a recording), which keeps them where no
 * other app can read them (Recorders.Kind.GOOGLE), or from anywhere else.
 * Kept in the app's own files, named the way Samsung's are
 * ("<who>_yyMMdd_HHmmss"), so everything else treats them as any other.
 */
object SharedCalls {
    /** Above any id Android's audio library gives. */
    private const val ID_BASE = 1L shl 40
    private const val PREFS = "sharedCalls"

    private fun dir(context: Context) = File(context.filesDir, "calls")
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(context: Context): List<Recording> {
        val lengths = prefs(context)
        return dir(context).listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.map { f ->
            Recording(idOf(f.name), Uri.fromFile(f), f.name, lengths.getLong(f.name, 0), f.lastModified() / 1000)
        }.orEmpty()
    }

    /** A single audio file shared into the app. */
    fun isShare(intent: android.content.Intent?): Boolean =
        intent?.action == android.content.Intent.ACTION_SEND && intent.type?.startsWith("audio/") == true

    fun idOf(name: String): Long = ID_BASE + CRC32().apply { update(name.toByteArray()) }.value

    /** A share being looked at: copied in, not yet kept. */
    data class Received(val file: File, val name: String, val durationMs: Long)

    /** Copies a shared recording in; null if it can't be read as audio. Slow: off the main thread. */
    fun receive(context: Context, uri: Uri, name: String): Received? {
        val tmp = File(dir(context).apply { mkdirs() }, ".shared")
        val r = runCatching {
            context.contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            val ms = android.media.MediaMetadataRetriever().run {
                try {
                    setDataSource(tmp.path)
                    extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                } finally {
                    release()
                }
            }
            ms?.let { Received(tmp, name, it) }
        }.getOrNull()
        if (r == null) tmp.delete()
        return r
    }

    /** Keeps it as the call with `who` at `time`; returns it, to be summarized. */
    fun keep(context: Context, received: Received, who: String, time: LocalDateTime): Recording {
        val ext = received.name.substringAfterLast('.', "m4a").lowercase().takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) } ?: "m4a"
        val safe = who.filter { it !in "/\\:*?\"<>|\u0000" }.trim().ifEmpty { "שיחה" }
        var name = "${safe}_${time.format(DateTimeFormatter.ofPattern("yyMMdd_HHmmss"))}.$ext"
        var n = 1
        while (File(dir(context), name).exists()) name = "${safe}_${time.format(DateTimeFormatter.ofPattern("yyMMdd_HHmmss"))}_${n++}.$ext"
        val f = File(dir(context), name)
        received.file.renameTo(f)
        prefs(context).edit().putLong(name, received.durationMs).apply()
        return Recording(idOf(name), Uri.fromFile(f), name, received.durationMs, f.lastModified() / 1000)
    }

    fun discard(received: Received) = received.file.delete()
}
