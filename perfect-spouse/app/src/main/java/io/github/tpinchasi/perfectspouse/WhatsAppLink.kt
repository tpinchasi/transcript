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
 * Messages of chats not followed aren't kept. When the user adds someone
 * and chooses how far back to bring in (CatchUp), their messages are asked
 * of WhatsApp then (fetchHistory). For that, the app knows each chat by its
 * id, name and number (chats: no messages), and Go keeps each one's newest
 * message's key.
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
    /** Linking failed after the code was issued: why (whatsmeow's words), or
     *  DROPPED when WhatsApp closed the connection the code was waiting on. */
    val pairError = MutableStateFlow<String?>(null)
    const val DROPPED = "disconnected"
    /** A code was issued and not typed yet. */
    @Volatile private var pairing = false
    /** History asked of WhatsApp, by chat id: for whom, from when (summarized
     *  when it's in), and — `redo`, to summarize again — what came, to replace
     *  what's saved of that time once it's all in. */
    private class Fetch(val person: String, val since: Long, val redo: Boolean) {
        val startedAt = System.currentTimeMillis()
        val got = java.util.Collections.synchronizedList(mutableListOf<ChatMessage>())
    }
    private val fetches = java.util.concurrent.ConcurrentHashMap<String, Fetch>()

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
            // Called from Go: an exception left here would end the app
            // (JNI), as one saving a message did (Chats.fileName).
            Wa.open(File(app.filesDir, "whatsapp").path, Events { json ->
                try {
                    onEvent(app, json)
                } catch (e: Exception) {
                    Log.e(TAG, "couldn't handle an event", e)
                }
            })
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
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "IFocus:WhatsApp").apply { setReferenceCounted(false) }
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

    /** Starts linking: the code to type in WhatsApp, for `phone` (the user's
     *  number as they wrote it; the code works only in that number's WhatsApp).
     *  Slow (asks WhatsApp): off the main thread. */
    fun pairCode(context: Context, phone: String): String {
        check(open(context)) { "can't open WhatsApp's session" }
        val number = international(phone) ?: throw IllegalArgumentException("not a phone number")
        linkedNow.value = false
        pairError.value = null
        pairing = false
        Log.i(TAG, "asking for a pairing code (${number.length} digits, +${number.take(3)}…)")
        return Wa.pairCode(number).also { pairing = true }
    }

    /** Takes the app out of WhatsApp's linked devices; the notifications are read again. */
    fun unlink(context: Context) {
        if (open(context)) runCatching { Wa.unlink() }.onFailure { Log.w(TAG, "couldn't unlink: ${it.message}") }
        prefs(context).edit().remove("linked").remove("problem").remove("phone").apply()
        chatsPrefs(context).edit().clear().apply()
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
        chatsPrefs(context).edit().clear().apply()
    }

    // The chats WhatsApp has (from linking, and from messages since): id →
    // name and number, to find a person's chat when bringing in their past.

    private fun chatsPrefs(context: Context) = context.getSharedPreferences("whatsapp_chats", Context.MODE_PRIVATE)

    private fun rememberChat(context: Context, chat: String, name: String, phone: String?, group: Boolean) =
        rememberChats(context, listOf(Contact(chat, name, phone, group, 0, false)))

    private fun rememberChats(context: Context, chats: List<Contact>) {
        val p = chatsPrefs(context)
        val e = p.edit()
        var changed = false
        for (c in chats) {
            val value = JSONObject().put("n", c.name).put("p", c.phone.orEmpty()).put("g", c.group).toString()
            if (c.chat.isNotEmpty() && p.getString(c.chat, null) != value) {
                e.putString(c.chat, value)
                changed = true
            }
        }
        if (changed) e.apply()
    }

    /** `person`'s chat id (as followed: by name, or by their number), if WhatsApp told of it. */
    fun chatFor(context: Context, person: String): String? {
        val settings = Settings.load(context)
        return chatsPrefs(context).all.entries.firstOrNull { (_, v) ->
            runCatching { JSONObject(v as String).let { followed(settings, it.getString("n"), it.optString("p")) == person } }.getOrDefault(false)
        }?.key
    }

    /** Whether `person`'s WhatsApp messages can be asked of WhatsApp (CatchUp):
     *  their chat is known, and a message of it to ask from. Not on the main thread. */
    fun canFetch(context: Context, person: String): Boolean {
        val active = active(context)
        val chat = if (active) chatFor(context, person) else null
        val history = chat != null && open(context) && Wa.hasHistory(chat)
        // Why it can't, when it can't (no names): read directly, chat known, a message of it known.
        if (!history) Log.i(TAG, "can't ask for history: direct=$active chat=${chat != null} known=$history (${chatsPrefs(context).all.size} chats known)")
        return history
    }

    /** A person (saved on the phone) or group of the linked WhatsApp, to follow. */
    data class Contact(val chat: String, val name: String, val phone: String?, val group: Boolean, val time: Long, val history: Boolean)

    /** The linked WhatsApp's people and groups, the most recently active
     *  first ("להוסיף" → "מוואטסאפ"). Slow (asks WhatsApp for the groups):
     *  not on the main thread. */
    fun contacts(context: Context): List<Contact> {
        if (!open(context) || !Wa.linked()) return emptyList()
        connect(context)
        val list = runCatching { JSONArray(Wa.contacts()) }.getOrElse {
            Log.w(TAG, "can't list WhatsApp's contacts: ${it.message}")
            return emptyList()
        }
        return (0 until list.length()).map { i ->
            val c = list.getJSONObject(i)
            Contact(
                c.getString("chat"), c.getString("name"), c.optString("phone").ifEmpty { null },
                c.optBoolean("group"), c.optLong("time"), c.optBoolean("history"),
            )
        }.also { rememberChats(context, it) }
    }

    /** Asks WhatsApp for `person`'s messages from `since` (epoch ms) on; they're
     *  added to their chat as they come, and summarized once all are in
     *  (CatchUp.summarize). `redo`: they replace what's saved of that time,
     *  to summarize it again (CatchUp.redo). False if their chat isn't known. */
    fun fetchHistory(context: Context, person: String, since: Long, redo: Boolean = false): Boolean {
        val chat = chatFor(context, person) ?: return false
        val app = context.applicationContext
        val f = Fetch(person, since, redo)
        fetches[chat] = f
        worker.execute {
            val asked = connect(app) && runCatching { Wa.fetchHistory(chat, since) }
                .onFailure { Log.w(TAG, "can't ask for history: ${it.message}") }.isSuccess
            if (!asked && fetches.remove(chat) != null) fetched(app, f)
        }
        return true
    }

    /**
     * History asked for before its chat was known: right after linking,
     * WhatsApp sends its chats only a few minutes later, and the people added
     * meanwhile got their calls but not their WhatsApp (14.10.2026). Kept
     * (person → since) and asked for once the chat is known: when WhatsApp
     * sends its chats, or a message of theirs comes (fetchWaiting). Dropped
     * after a week.
     */
    fun fetchLater(context: Context, person: String, since: Long) {
        synchronized(this) {
            val waiting = waiting(context)
            val old = waiting.optJSONObject(person)?.optLong("since") ?: Long.MAX_VALUE
            waiting.put(person, JSONObject().put("since", minOf(since, old)).put("asked", System.currentTimeMillis()))
            prefs(context).edit().putString(LATER, waiting.toString()).apply()
        }
        Log.i(TAG, "history waits for its chat")
        val app = context.applicationContext
        worker.execute { fetchWaiting(app) }
    }

    private const val LATER = "historyLater"
    private const val LATER_MS = 7 * 24 * 3600_000L

    private fun waiting(context: Context) = runCatching { JSONObject(prefs(context).getString(LATER, null) ?: "{}") }.getOrDefault(JSONObject())

    /** Asks for the history that waited for its chat (fetchLater), where the chat is known now. Off the main thread. */
    private fun fetchWaiting(context: Context) {
        val due = synchronized(this) {
            val waiting = waiting(context)
            if (waiting.length() == 0) return
            val now = System.currentTimeMillis()
            val ready = waiting.keys().asSequence().toList().mapNotNull { person ->
                val w = waiting.getJSONObject(person)
                when {
                    now - w.optLong("asked") > LATER_MS -> { waiting.remove(person); null }
                    canFetch(context, person) -> { waiting.remove(person); person to w.getLong("since") }
                    else -> null
                }
            }
            prefs(context).edit().putString(LATER, waiting.toString()).apply()
            ready
        }
        for ((person, since) in due) {
            Log.i(TAG, "asking for history that waited for its chat")
            fetchHistory(context, person, since)
        }
    }

    /** A fetch is over (all in, or it failed): summarized, its messages
     *  replacing what was saved if it was to summarize again. */
    private fun fetched(context: Context, f: Fetch) {
        if (f.redo) Chats.redo(context, f.person, f.since, f.startedAt, f.got.toList())
        CatchUp.summarize(context, f.person, f.since, background = !f.redo)
        Jobs.changes.value++
    }

    private fun dropped(context: Context, problem: String) {
        Log.w(TAG, "link dropped: $problem")
        prefs(context).edit().putString("problem", problem).apply()
        state.value = State.OFF
        linkedNow.value = false
        Jobs.changes.value++
        Health.notifyProblem(context, Health.Item.WHATSAPP_LINK, problem, "בינתיים ההודעות נשמרות מההתראות. ללחוץ כדי לחבר שוב.")
    }

    private fun onEvent(context: Context, json: String) {
        val e = runCatching { JSONObject(json) }.getOrNull() ?: return
        val type = e.optString("type")
        when (type) {
            "log" -> Log.println(
                when (e.optString("level")) { "E" -> Log.ERROR; "W" -> Log.WARN; "I" -> Log.INFO; else -> Log.DEBUG },
                "whatsmeow", e.optString("text"),
            )
            "messages" -> Log.i(TAG, "${e.optJSONArray("messages")?.length() ?: 0} messages${if (e.optBoolean("history")) " (history)" else ""}")
            else -> Log.i(TAG, "event: $type" + (e.optString("error").takeIf { it.isNotEmpty() }?.let { ": $it" } ?: ""))
        }
        when (type) {
            // Linking is choosing to read directly.
            "linked" -> {
                prefs(context).edit().putBoolean("linked", true).putString("phone", e.optString("phone"))
                    .remove("problem").remove("declined").apply()
                pairing = false
                linkedNow.value = true
                setDirect(context, true)
            }
            "pair_error" -> {
                pairing = false
                pairError.value = e.optString("error")
            }
            "connected" -> {
                state.value = State.CONNECTED
                if (problem(context) != null) {
                    prefs(context).edit().remove("problem").apply()
                    Jobs.changes.value++
                }
                worker.execute { downloadPending(context) }
            }
            "disconnected" -> when {
                linked(context) -> state.value = State.OFFLINE
                // The code can't be typed any more: a new one is needed.
                pairing -> {
                    pairing = false
                    pairError.value = DROPPED
                }
            }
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
            // The chats there are, from linking: offered in "להוסיף", and found by fetchHistory.
            "chats" -> {
                val chats = e.optJSONArray("chats") ?: JSONArray()
                for (i in 0 until chats.length()) {
                    val c = chats.getJSONObject(i)
                    rememberChat(context, c.optString("chat"), c.optString("name"), c.optString("phone"), c.optBoolean("group"))
                    Chats.saw(context, c.optString("name"), c.optBoolean("group"), c.optLong("time"))
                }
                worker.execute { fetchWaiting(context) }
                Jobs.changes.value++
            }
            // All of a person's history asked for is in: summarized together.
            "history_done" -> fetches.remove(e.optString("chat"))?.let { f ->
                Log.i(TAG, "history in: ${e.optInt("count")} messages" + if (e.has("error")) " (stopped: ${e.optString("error")})" else "")
                fetched(context, f)
            }
        }
    }

    /** New messages: followed chats' into their chat, to be summarized once
     *  the chat goes quiet; others' aren't kept (their chat is only offered in
     *  "להוסיף"). `history`: asked for (fetchHistory), into that person's chat. */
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
            val id = first.optString("chat")
            rememberChat(context, id, name, first.optString("phone"), group)
            val asked = if (history) fetches[id] else null
            val person = asked?.person ?: followed(settings, name, first.optString("phone"))
            val messages = chat.flatMap { toMessages(it, person, history) }
            if (person == null) {
                if (!history) Chats.saw(context, name, group, messages.maxOfOrNull { it.time } ?: continue)
                continue
            }
            if (history) {
                // To summarize again: kept until all is in, then replaces what's saved.
                if (asked?.redo == true) asked.got += messages
                else fetch = Chats.addHistory(context, person, group, messages).any(::waiting) || fetch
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
        // A chat whose history waited for it may be known now.
        if (!history) worker.execute { fetchWaiting(context) }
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
        val forwarded = o.optBoolean("forwarded")
        fun message(t: String, voice: VoiceNote? = null, note: MediaNote? = null) =
            ChatMessage(time, sender, t, voice, note, history = history, linked = true, forwarded = forwarded)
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
                    file != null && !Chats.canRead(file) -> Chats.UNSUPPORTED
                    else -> null
                }
                listOfNotNull(
                    message("📄 " + (file ?: "מסמך"), note = MediaNote("document", file, source = media, error = error)),
                    text.takeIf { it.isNotEmpty() }?.let { ChatMessage(time + 1, sender, it, history = history, linked = true, forwarded = forwarded) },
                )
            }
            // Watched if short (Chats.MAX_VIDEO_SECONDS): its sound and middle frame.
            "video" -> {
                val s = o.optInt("seconds")
                listOf(message(
                    "🎥 סרטון" + (if (s > 0) " (${s / 60}:${"%02d".format(s % 60)})" else "") + (if (text.isNotEmpty()) ": $text" else ""),
                    note = MediaNote(
                        "video", text.ifEmpty { null }, source = media,
                        error = when {
                            media == null -> "הסרטון לא זמין"
                            s > Chats.MAX_VIDEO_SECONDS -> Chats.VIDEO_TOO_LONG
                            else -> null
                        },
                    ),
                ))
            }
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
                media != null -> media.source!! to File(
                    Chats.mediaDir(context),
                    "${m.time}-" + when {
                        media.isImage -> "whatsapp.jpg"
                        media.isVideo -> "whatsapp.mp4"
                        else -> media.name?.let(::safe) ?: "whatsapp.pdf"
                    },
                )
                else -> continue
            }
            val error = try {
                Wa.download(source.removePrefix(SOURCE), file.path)
                fetched++
                null
            } catch (e: Exception) {
                Log.w(TAG, "couldn't fetch a ${if (voice != null) "voice message" else media?.kind}: ${e.message}")
                when {
                    e.message?.startsWith("gone:") == true || System.currentTimeMillis() - m.time > FETCH_GIVE_UP_MS -> when {
                        voice != null -> "ההודעה הקולית כבר לא זמינה בוואטסאפ"
                        media?.isVideo == true -> "הסרטון כבר לא זמין בוואטסאפ"
                        else -> "הקובץ כבר לא זמין בוואטסאפ"
                    }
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
     *  (Israel, the app's country) → "972501234567"; null if it isn't one.
     *  Israel's leading 0 doesn't stay after the code ("+972 (0)50…"). */
    fun international(phone: String): String? {
        var d = phone.filter { it.isDigit() }
        val plus = phone.trim().startsWith("+")
        if (!plus && d.startsWith("00")) d = d.drop(2)
        else if (!plus && d.startsWith("0")) d = "972" + d.drop(1)
        if (d.startsWith("9720")) d = "972" + d.drop(4)
        return d.takeIf { it.length >= (if (plus) 8 else 10) }
    }

    /** "+972 50-123-4567": the number a code is for, to check before typing it. */
    fun display(number: String): String =
        if (number.startsWith("972") && number.length == 12) "+972 ${number.substring(3, 5)}-${number.substring(5, 8)}-${number.substring(8)}"
        else "+$number"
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
