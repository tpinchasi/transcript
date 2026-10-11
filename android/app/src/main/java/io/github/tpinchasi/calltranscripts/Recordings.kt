package io.github.tpinchasi.calltranscripts

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class Recording(
    val id: Long,
    val uri: Uri,
    val fileName: String,
    val durationMs: Long,
    val addedSec: Long,
) {
    val title: String get() = parsed?.first ?: fileName.substringBeforeLast('.').replace('_', ' ')
    /** Call time from the file name, else when the file was added. */
    val time: LocalDateTime
        get() = parsed?.second ?: LocalDateTime.ofEpochSecond(addedSec, 0, java.time.OffsetDateTime.now().offset)

    /** Who the call was with, from the file name: the contact's name, or the
     *  number if they're not a contact. Null if the name isn't Samsung's. */
    val contact: String?
        get() = parsed?.first
            ?.filterNot { it in "\u200E\u200F\u202A\u202B\u202C\u202D\u202E" }  // direction marks around numbers
            ?.removePrefix("שיחה ")?.removePrefix("Call ")?.trim()
            ?.takeIf { it.isNotEmpty() }

    // Samsung names call recordings "<contact>_YYMMDD_HHMMSS.m4a" (with
    // "שיחה " / "Call " in front of the contact on some versions).
    private val parsed: Pair<String, LocalDateTime>? by lazy {
        val m = Regex("""^(.+?)_(\d{6}_\d{6})(?:_\d+)?\.\w+$""").find(fileName) ?: return@lazy null
        val time = runCatching {
            LocalDateTime.parse(m.groupValues[2], DateTimeFormatter.ofPattern("yyMMdd_HHmmss"))
        }.getOrNull() ?: return@lazy null
        m.groupValues[1].replace('_', ' ') to time
    }
}

object Recordings {
    /** Where Samsung's Phone app saves call recordings: Recordings/Call/ on
     *  One UI 4+, Call/ on older versions. */
    private val FOLDERS = listOf("Recordings/Call/", "Call/")

    fun list(context: Context): List<Recording> {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
        )
        val selection = FOLDERS.joinToString(" OR ") { "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?" }
        val args = FOLDERS.map { "$it%" }.toTypedArray()
        val out = mutableListOf<Recording>()
        context.contentResolver.query(
            collection, projection, selection, args, "${MediaStore.Audio.Media.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += Recording(id, ContentUris.withAppendedId(collection, id), c.getString(1), c.getLong(2), c.getLong(3))
            }
        }
        return out
    }

    fun get(context: Context, id: Long): Recording? = list(context).firstOrNull { it.id == id }
}
