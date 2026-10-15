package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.time.ZoneId
import java.util.zip.ZipInputStream

/**
 * A chat exported from WhatsApp and shared into the app (WhatsAppExport):
 * its text file, alone or in a .zip, and its media files (voice messages,
 * pictures, PDFs) if the user chose "include media". Read into the app's
 * cache; then the messages from the period the user picks go into the
 * person's chat, as if they had come one by one, and are summarized
 * (CatchUp.summarize).
 */
object ChatImport {
    private const val TAG = "ChatImport"
    /** "<Media omitted>", "<המדיה לא נכללה>". */
    private val OMITTED = Regex("""^<[^<>]*(?:omitted|הושמט|לא נכלל)[^<>]*>$""", RegexOption.IGNORE_CASE)

    data class Export(
        /** The chat's name, as WhatsApp calls it (the contact's name, or the group's); null if it couldn't tell. */
        val name: String?,
        val lines: List<WhatsAppExport.Line>,
        /** The media that came with it, by file name. */
        val files: Map<String, File>,
    ) {
        /** Who wrote in it (not WhatsApp's own lines). */
        val senders: Set<String> get() = lines.mapNotNull { it.sender }.toSet()
        val group: Boolean get() = senders.size > 2
        fun time(l: WhatsAppExport.Line) = l.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val first: Long? get() = lines.firstOrNull()?.let(::time)
    }

    private fun dir(context: Context) = File(context.cacheDir, "import")

    fun isShare(intent: Intent?): Boolean = intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE

    @Suppress("DEPRECATION")
    private fun streams(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND_MULTIPLE ->
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_STREAM),
        )
    }

    private fun displayName(context: Context, uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

    /** A file name safe to save under (no folders). */
    private fun safe(name: String) = name.substringAfterLast('/').substringAfterLast('\\').filter { it !in "\u0000:*?\"<>|" }.ifEmpty { "file" }

    /** Reads a share: null if it isn't a WhatsApp chat. Slow (copies the media): off the main thread. */
    fun read(context: Context, intent: Intent): Export? {
        val out = dir(context).apply { deleteRecursively(); mkdirs() }
        var text: String? = null
        var label: String? = null
        val files = HashMap<String, File>()
        fun keep(name: String, input: java.io.InputStream) {
            val n = safe(name)
            if (WhatsAppExport.kindOf(n) == null) return
            val f = File(out, n)
            f.outputStream().use { input.copyTo(it) }
            files[n] = f
        }
        try {
            for (uri in streams(intent)) {
                val name = displayName(context, uri)
                val input = context.contentResolver.openInputStream(uri) ?: continue
                input.use { s ->
                    when {
                        name.endsWith(".zip", ignoreCase = true) -> ZipInputStream(s).use { zip ->
                            label = label ?: name
                            while (true) {
                                val e = zip.nextEntry ?: break
                                if (e.isDirectory) continue
                                if (e.name.endsWith(".txt", ignoreCase = true) && text == null) text = zip.readBytes().toString(Charsets.UTF_8)
                                else keep(e.name, zip)
                            }
                        }
                        name.endsWith(".txt", ignoreCase = true) -> {
                            text = s.readBytes().toString(Charsets.UTF_8)
                            label = label ?: name
                        }
                        else -> keep(name, s)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "couldn't read the shared files", e)
        }
        // Shared as text, not a file (some versions, without media).
        if (text == null) text = intent.getStringExtra(Intent.EXTRA_TEXT)
        val lines = text?.let(WhatsAppExport::parse).orEmpty()
        if (lines.none { it.sender != null }) return null
        val name = WhatsAppExport.chatName(intent.getStringExtra(Intent.EXTRA_SUBJECT)) ?: WhatsAppExport.chatName(label)
        return Export(name, lines, files)
    }

    /** How many messages there are from `since` on. */
    fun count(export: Export, since: Long): Int = export.lines.count { it.sender != null && export.time(it) >= since }

    /**
     * Saves the export's messages from `since` into `person`'s chat (`person`
     * is followed if they aren't yet), and starts summarizing them. In a
     * one-on-one chat, the lines that aren't the other person's are the
     * user's; in a group, the ones under the user's own name. Returns how
     * many messages were new.
     */
    fun save(context: Context, export: Export, person: String, since: Long): Int {
        val settings = Settings.load(context)
        if (settings.contactFor(person) == null) Settings.update(context) { it.withContact(person, true) }
        val owner = MyVoice.load(context).name.trim()
        val them = export.name?.takeIf { it in export.senders } ?: person.takeIf { it in export.senders }
        val messages = export.lines.filter { it.sender != null && export.time(it) >= since }.map { l ->
            val time = export.time(l)
            val sender = when {
                export.group -> l.sender!!.takeUnless { owner.isNotEmpty() && it == owner }
                them != null -> l.sender!!.takeIf { it == them }?.let { person }
                else -> l.sender!!.takeUnless { owner.isNotEmpty() && it == owner }
            }
            val file = l.attachment?.let { export.files[safe(it)] }
            val kind = l.attachment?.let(WhatsAppExport::kindOf)
            when {
                file != null && kind == "voice" -> {
                    val copy = "$time-${file.name}"
                    file.copyTo(File(Chats.voiceDir(context), copy), overwrite = true)
                    ChatMessage(time, sender, "🎤 הודעה קולית", VoiceNote(null, source = "export", file = copy), history = true)
                }
                file != null && kind != null -> {
                    val copy = "$time-${file.name}"
                    file.copyTo(File(Chats.mediaDir(context), copy), overwrite = true)
                    val caption = l.text.ifEmpty { null }
                    ChatMessage(
                        time, sender, (if (kind == "image") "📷 " else "📄 ") + (caption ?: file.name),
                        media = MediaNote(kind, if (kind == "image") caption else file.name, source = "export", file = copy), history = true,
                    )
                }
                // "<Media omitted>": exported without media.
                OMITTED.matches(l.text) -> ChatMessage(time, sender, "📎 קובץ שלא נכלל בייצוא", history = true)
                else -> ChatMessage(time, sender, listOfNotNull(l.attachment, l.text.ifEmpty { null }).joinToString("\n"), history = true)
            }
        }
        val added = Chats.addHistory(context, person, export.group, messages)
        dir(context).deleteRecursively()
        if (added.isNotEmpty()) CatchUp.summarize(context, person, since, background = true)
        Jobs.changes.value++
        return added.size
    }

    /** The user let it go: the copies in the cache too. */
    fun discard(context: Context) {
        dir(context).deleteRecursively()
    }
}
