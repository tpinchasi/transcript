package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File

/**
 * The files WhatsApp saves (voice messages, pictures, videos, documents), for
 * matching to the messages read from its notifications (Chats.matchVoiceFiles,
 * matchMediaFiles). Read with "All files access"; in the Google Play version,
 * which may not ask for that (PLAY.md), through WhatsApp's media folder, picked
 * once with Android's folder picker ([pickIntent], [picked]).
 */
object WhatsAppFolder {
    private const val AUTHORITY = "com.android.externalstorage.documents"
    /** Where WhatsApp keeps its media: the picker opens here. */
    private const val MEDIA = "Android/media/com.whatsapp/WhatsApp/Media"
    private const val PREFS = "whatsapp_folder"

    /** One saved file: `id` tells it apart (its path, or its document's id). */
    class Saved(val id: String, val name: String, val modified: Long, private val file: File?, private val uri: Uri?) {
        val extension: String get() = name.substringAfterLast('.', "")
        val nameWithoutExtension: String get() = name.substringBeforeLast('.')

        /** Its length, for a voice message or a video. */
        fun seconds(context: Context): Int? = try {
            MediaMetadataRetriever().use { r ->
                if (file != null) r.setDataSource(file.path) else r.setDataSource(context, uri)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { ((it + 500) / 1000).toInt() }
            }
        } catch (e: Exception) {
            null
        }

        fun copyTo(context: Context, dest: File) {
            if (file != null) {
                file.copyTo(dest, overwrite = true)
                return
            }
            context.contentResolver.openInputStream(uri!!)!!.use { input -> dest.outputStream().use { input.copyTo(it) } }
        }
    }

    /** Whether WhatsApp's files can be read. */
    fun canRead(context: Context): Boolean = if (BuildConfig.PLAY) tree(context) != null else Environment.isExternalStorageManager()

    /** Android's folder picker, open at WhatsApp's media folder. */
    fun pickIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(AUTHORITY, "primary:$MEDIA"))

    /** The folder the user picked: kept (for good) if WhatsApp's media is in it. */
    fun picked(context: Context, uri: Uri?): Boolean {
        if (uri == null || uri.authority != AUTHORITY) return false
        val root = DocumentsContract.getTreeDocumentId(uri)
        if (!"primary:$MEDIA".startsWith(root.trimEnd('/') + "/") && "primary:$MEDIA" != root) return false
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("tree", uri.toString()).apply()
        return true
    }

    /** "לבטל" (Settings): the folder given back; picked again with "לאפשר". */
    fun release(context: Context) {
        val uri = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tree", null)?.let(Uri::parse)
        if (uri != null) runCatching { context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("tree").apply()
    }

    /** The picked folder, while the app may still read it. */
    private fun tree(context: Context): Uri? {
        val uri = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tree", null)?.let(Uri::parse) ?: return null
        return uri.takeIf { context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } }
    }

    /** The files in `dir` (relative to the phone's storage, as
     *  "Android/media/com.whatsapp/…"), and in its folders `depth` - 1 deep. */
    fun list(context: Context, dir: String, depth: Int = 1): List<Saved> {
        if (!BuildConfig.PLAY) {
            return File(Environment.getExternalStorageDirectory(), dir).walk().maxDepth(depth)
                .filter { it.isFile }.map { Saved(it.path, it.name, it.lastModified(), it, null) }.toList()
        }
        val tree = tree(context) ?: return emptyList()
        val root = DocumentsContract.getTreeDocumentId(tree)
        val id = "primary:$dir"
        if (!id.startsWith(root.trimEnd('/') + "/") && id != root) return emptyList()
        return children(context, tree, id, depth)
    }

    private fun children(context: Context, tree: Uri, id: String, depth: Int): List<Saved> {
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val out = mutableListOf<Saved>()
        val folders = mutableListOf<String>()
        try {
            context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val child = c.getString(0)
                    if (c.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR) folders += child
                    else out += Saved(child, c.getString(1), c.getLong(2), null, DocumentsContract.buildDocumentUriUsingTree(tree, child))
                }
            }
        } catch (e: Exception) {
            return out  // not there (WhatsApp Business isn't installed), or not readable
        }
        if (depth > 1) folders.forEach { out += children(context, tree, it, depth - 1) }
        return out
    }
}
