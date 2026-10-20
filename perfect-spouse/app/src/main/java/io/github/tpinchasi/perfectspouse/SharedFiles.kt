package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import java.io.File

/**
 * Pictures, PDFs, Word, Excel and PowerPoint files, a link or some text,
 * shared into the app from any app — an attachment in Gmail, a file in Drive
 * or Files, a copy of a Google doc sent as a PDF, a link from the browser:
 * kept in the chat of the person or group the user says it's about, read
 * (ImageReader, Documents, Links), and summarized with their messages, so a
 * school's schedule becomes reminders. Kept as theirs: what the user sends
 * is only background to a summary (Summarizer.MINE_SENT_HE). (18.10.2026)
 */
object SharedFiles {
    data class Item(
        /** The file's name, or the text's first words. */
        val name: String,
        /** "image", "document" or "text" (a link, or text); null: not one the app reads. */
        val kind: String?,
        val uri: Uri? = null,
        val text: String? = null,
    )

    private val TYPES = listOf(
        "image/", "application/pdf",
        "application/vnd.openxmlformats-officedocument.", "text/csv", "text/comma-separated-values",
    )

    /** A file shared that's surely not a WhatsApp chat or a call: a picture, a PDF, an Office file. */
    fun isFiles(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_SEND && TYPES.any { intent.type?.startsWith(it) == true }

    /** What's in a share. Asks the files' names: off the main thread. */
    fun items(context: Context, intent: Intent): List<Item> {
        val files = ChatImport.streams(intent).map { uri ->
            var name = ChatImport.displayName(context, uri)
            // A name without its extension ("IMG_2041"): the type's.
            if (!name.contains('.')) {
                context.contentResolver.getType(uri)?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }?.let { name += ".$it" }
            }
            val kind = when {
                Chats.isPicture(name) -> "image"
                Chats.canRead(name) -> "document"
                else -> null
            }
            Item(name, kind, uri)
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() && files.isEmpty() }
        return files + listOfNotNull(text?.let { Item(it.lineSequence().first().take(60), "text", text = it) })
    }

    /**
     * Keeps `items` (the ones the app reads) in `person`'s chat, as theirs
     * (they're followed, if they aren't yet), and starts reading and
     * summarizing them. Returns how many were kept. Copies the files: off
     * the main thread.
     */
    fun save(context: Context, person: String, items: List<Item>): Int {
        if (Settings.load(context).contactFor(person) == null) Settings.update(context) { it.withContact(person, true) }
        val now = System.currentTimeMillis()
        val messages = items.filter { it.kind != null }.mapIndexedNotNull { i, item ->
            val time = now + i
            if (item.kind == "text") return@mapIndexedNotNull ChatMessage(time, person, item.text!!)
            val copy = "$time-" + item.name.substringAfterLast('/').filter { it !in "\u0000:*?\"<>|\\" }
            val saved = runCatching {
                context.contentResolver.openInputStream(item.uri!!)?.use { input ->
                    File(Chats.mediaDir(context), copy).outputStream().use { input.copyTo(it) }
                }
            }.getOrNull() ?: return@mapIndexedNotNull null
            if (saved <= 0) return@mapIndexedNotNull null
            // A picture's `name` is its caption: it has none.
            ChatMessage(time, person, "📎 ${item.name}", media = MediaNote(item.kind!!, item.name.takeIf { item.kind == "document" }, source = "shared", file = copy))
        }
        if (messages.isEmpty()) return 0
        Chats.addShared(context, person, messages)
        CatchUp.summarize(context, person, now, background = false)
        Jobs.changes.value++
        return messages.size
    }
}
