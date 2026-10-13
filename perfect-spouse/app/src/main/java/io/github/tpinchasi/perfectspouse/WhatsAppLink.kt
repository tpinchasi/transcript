package io.github.tpinchasi.perfectspouse

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.util.Log
import io.github.tpinchasi.wa.Events
import io.github.tpinchasi.wa.Wa
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * WhatsApp as a linked device, like WhatsApp Web: whatsmeow (../whatsapp,
 * in Go, bound with gomobile). Once the user links the app (a code typed in
 * WhatsApp), WhatsApp's messages come from here instead of its notifications
 * (MessageListener), and all of them: the user's own replies, chats open on
 * the phone, muted chats. Voice messages, pictures and documents are fetched
 * from WhatsApp (downloadPending), not looked for among its files.
 *
 * Linking also brings the history WhatsApp gives a new linked device (up to
 * a year): it's kept like the messages of chats not followed (Recent), for a
 * month, so adding someone can bring it in (CatchUp).
 *
 * The user chooses between the two (Settings.whatsAppDirect, setDirect):
 * linking turns direct reading on; back to notifications, the link stays,
 * disconnected, so going back to direct needs no new code.
 *
 * It isn't an official way in. If WhatsApp unlinks the app, messages come
 * from the notifications again, and the app says so (Health.Item.WHATSAPP_LINK).
 * Nothing is sent: no messages, no read receipts, not "online".
 *
 * The connection lives in the app's process, which the notification listener
 * keeps alive. A WhatsApp notification wakes it (wake), and WhatsAppJob checks
 * it every 15 minutes. What came while it was down arrives when it's back:
 * WhatsApp keeps it for linked devices.
 */
object WhatsAppLink {
    private const val TAG = "WhatsAppLink"
    private const val PREFS = "whatsapp_link"
    /** VoiceNote/MediaNote.source of what's fetched from WhatsApp: "whatsapp:<media>". */
    const val SOURCE = "whatsapp:"
    /** How long a notification keeps the phone awake for the link to fetch what came. */
    private const val WAKE_MS = 60_000L
    /** A voice message or picture not fetched by then is given up on. */
    private const val FETCH_GIVE_UP_MS = 24 * 3600_000L

    enum class State { OFF, CONNECTING, CONNECTED, OFFLINE }

    /** For the UI. */
    val state = MutableStateFlow(State.OFF)
    /** Set when linking is done (the code was typed in WhatsApp). */
    val linkedNow = MutableStateFlow(false)
    /** Linking failed on WhatsApp's side, after the code was typed. */
    val pairError = MutableStateFlow<String?>(null)
    /** The history coming in after linking, 0…100; null when there's none coming. */
    val historyProgress = MutableStateFlow<Int?>(null)

    @Volatile private var opened = false
    /** Connecting and fetching: one at a time, off the caller's thread. */
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var offlineDone: CountDownLatch? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Linked: WhatsApp's messages come from here, not from its notifications. */
    fun linked(context: Context): Boolean = prefs(context).getBoolean("linked", false)

    /** Reading WhatsApp directly: chosen, linked and working. When not (the
     *  user chose notifications, WhatsApp unlinked the app, or this version is
     *  too old for it), the notifications are read. */
    fun active(context: Context): Boolean = direct(context) && linked(context) && problem(context) == null

    /** The user chose to read WhatsApp directly (Settings.whatsAppDirect). */
    fun direct(context: Context): Boolean = Settings.load(context).whatsAppDirect

    /**
     * Reads WhatsApp directly (`on`, once linked) or from its notifications.
     * Back to notifications, the link stays (disconnected), so coming back
     * needs no code. Coming back, what came meanwhile arrives from WhatsApp:
     * whatever its notification saved already isn't saved twice (received).
     */
    fun setDirect(context: Context, on: Boolean) {
        Settings.update(context) { it.copy(whatsAppDirect = on) }
        if (on) {
            prefs(context).edit().putLong("directSince", System.currentTimeMillis()).apply()
            WhatsAppJob.schedule(context)
            start(context)
        } else {
            WhatsAppJob.cancel(context)
            if (opened) worker.execute { runCatching { Wa.disconnect() } }
            state.value = State.OFF
        }
        Jobs.changes.value++
    }

    /** What went wrong, in the user's words; null if nothing. */
    fun problem(context: Context): String? = prefs(context).getString("problem", null)

    /** The user doesn't want to link (asked in first-run setup). */
    fun declined(context: Context): Boolean = prefs(context).getBoolean("declined", false)

    fun decline(context: Context) {
        prefs(context).edit().putBoolean("declined", true).remove("problem").apply()
        if (direct(context)) setDirect(context, false)
        Jobs.changes.value++
    }

    /** The linked account's number, as WhatsApp gave it ("972501234567"). */
    fun phone(context: Context): String? = prefs(context).getString("phone", null)

    @Synchronized
    private fun open(context: Context): Boolean {
        if (opened) return true
        val app = context.applicationContext
        return try {
            Wa.open(File(app.filesDir, "whatsapp").path, Events { json -> onEvent(app, json) })
            opened = true
            Log.i(TAG, "session open, linked: ${Wa.linked()}")
            true
        } catch (e: Throwable) {
            Log.e(TAG, "can't open WhatsApp's session", e)
            false
        }
    }

    /** Opens the session ahead of linking, so the code comes sooner. Not on the main thread. */
    fun prepare(context: Context) {
        open(context)
    }

    /** Connects if linked and chosen (the app, the listener, at boot, WhatsAppJob). Returns at once. */
    fun start(context: Context) {
        if (!linked(context) || !direct(context)) return
        val app = context.applicationContext
        worker.execute { connect(app) }
    }

    /** A WhatsApp notification: something came. Connect (if the phone let
     *  the connection drop), and stay awake a minute to fetch it. */
    fun wake(context: Context) {
        if (!linked(context)) return
        val app = context.applicationContext
        synchronized(this) {
            val lock = wakeLock ?: app.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PerfectSpouse:WhatsApp").apply { setReferenceCounted(false) }
            wakeLock = lock
            lock.acquire(WAKE_MS)
        }
        worker.execute { connect(app) }
    }

    /** Connected, or false; waits. Not on the main thread. */
    private fun connect(context: Context): Boolean {
        if (!open(context)) return false
        if (!Wa.linked()) {
            // The session is gone (unlinked while the app was away).
            if (linked(context)) {
                prefs(context).edit().remove("linked").remove("phone").apply()
                Settings.update(context) { it.copy(whatsAppDirect = false) }
                WhatsAppJob.cancel(context)
                dropped(context, "וואטסאפ ניתק את האפליקציה")
            }
            return false
        }
        if (Wa.connected()) return true
        state.value = State.CONNECTING
        return try {
            Wa.connect()
            true
        } catch (e: Exception) {
            Log.w(TAG, "can't connect: ${e.message}")
            state.value = State.OFFLINE
            false
        }
    }

    /** Connects and waits for what came while offline (WhatsAppJob), then fetches media. */
    fun catchUp(context: Context, timeoutMs: Long) {
        if (!open(context)) return
        val wasConnected = Wa.connected()
        val latch = CountDownLatch(1)
        offlineDone = latch
        if (!wasConnected && connect(context)) latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        downloadPending(context)
    }

    /** Starts linking: the code to type in WhatsApp. `phone`: the user's
     *  number, as they wrote it. Slow (asks WhatsApp): off the main thread. */
    fun pairCode(context: Context, phone: String): String {
        check(open(context)) { "can't open WhatsApp's session" }
        val number = international(phone) ?: throw IllegalArgumentException("not a phone number")
        linkedNow.value = false
        pairError.value = null
        return Wa.pairCode(number)
    }

    /** Takes the app out of WhatsApp's linked devices; the notifications are read again. */
    fun unlink(context: Context) {
        if (open(context)) runCatching { Wa.unlink() }.onFailure { Log.w(TAG, "couldn't unlink: ${it.message}") }
        prefs(context).edit().remove("linked").remove("problem").remove("phone").apply()
        Settings.update(context) { it.copy(whatsAppDirect = false) }
        WhatsAppJob.cancel(context)
        state.value = State.OFF
        linkedNow.value = false
        Jobs.changes.value++
    }

    /** Everything is being deleted: the session too. */
    fun forget(context: Context) {
        if (linked(context)) unlink(context)
        prefs(context).edit().clear().apply()
    }

    private fun dropped(context: Context, problem: String) {
        Log.w(TAG, "link dropped: $problem")
        prefs(context).edit().putString("problem", problem).apply()
        state.value = State.OFF
        linkedNow.value = false
        Jobs.changes.value++
        Health.notifyProblem(context, Health.Item.WHATSAPP_LINK, problem, "בינתיים ההודעות נשמרות מההתראות. לגעת כדי לחבר שוב.")
    }

    private fun onEvent(context: Context, json: String) {
        val e = runCatching { JSONObject(json) }.getOrNull() ?: return
        when (e.optString("type")) {
            // Linking is choosing to read directly.
            "linked" -> {
                prefs(context).edit().putBoolean("linked", true).putString("phone", e.optString("phone"))
                    .remove("problem").remove("declined").apply()
                linkedNow.value = true
                setDirect(context, true)
            }
            "pair_error" -> pairError.value = e.optString("error")
            "connected" -> {
                state.value = State.CONNECTED
                if (problem(context) != null) {
                    prefs(context).edit().remove("problem").apply()
                    Jobs.changes.value++
                }
                worker.execute { downloadPending(context) }
            }
            "disconnected" -> if (linked(context)) state.value = State.OFFLINE
            "offline_done" -> {
                offlineDone?.countDown()
                synchronized(this) { wakeLock?.takeIf { it.isHeld }?.release() }
            }
            "logged_out" -> {
                prefs(context).edit().remove("linked").remove("phone").apply()
                Settings.update(context) { it.copy(whatsAppDirect = false) }
                WhatsAppJob.cancel(context)
                dropped(context, "וואטסאפ ניתק את האפליקציה")
            }
            // The account's connection was refused for a while: stay away.
            "banned" -> {
                worker.execute { runCatching { Wa.unlink() } }
                prefs(context).edit().remove("linked").remove("phone").apply()
                Settings.update(context) { it.copy(whatsAppDirect = false) }
                WhatsAppJob.cancel(context)
                dropped(context, "וואטסאפ חסם את החיבור לזמן מה, וניתקנו את האפליקציה")
            }
            "outdated" -> {
                worker.execute { runCatching { Wa.disconnect() } }
                dropped(context, "צריך לעדכן את האפליקציה כדי לחבר את וואטסאפ")
            }
            "messages" -> received(context, e.optBoolean("history"), e.optJSONArray("messages") ?: JSONArray())
            "history_progress" -> historyProgress.value = e.optInt("progress").takeIf { it < 100 }
        }
    }

    /** New messages (or history): followed chats' into their chat, to be
     *  summarized once the chat goes quiet; the rest, and all history, kept a
     *  month (Recent) for when the chat is added. */
    private fun received(context: Context, history: Boolean, list: JSONArray) {
        val settings = Settings.load(context)
        // Back to direct after reading notifications: what came meanwhile now
        // arrives from WhatsApp, and was saved from its notification already
        // (the user's own replies weren't: those are added).
        val since = prefs(context).getLong("directSince", 0)
        val items = (0 until list.length()).map { list.getJSONObject(it) }
        var fetch = false
        for (chat in items.groupBy { it.optString("chat") }.values) {
            val first = chat.first()
            val name = first.optString("name")
            if (name.isEmpty()) continue
            val group = first.optBoolean("group")
            val person = followed(settings, name, first.optString("phone"))
            val messages = chat.flatMap { toMessages(it, person, history) }
            if (history || person == null) {
                Chats.saw(context, name, group, messages.maxOfOrNull { it.time } ?: continue)
                Recent.add(context, name, messages, history)
                continue
            }
            val (meanwhile, new) = messages.partition { it.time < since }
            val added = (if (meanwhile.isEmpty()) emptyList() else Chats.addHistory(context, person, group, meanwhile)) +
                Chats.add(context, person, group, new)
            if (added.isEmpty()) continue
            fetch = fetch || added.any(::waiting)
            Chats.load(context, person)?.let { ChatSummaryJob.messagesArrived(context, it) }
        }
        if (fetch) worker.execute { downloadPending(context) }
        Jobs.changes.value++
    }

    /** The person a chat is, as followed: by name, or by number. */
    fun followed(settings: Settings, name: String, phone: String?): String? =
        settings.contactFor(name) ?: phone?.takeIf { it.isNotEmpty() }?.let { settings.contactFor("+$it") }

    /**
     * A message from the link (events.go) as the app keeps it: in the words
     * WhatsApp's notifications use ("🎤 הודעה קולית (0:12)", "📷 caption"), with
     * what to fetch for a voice message, picture or document. A document's
     * caption is a message of its own (the summary reads a document's text,
     * not its message). `person`: the chat's name as followed.
     */
    fun toMessages(o: JSONObject, person: String?, history: Boolean): List<ChatMessage> {
        val time = o.getLong("time")
        val sender = when {
            o.optBoolean("from_me") -> null
            o.optBoolean("group") -> o.optString("sender").ifEmpty { "?" }
            else -> person ?: o.optString("name")
        }
        val text = o.optString("text")
        val media = o.optString("media").takeIf { it.isNotEmpty() }?.let { SOURCE + it }
        fun message(t: String, voice: VoiceNote? = null, note: MediaNote? = null) =
            ChatMessage(time, sender, t, voice, note, history = history, linked = true)
        return when (o.optString("kind")) {
            "voice" -> {
                val s = o.optInt("seconds")
                listOf(message(
                    "🎤 הודעה קולית (${s / 60}:${"%02d".format(s % 60)})",
                    voice = VoiceNote(s.takeIf { it > 0 }, source = media, error = if (media == null) "ההודעה הקולית לא זמינה" else null),
                ))
            }
            "image" -> listOf(message(
                "📷 " + text.ifEmpty { "תמונה" },
                note = MediaNote("image", text.ifEmpty { null }, source = media, error = if (media == null) "התמונה לא זמינה" else null),
            ))
            "document" -> {
                val file = o.optString("file_name").ifEmpty { null }
                val error = when {
                    media == null -> "הקובץ לא זמין"
                    file != null && !Chats.canRead(file) -> "אפשר לקרוא רק תמונות וקובצי PDF"
                    else -> null
                }
                listOfNotNull(
                    message("📄 " + (file ?: "מסמך"), note = MediaNote("document", file, source = media, error = error)),
                    text.takeIf { it.isNotEmpty() }?.let { ChatMessage(time + 1, sender, it, history = history, linked = true) },
                )
            }
            "video" -> listOf(message("🎥 סרטון" + (if (text.isNotEmpty()) ": $text" else "")))
            else -> listOf(message(text + (o.optString("quote").takeIf { it.isNotEmpty() }?.let { " [בתגובה ל: $it]" } ?: "")))
        }
    }

    /** A voice message, picture or document still to fetch. */
    private fun waiting(m: ChatMessage): Boolean =
        (m.voice?.source?.startsWith(SOURCE) == true && m.voice.file == null && m.voice.error == null) ||
            (m.media?.source?.startsWith(SOURCE) == true && m.media.file == null && m.media.error == null)

    private val fetching = Any()

    /**
     * Fetches the voice messages, pictures and documents of the chats followed
     * that aren't here yet, into the same folders as WhatsApp's files
     * (Chats.voiceDir, mediaDir). One gone from WhatsApp, or not fetched in a
     * day, is given up on. Returns how many were fetched. Slow: off the main
     * thread (TranscribeService calls it before transcribing).
     */
    fun downloadPending(context: Context): Int = synchronized(fetching) {
        if (!linked(context)) return 0
        val pending = Chats.all(context).flatMap { c -> c.messages.filter(::waiting).map { c.name to it } }
        if (pending.isEmpty() || !connect(context)) return 0
        var fetched = 0
        for ((name, m) in pending) {
            val voice = m.voice?.takeIf { it.source?.startsWith(SOURCE) == true && it.file == null && it.error == null }
            val media = m.media?.takeIf { it.source?.startsWith(SOURCE) == true && it.file == null && it.error == null }
            val (source, file) = when {
                voice != null -> voice.source!! to File(Chats.voiceDir(context), "${m.time}-whatsapp.opus")
                media != null -> media.source!! to File(Chats.mediaDir(context), "${m.time}-" + (media.name?.takeIf { !media.isImage }?.let(::safe) ?: "whatsapp.jpg"))
                else -> continue
            }
            val error = try {
                Wa.download(source.removePrefix(SOURCE), file.path)
                fetched++
                null
            } catch (e: Exception) {
                Log.w(TAG, "couldn't fetch a ${if (voice != null) "voice message" else media?.kind}: ${e.message}")
                when {
                    e.message?.startsWith("gone:") == true || System.currentTimeMillis() - m.time > FETCH_GIVE_UP_MS ->
                        if (voice != null) "ההודעה הקולית כבר לא זמינה בוואטסאפ" else "הקובץ כבר לא זמין בוואטסאפ"
                    else -> continue  // offline, maybe: next time
                }
            }
            Chats.updateMessage(context, name, m) {
                if (voice != null) it.copy(voice = it.voice?.copy(file = file.name.takeIf { error == null }, error = error))
                else it.copy(media = it.media?.copy(file = file.name.takeIf { error == null }, error = error))
            }
        }
        if (fetched > 0) Jobs.changes.value++
        fetched
    }

    /** A file name safe to save under (no folders). */
    private fun safe(name: String) = name.substringAfterLast('/').filter { it !in "\u0000:*?\"<>|\\" }.ifEmpty { "file" }

    /** A number as WhatsApp wants it, with the country code: "050-123 4567"
     *  (Israel, the app's country) → "972501234567"; null if it isn't one. */
    fun international(phone: String): String? {
        var d = phone.filter { it.isDigit() }
        if (phone.trim().startsWith("+")) return d.takeIf { it.length >= 8 }
        if (d.startsWith("00")) d = d.drop(2)
        else if (d.startsWith("0")) d = "972" + d.drop(1)
        return d.takeIf { it.length >= 10 }
    }
}

/** Every 15 minutes, with a network: makes sure the link is connected (the
 *  app's process may have been stopped), and fetches what's waiting. */
class WhatsAppJob : JobService() {
    companion object {
        private const val JOB_ID = 2
        private const val PERIOD_MS = 15 * 60_000L
        private const val WAIT_MS = 45_000L

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(JOB_ID) != null) return
            scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, WhatsAppJob::class.java))
                    .setPeriodic(PERIOD_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build(),
            )
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        if (!WhatsAppLink.active(this)) return false
        Thread {
            runCatching { WhatsAppLink.catchUp(this, WAIT_MS) }.onFailure { Log.w("WhatsAppJob", "failed", it) }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
