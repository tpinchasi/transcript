package io.github.tpinchasi.perfectspouse

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Whole emails from Gmail, for the user who connects it (Settings → SMS
 * ומיילים → "מיילים מלאים מ-Gmail"; asked for 4.11.2026). Without it, emails
 * come from Gmail's notifications (Mail.read): the sender's name, the subject
 * and the first lines, and only what Gmail notifies of. With it:
 *
 * - **Read-only** ([SCOPE], `gmail.readonly`, a restricted scope: PLAY.md,
 *   "Gmail: Google's review"), with the user's permission on Google's own
 *   screen, held by Play services on the phone (GoogleAccess). Straight from
 *   Google to the phone, read and kept there only, like WhatsApp's messages;
 *   nothing goes to us. Nothing is sent, changed or deleted in Gmail.
 * - **When:** a Gmail notification for the connected account
 *   (MessageListener) asks for what's new a few seconds later ([soon]); and
 *   every 30 minutes ([GmailJob]), for what Gmail doesn't notify of (the
 *   "Updates" tab: bills, appointments). What's new is what came since the
 *   last time (Gmail's history); from the moment it was connected, not before.
 * - **What:** new mail in the inbox, not promotions, social, spam, drafts or
 *   the user's own ([wanted]); its text (the plain part, or the HTML's text;
 *   a quoted reply cut, [text]); the sender's name and address; and its files
 *   (PDFs, pictures, Office files, up to [MAX_FILE] each), read as WhatsApp's
 *   are (TranscribeService.readMedia).
 * - **Then** as from a notification (Mail.deliver): from someone followed,
 *   into their timeline; from anyone else, only an appointment, a payment or
 *   a deadline. If Gmail can't be reached, or the permission has to be given
 *   again, the notification's email is used, as before.
 */
object Gmail {
    private const val TAG = "Gmail"
    const val SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
    private const val API = "https://gmail.googleapis.com/gmail/v1/users/me"
    /** An email's text, at most: the rest of a long newsletter isn't read. */
    private const val MAX_TEXT = 4000
    /** Files bigger than this aren't brought (10 MB). */
    private const val MAX_FILE = 10L * 1024 * 1024
    private const val MAX_FILES = 5
    /** A picture smaller than this is a logo or a signature's, not something sent. */
    private const val MIN_PICTURE = 30L * 1024
    /** Emails read in one go, at most (after a long time offline). */
    private const val MAX_MESSAGES = 50

    /** The token is no longer good: get another and try again. */
    class Expired : IOException("token expired")
    /** Gmail's history doesn't go back that far: start again from now. */
    class TooOld : IOException("history too old")
    /** Google says no (403), with its reason. */
    class NotAllowed(message: String) : IOException(message)

    /** Why connecting failed, for the user. */
    fun reason(e: Throwable): String {
        val m = e.message.orEmpty()
        return when {
            e is Expired -> "האישור של Google פג. אפשר לנסות שוב."
            e is NotAllowed && (m.contains("has not been used") || m.contains("is disabled") || m.contains("SERVICE_DISABLED") || m.contains("accessNotConfigured")) ->
                "Gmail API עוד לא מופעל לאפליקציה (בצד של המפתח)."
            e is NotAllowed && (m.contains("insufficient", ignoreCase = true) || m.contains("scope", ignoreCase = true)) ->
                "חסר אישור לקריאת Gmail. אפשר לנסות שוב, ובמסך של Google לסמן אותו."
            e is NotAllowed -> "Google סירב: $m"
            e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException -> "אין חיבור לאינטרנט, או ש-Google לא ענה. אפשר לנסות שוב."
            else -> "משהו השתבש" + (m.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ".")
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("gmail", Context.MODE_PRIVATE)

    /** The connected account's address; null: not connected (emails come from notifications). */
    fun account(context: Context): String? = prefs(context).getString("account", null)

    /** Why it couldn't read Gmail the last time ("צריך לאשר שוב את Google"), until it can. */
    fun problem(context: Context): String? = prefs(context).getString("problem", null)

    private fun setProblem(context: Context, problem: String?) {
        if (problem(context) != problem) {
            prefs(context).edit().putString("problem", problem).apply()
            Jobs.changes.value++
        }
    }

    /** Whether an email from the notification of `account` (null: it didn't say) is read from Gmail instead. */
    fun covers(context: Context, account: String?): Boolean = covers(account(context), account)

    internal fun covers(connected: String?, account: String?): Boolean =
        connected != null && (account == null || account.trim().equals(connected, ignoreCase = true))

    /** With the token Google gave on its screen: the account, and where its mail is now (only what comes from now on). */
    fun connect(context: Context, token: String) {
        val profile = JSONObject(call("$API/profile", token))
        prefs(context).edit()
            .putString("account", profile.getString("emailAddress"))
            .putString("history", profile.getString("historyId"))
            .remove("problem")
            .apply()
        GmailJob.schedule(context)
        Jobs.changes.value++
        Log.i(TAG, "connected")
    }

    /**
     * "לנתק": emails come from notifications again at once; the permission
     * is taken back from Google too, and Play services' token for it
     * forgotten (or connecting again could take it without Google's screen).
     */
    suspend fun disconnect(context: Context) {
        val account = account(context)
        prefs(context).edit().clear().apply()
        GmailJob.cancel(context)
        Jobs.changes.value++
        runCatching {
            kotlinx.coroutines.withTimeoutOrNull(10_000) { GoogleAccess.authorize(context, listOf(SCOPE)) }
                ?.takeIf { !it.hasResolution() }?.accessToken?.let { GoogleAccess.forget(context, it) }
        }
        if (account != null) GoogleAccess.revoke(context, account, listOf(SCOPE))
    }

    /** A token, without screens (in the background); null if the user has to give it again. */
    private fun token(context: Context): String? =
        runCatching { kotlinx.coroutines.runBlocking { GoogleAccess.authorize(context, listOf(SCOPE)) } }
            .getOrNull()?.takeIf { !it.hasResolution() }?.accessToken

    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val waiting = mutableListOf<Mail.Email>()

    /**
     * A notification said an email came: what's new is read from Gmail in a
     * few seconds (one read for a burst); if that fails, the notifications'
     * emails are delivered as they are.
     */
    fun soon(context: Context, fallback: Mail.Email) {
        val app = context.applicationContext
        val first = synchronized(waiting) { waiting += fallback; waiting.size == 1 }
        if (!first) return
        worker.schedule({
            val ok = runCatching { sync(app) }.onFailure { Log.w(TAG, "reading Gmail failed", it) }.getOrDefault(false)
            val emails = synchronized(waiting) { waiting.toList().also { waiting.clear() } }
            if (!ok) emails.forEach { Mail.deliver(app, it) }
        }, 4, TimeUnit.SECONDS)
    }

    /** What came to the inbox since the last time, delivered (Mail.deliver). Returns whether Gmail could be read. */
    @Synchronized
    fun sync(context: Context): Boolean {
        val account = account(context) ?: return false
        val token = token(context)
        if (token == null) {
            setProblem(context, "צריך לאשר שוב את Google")
            return false
        }
        val from = prefs(context).getString("history", null) ?: return false
        val (ids, now) = try {
            history(token, from)
        } catch (e: TooOld) {
            // Offline for a week or more: from now on.
            val profile = JSONObject(call("$API/profile", token))
            prefs(context).edit().putString("history", profile.getString("historyId")).apply()
            return true
        } catch (e: Expired) {
            kotlinx.coroutines.runBlocking { GoogleAccess.forget(context, token) }
            return false
        }
        for (id in ids.take(MAX_MESSAGES)) {
            val m = try {
                parse(JSONObject(call("$API/messages/$id?format=full", token)))
            } catch (e: IOException) {
                // Deleted since (404), or a hiccup: the rest still.
                Log.w(TAG, "an email couldn't be read", e)
                continue
            }
            if (!wanted(m, account)) continue
            val attached = files(context, token, m)
            Mail.deliver(context, Mail.Email(m.time, m.sender, m.subject, m.text, account, m.address), attached)
        }
        prefs(context).edit().putString("history", now).apply()
        setProblem(context, null)
        if (ids.isNotEmpty()) Log.i(TAG, "${ids.size} new")
        return true
    }

    /** The ids of emails added to the inbox since `from`, oldest first; and where the history is now. */
    private fun history(token: String, from: String): Pair<List<String>, String> {
        val ids = mutableListOf<String>()
        var page: String? = null
        var now = from
        do {
            val json = JSONObject(
                call("$API/history?startHistoryId=$from&historyTypes=messageAdded&labelId=INBOX" + (page?.let { "&pageToken=" + enc(it) } ?: ""), token, tooOld = true),
            )
            ids += added(json)
            now = json.optString("historyId", now)
            page = json.optString("nextPageToken").takeIf { it.isNotEmpty() }
        } while (page != null && ids.size < MAX_MESSAGES)
        return ids.distinct() to now
    }

    /** The ids of the messages a history page says were added. */
    internal fun added(json: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val history = json.optJSONArray("history") ?: return out
        for (i in 0 until history.length()) {
            val added = history.getJSONObject(i).optJSONArray("messagesAdded") ?: continue
            for (j in 0 until added.length()) added.getJSONObject(j).optJSONObject("message")?.optString("id")?.takeIf { it.isNotEmpty() }?.let { out += it }
        }
        return out
    }

    // ---- An email.

    data class Attachment(val name: String, val mime: String, val id: String, val size: Long, val inline: Boolean)

    data class Message(
        val id: String, val time: Long, val sender: String, val address: String?, val subject: String, val text: String,
        val labels: Set<String>, val attachments: List<Attachment>,
    )

    /** A message as Gmail gives it (`format=full`). */
    internal fun parse(json: JSONObject): Message {
        val payload = json.getJSONObject("payload")
        val headers = headers(payload)
        val (name, address) = from(headers["from"].orEmpty())
        val labels = json.optJSONArray("labelIds")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
        val plain = mutableListOf<String>()
        val html = mutableListOf<String>()
        val files = mutableListOf<Attachment>()
        walk(payload, plain, html, files)
        val body = plain.joinToString("\n").ifBlank { html.joinToString("\n") { htmlText(it) } }
        return Message(
            json.getString("id"), json.optString("internalDate").toLongOrNull() ?: 0L, name, address,
            Mail.clean(headers["subject"].orEmpty()), text(body), labels, files,
        )
    }

    private fun headers(part: JSONObject): Map<String, String> {
        val a = part.optJSONArray("headers") ?: return emptyMap()
        return (0 until a.length()).map { a.getJSONObject(it) }.associate { it.optString("name").lowercase() to it.optString("value") }
    }

    /** The text parts, the HTML ones, and the files, in order. */
    private fun walk(part: JSONObject, plain: MutableList<String>, html: MutableList<String>, files: MutableList<Attachment>) {
        val mime = part.optString("mimeType").lowercase()
        val body = part.optJSONObject("body")
        val name = part.optString("filename")
        val parts = part.optJSONArray("parts")
        when {
            parts != null -> for (i in 0 until parts.length()) walk(parts.getJSONObject(i), plain, html, files)
            name.isNotEmpty() && body?.optString("attachmentId").orEmpty().isNotEmpty() -> {
                val disposition = headers(part)["content-disposition"].orEmpty().lowercase()
                files += Attachment(name, mime, body!!.getString("attachmentId"), body.optLong("size"), disposition.startsWith("inline"))
            }
            mime == "text/plain" -> body?.optString("data")?.takeIf { it.isNotEmpty() }?.let { plain += decode(it) }
            mime == "text/html" -> body?.optString("data")?.takeIf { it.isNotEmpty() }?.let { html += decode(it) }
        }
    }

    private fun decode(data: String): String = String(bytes(data), Charsets.UTF_8)

    /** Gmail's base64url, padded or not. */
    private fun bytes(data: String): ByteArray = java.util.Base64.getUrlDecoder().decode(data.trim())

    /** `"דנה כהן" <dana@example.com>`: the name and the address; an address alone is its own name. */
    internal fun from(header: String): Pair<String, String?> {
        val m = Regex("""^\s*"?(.*?)"?\s*<([^>]+)>\s*$""").find(header)
        if (m != null) {
            val address = m.groupValues[2].trim()
            return m.groupValues[1].trim().ifEmpty { address } to address
        }
        val bare = header.trim()
        return bare to bare.takeIf { '@' in it }
    }

    /** Whether to read it: in the inbox, not promotions, social, spam or a draft, and not from the user. */
    internal fun wanted(m: Message, account: String): Boolean =
        "INBOX" in m.labels && m.labels.none { it in SKIPPED } && !m.address.equals(account, ignoreCase = true)

    private val SKIPPED = setOf("CATEGORY_PROMOTIONS", "CATEGORY_SOCIAL", "SPAM", "TRASH", "DRAFT", "SENT")

    /** An HTML email's text: lines where it breaks them, without its tags, styles and scripts. */
    internal fun htmlText(html: String): String = html
        .replace(Regex("""(?is)<(head|style|script)\b.*?</\1>"""), " ")
        .replace(Regex("""(?is)<br\s*/?>|</(p|div|tr|li|h[1-6]|table|blockquote)>"""), "\n")
        .replace(Regex("""(?s)<[^>]*>"""), " ")
        .replace(Regex("""&#x([0-9a-fA-F]+);""")) { m -> m.groupValues[1].toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: "" }
        .replace(Regex("""&#(\d+);""")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: "" }
        .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** Lines that start a quoted reply: Gmail's "On … wrote:" and "בתאריך … מאת …:", "… כתב/ה:", Outlook's "-----Original Message-----". */
    private val QUOTE = Regex("""^(?:On\s.{1,200}\swrote:|בתאריך\s.{1,200}\sמאת\s.{1,200}:|ב.{1,200}\s(?:כתב|כתבה|כתב/ה)\s*:|-{2,}\s*(?:Original Message|ההודעה המקורית)\s*-{2,})\s*$""")

    /** The email's own text: cleaned, without a quoted reply, at most [MAX_TEXT]. A forwarded email is kept: it's the content. */
    internal fun text(body: String): String {
        val lines = Mail.clean(body).lines()
        val cut = lines.indexOfFirst { QUOTE.matches(it) }.takeIf { it > 0 } ?: lines.size
        return lines.take(cut).filterNot { it.startsWith(">") }.joinToString("\n").take(MAX_TEXT).trim()
    }

    /** The files worth reading ([wantedFile]), brought next to WhatsApp's (Chats.mediaDir), as messages after the email's. */
    private fun files(context: Context, token: String, m: Message): List<ChatMessage> =
        m.attachments.filter(::wantedFile).take(MAX_FILES).mapIndexedNotNull { i, a ->
            val kind = if (a.mime.startsWith("image/")) "image" else "document"
            val note = try {
                val json = JSONObject(call("$API/messages/${m.id}/attachments/${a.id}", token))
                val name = "gmail-${m.id}-$i." + a.name.substringAfterLast('.', "bin").lowercase().filter { it.isLetterOrDigit() }.take(5)
                File(Chats.mediaDir(context), name).writeBytes(bytes(json.getString("data")))
                MediaNote(kind, a.name, source = "gmail:${m.id}/${a.id}", file = name)
            } catch (e: Exception) {
                Log.w(TAG, "a file couldn't be brought", e)
                MediaNote(kind, a.name, source = "gmail:${m.id}/${a.id}", error = "הקובץ לא הגיע מ-Gmail")
            }
            ChatMessage(m.time + 1 + i, m.sender, "📎 " + a.name, media = note, email = true)
        }

    /** A PDF, an Office file or a picture someone attached, not a logo, and not too big. */
    internal fun wantedFile(a: Attachment): Boolean {
        val ext = a.name.substringAfterLast('.', "").lowercase()
        val picture = a.mime.startsWith("image/")
        return a.size in 1..MAX_FILE && (ext == "pdf" || Documents.canRead(a.name) || picture && !a.inline && a.size >= MIN_PICTURE)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun call(url: String, token: String, tooOld: Boolean = false): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.setRequestProperty("Authorization", "Bearer $token")
        try {
            val code = c.responseCode
            if (code == 401) throw Expired()
            if (code == 404 && tooOld) throw TooOld()
            if (code == 403) {
                val message = runCatching { JSONObject(c.errorStream.bufferedReader().readText()).getJSONObject("error").optString("message") }.getOrNull()
                throw NotAllowed(message ?: "HTTP 403")
            }
            if (code !in 200..299) throw IOException("HTTP $code")
            return c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }
}

/** Every 30 minutes, with a network, while Gmail is connected: what came to it (Gmail.sync). */
class GmailJob : JobService() {
    companion object {
        private const val ID = 6

        fun schedule(context: Context) {
            val job = JobInfo.Builder(ID, ComponentName(context, GmailJob::class.java))
                .setPeriodic(30 * 60_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        if (Gmail.account(this) == null) {
            cancel(this)
            return false
        }
        Thread {
            runCatching { Gmail.sync(applicationContext) }.onFailure { Log.w("GmailJob", "reading Gmail failed", it) }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}
