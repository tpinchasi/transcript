package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * Links to Google Docs, Sheets and Slides, and to files on Google Drive, in
 * messages ("טבלת התורות לנשק וסע: docs.google.com/spreadsheets/…"): opened,
 * if anyone with the link may open them, and read like a document sent — a
 * sheet by Documents (every tab, its dates as dates), a doc or slides as
 * their text, a Drive file by what it is (a PDF or a picture by ImageReader).
 * Google sends the document as a file (its "export") without signing in:
 * nothing of the user's leaves the phone, only the request for that
 * document. One shared only with people by name would need their Google
 * account: it's said so, with how to share it into the app instead (a copy,
 * as a PDF). Settings.openLinks turns it off. (18.10.2026)
 */
object Links {
    private const val TAG = "Links"
    /** MediaNote.kind of a link's note (its `source` is the link). */
    const val KIND = "link"
    private const val MAX_BYTES = 20L * 1024 * 1024

    enum class Type(val label: String) { DOC("מסמך"), SHEET("גיליון"), SLIDES("מצגת"), FILE("קובץ") }

    const val PRIVATE = "המסמך פתוח רק למי ששותף איתו, אז לא פתחנו אותו. אפשר לשלוח ממנו עותק לאפליקציה (״שיתוף וייצוא״ ← ״שליחת עותק״)."
    const val NOT_FOUND = "המסמך לא נמצא — אולי נמחק"
    const val OFFLINE = "לא הצלחנו לפתוח את הקישור (אין אינטרנט?). ״לסכם מחדש״ ינסה שוב."

    private val DOCS = Regex("""https?://docs\.google\.com/(document|spreadsheets|presentation)/(?:u/\d+/)?d/(e/)?([A-Za-z0-9_-]{20,})\S*""")
    private val DRIVE = Regex("""https?://drive\.google\.com/(?:file/(?:u/\d+/)?d/([A-Za-z0-9_-]{20,})|(?:open|uc)\?(?:\S*?&)?id=([A-Za-z0-9_-]{20,}))\S*""")

    /** The first Google document or Drive file linked in `text`. */
    fun find(text: String): String? =
        listOfNotNull(DOCS.find(text), DRIVE.find(text)).minByOrNull { it.range.first }?.value?.trimEnd('.', ',', ')', '!', '?', '״', '"', '\'')

    fun type(url: String): Type? = DOCS.find(url)?.let {
        when (it.groupValues[1]) {
            "spreadsheets" -> Type.SHEET
            "document" -> Type.DOC
            else -> Type.SLIDES
        }
    } ?: DRIVE.find(url)?.let { Type.FILE }

    /** Where Google sends `url`'s document as a file: a sheet as Excel (all its tabs), a doc or slides as text. */
    internal fun export(url: String): String? {
        DOCS.find(url)?.let { m ->
            val (what, published, id) = m.destructured
            return when {
                // Published to the web ("/d/e/…"): only a sheet's has a file to fetch.
                published.isNotEmpty() -> if (what == "spreadsheets") "https://docs.google.com/spreadsheets/d/e/$id/pub?output=xlsx" else null
                what == "spreadsheets" -> "https://docs.google.com/spreadsheets/d/$id/export?format=xlsx"
                what == "document" -> "https://docs.google.com/document/d/$id/export?format=txt"
                else -> "https://docs.google.com/presentation/d/$id/export/txt"
            }
        }
        DRIVE.find(url)?.let { m ->
            val id = m.groupValues[1].ifEmpty { m.groupValues[2] }
            return "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
        }
        return null
    }

    /** Why a document couldn't be opened, in the user's words. */
    class NotOpened(message: String) : IOException(message)

    /**
     * Opens `url` (a message's, at `time`): a note (kind KIND) with the
     * document's name and text; or, a Drive PDF or picture, its file in
     * Chats.mediaDir, read after (TranscribeService.readMedia); or why it
     * couldn't be opened. Over the network: off the main thread.
     */
    fun open(context: Context, time: Long, url: String): MediaNote {
        val note = MediaNote(KIND, null, source = url)
        val type = type(url)
        val export = export(url) ?: return note.copy(error = "אי אפשר לפתוח קישור כזה")
        val tmp = File(context.cacheDir, "link-$time")
        return try {
            val fileName = download(export, tmp)
            val title = fileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            when (type) {
                Type.SHEET -> signUps(context, tmp).let { (free, mine) ->
                    note.copy(name = title, text = Documents.read(tmp, "sheet.xlsx"), free = free, mine = mine)
                }
                Type.DOC, Type.SLIDES -> note.copy(name = title, text = Documents.read(tmp, "doc.txt"))
                else -> {
                    val name = fileName ?: "file"
                    when {
                        Documents.canRead(name) -> note.copy(name = name, text = Documents.read(tmp, name))
                        Chats.canRead(name) -> {
                            val copy = "$time-" + name.substringAfterLast('/').filter { it !in "\u0000:*?\"<>|\\" }
                            tmp.copyTo(File(Chats.mediaDir(context), copy), overwrite = true)
                            note.copy(name = name, file = copy)
                        }
                        else -> note.copy(name = name, error = Chats.UNSUPPORTED)
                    }
                }
            }
        } catch (e: NotOpened) {
            note.copy(error = e.message)
        } catch (e: IOException) {
            Log.w(TAG, "couldn't open a link: ${e.message}")
            note.copy(error = OFFLINE)
        } catch (e: Exception) {
            Log.w(TAG, "couldn't read a linked document", e)
            note.copy(error = Chats.UNREADABLE)
        } finally {
            tmp.delete()
        }
    }

    /** A linked sheet's free rows to sign up in (SignUps), and what the
     *  user's family is down for in it already (shown; the offer is hidden
     *  then, and the messages page's button signs up for more). */
    private fun signUps(context: Context, xlsx: File): Pair<Int, String?> = runCatching {
        signUps(context, Documents.grids(xlsx))
    }.getOrDefault(0 to null)

    private fun signUps(context: Context, grids: List<Documents.Grid>): Pair<Int, String?> {
        val found = SignUps.find(grids, java.time.LocalDate.now(), names(context), lastName(context))
        return SignUps.rows(found).size to found.mine.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    /** How long a linked sign-up sheet is offered, and kept fresh. */
    const val SIGN_UP_DAYS = 90L
    private const val HOUR = 3600_000L
    private const val DAY = 24 * HOUR

    /** When a page that offers signing up opens: the sheets are read again if older than this. */
    const val OPENED = 2 * 60_000L

    /**
     * The sign-up sheets linked in `chat` lately, read again: their free
     * rows and the family's rows as they are now (MediaNote.free, mine), so
     * the offer comes and goes with the sheet — the dates gone by, or a turn
     * taken here and then taken out (asked for, 24.10.2026); and a turn the
     * app signed the user up for, changed in the sheet by hand: the name
     * moved to another row, its event moves; taken out, its event goes and
     * the offer is back. A sheet read last as one to sign up in, or signed
     * up in here, when its last read is older than `after` (an hour after a
     * summary, OPENED when a page opens); any other sheet daily, in case it
     * changed; an ignored one only with a turn taken here to follow. Over
     * the network: off the main thread. True if read.
     */
    fun refreshSignUps(context: Context, chat: String, after: Long = HOUR): Boolean {
        val c = Chats.load(context, chat) ?: return false
        val now = System.currentTimeMillis()
        val registered = c.tasks.mapNotNull { SignUps.Registration.decode(it.signUp)?.sheetId }.toSet()
        val due = c.messages.filter { m ->
            val d = m.media
            val id = d?.source?.let { GoogleSheets.id(it) }
            if (d?.isLink != true || id == null || now - m.time >= SIGN_UP_DAYS * DAY) return@filter false
            val age = now - d.checked
            when {
                id in registered -> age > after
                d.ignored -> false
                (d.free ?: 0) > 0 || d.mine != null -> age > after
                else -> age > maxOf(after, DAY)
            }
        }
        if (due.isEmpty()) return false
        var read = false
        // One read per sheet, linked in however many messages.
        for ((id, ms) in due.groupBy { GoogleSheets.id(it.media!!.source!!)!! }) {
            val (f, _) = runCatching { fetchSheet(context, ms.last().media!!.source!!) }
                .onFailure { Log.w(TAG, "couldn't read a sign-up sheet again: ${it.message}") }.getOrNull() ?: continue
            try {
                val grids = runCatching { Documents.grids(f) }.getOrNull() ?: continue
                val (free, mine) = signUps(context, grids)
                for (m in ms) Chats.updateMessage(context, chat, m) { it.copy(media = it.media?.copy(free = free, mine = mine, checked = now)) }
                // Signed up here, and changed in the sheet since, by hand: the name moved to another row,
                // the event moves with it; taken out, the event goes (one thing, here and there).
                val today = java.time.LocalDate.now()
                for (t in c.tasks) {
                    val r = SignUps.Registration.decode(t.signUp)?.takeIf { it.sheetId == id } ?: continue
                    when (val where = SignUps.trace(grids, r, today)) {
                        SignUps.Trace.Gone -> {
                            Chats.setTask(context, chat, t, null)
                            Log.i(TAG, "a sign-up gone from the sheet: ${t.what}")
                        }
                        is SignUps.Trace.Moved -> {
                            Chats.editTask(context, chat, t) { SignUps.moved(it, r, where.slot) }
                            Log.i(TAG, "a sign-up moved in the sheet: ${t.what} → ${where.slot.label}")
                        }
                        else -> {}
                    }
                }
                read = true
            } finally {
                f.delete()
            }
        }
        if (read) Jobs.changes.value++
        return read
    }

    /** Every chat's sign-up sheets read again (the home page), as refreshSignUps. */
    fun refreshAllSignUps(context: Context, after: Long = HOUR) {
        for (c in Chats.all(context)) {
            if (c.messages.none { m -> m.media?.isLink == true && m.media.source?.let { GoogleSheets.id(it) } != null }) continue
            runCatching { refreshSignUps(context, c.name, after) }.onFailure { Log.w(TAG, "couldn't read ${c.name}'s sign-up sheets again", it) }
        }
    }

    /**
     * The sheets `chat` offers signing up in (the person's page, home):
     * linked within SIGN_UP_DAYS, with free rows as read last, not ignored,
     * and no turn taken here yet (ChatTask.signUp). Signed up by hand, the
     * family's rows are said on the line (`offer`) and it still offers,
     * since another turn may be wanted. One message per sheet, the last.
     */
    fun offered(chat: Chat, now: Long = System.currentTimeMillis()): List<ChatMessage> {
        val registered = chat.tasks.mapNotNull { SignUps.Registration.decode(it.signUp)?.sheetId }.toSet()
        return chat.messages.filter { m ->
            val d = m.media
            val id = d?.source?.let { GoogleSheets.id(it) }
            d?.isLink == true && id != null && (d.free ?: 0) > 0 && !d.ignored && id !in registered && now - m.time < SIGN_UP_DAYS * DAY
        }.associateBy { GoogleSheets.id(it.media!!.source!!) }.values.toList()
    }

    /** The line that offers `m`'s sheet: its name (and `chat`, away from its page), what's free, who's down already. */
    fun offer(m: ChatMessage, chat: String? = null): String =
        "אפשר להירשם בגיליון ״${m.media?.name ?: "שנשלח"}״" + (chat?.let { " (${Dates.bidi(it)})" } ?: "") + ": " +
            Dates.plural(m.media?.free ?: 0, "מקום פנוי אחד", "2 מקומות פנויים", "{n} מקומות פנויים") +
            (m.media?.mine?.let { " · כבר רשומים: $it" } ?: "")

    /** Whose rows in a sheet are the user's: their name's words, their family's names. */
    fun names(context: Context, family: List<FamilyMember> = Family.all(context)): List<String> =
        MyVoice.load(context).name.split(' ').filter { it.isNotBlank() } + family.flatMap { it.names }

    /** The user's last name: a family member's cell may carry it ("נועה פינחסי", SignUps.ours). */
    fun lastName(context: Context): String = MyVoice.load(context).name.trim().split(Regex("\\s+")).drop(1).joinToString(" ")

    /** A linked sheet as it is now, as an Excel file in the cache (the caller deletes it), and its name. Throws NotOpened or IOException. */
    fun fetchSheet(context: Context, url: String): Pair<File, String?> {
        val export = export(url)?.takeIf { type(url) == Type.SHEET } ?: throw NotOpened("אי אפשר לפתוח קישור כזה")
        val f = File(context.cacheDir, "sheet-${System.nanoTime()}.xlsx")
        val title = download(export, f)?.substringBeforeLast('.')
        return f to title
    }

    /** Fetches `url` into `into`; returns the file's name, as Google gives it. */
    private fun download(url: String, into: File): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        try {
            val code = c.responseCode
            // Not open to anyone with the link: Google asks to sign in.
            if (code == 401 || code == 403 || c.url.host == "accounts.google.com") throw NotOpened(PRIVATE)
            if (code == 404) throw NotOpened(NOT_FOUND)
            if (code !in 200..299) throw IOException("HTTP $code")
            if (c.contentType.orEmpty().startsWith("text/html")) throw NotOpened(PRIVATE)
            if (c.contentLengthLong > MAX_BYTES) throw NotOpened("הקובץ גדול מדי")
            c.inputStream.use { input ->
                into.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw NotOpened("הקובץ גדול מדי")
                        out.write(buf, 0, n)
                    }
                }
            }
            return fileName(c.getHeaderField("Content-Disposition"))
        } finally {
            c.disconnect()
        }
    }

    /** `attachment; filename="a.xlsx"; filename*=UTF-8''Class%20Data.xlsx` → "Class Data.xlsx". */
    internal fun fileName(disposition: String?): String? {
        disposition ?: return null
        Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)""").find(disposition)?.let {
            return runCatching { URLDecoder.decode(it.groupValues[1].trim().replace("+", "%2B"), "UTF-8") }.getOrNull()
        }
        return Regex("""filename\s*=\s*"([^"]*)"""").find(disposition)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
    }
}
