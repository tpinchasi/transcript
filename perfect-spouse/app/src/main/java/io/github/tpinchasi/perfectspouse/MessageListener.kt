package io.github.tpinchasi.perfectspouse

import android.app.Notification
import android.app.Person
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Saves messages from notifications: WhatsApp's, and the SMS app's (Sms.kt).
 *
 * WhatsApp: the messages of followed chats (Settings.autoContacts); others'
 * aren't kept (only their names, to offer them in "להוסיף"). Its
 * notifications are MessagingStyle: each lists the chat's unread messages
 * with sender and time, so a message is seen even if one notification is
 * missed (Chats.add skips repeats).
 *
 * What it can't see: messages that never make a notification (the chat
 * is open on the phone, the chat is muted) and replies typed in WhatsApp
 * itself. Voice messages arrive as "🎤 Voice message (0:12)"; their audio
 * is found and transcribed afterwards (Chats.matchVoiceFiles), with the
 * summary that follows when the chat goes quiet (ChatSummaryJob).
 *
 * With WhatsApp linked (WhatsAppLink), its messages come from there, all of
 * them: its notifications only wake the link up. SMS still come from here.
 */
class MessageListener : NotificationListenerService() {
    companion object {
        private const val TAG = "MessageListener"
        private val PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
        /** A service's SMS stands alone: summarized a minute after it came
         *  (more may follow, as in "your appointment… / to confirm, reply 1"). */
        private const val SERVICE_QUIET_MS = 60_000L

        @Volatile private var connected: MessageListener? = null

        /** Someone was just added: read the messages already showing again,
         *  so theirs are saved now rather than from the next one on. */
        fun rescan() {
            connected?.let { l -> l.handler.post { l.readShowing() } }
        }
        /** Wait for WhatsApp to download a voice message (and for more to
         *  come) before transcribing. */
        private const val VOICE_DELAY_MS = 60_000L
        /** "Family (3 messages)", "דנה (2 הודעות)". */
        private val COUNT_SUFFIX = Regex("""\s*\(\d+[^)]*\)\s*$""")
        private const val DIRECTION_MARKS = "‎‏‪‫‬‭‮⁨⁩"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val transcribeVoice = Runnable {
        // Needs battery "Unrestricted" to start from the background; if
        // Android refuses, the voice messages are done with the next summary.
        runCatching { TranscribeService.chat(this, null) }
            .onFailure { Log.w(TAG, "can't start transcribing voice messages", it) }
    }

    /** Connected (first time, after an update or a restart): the messages
     *  already showing may have come while it wasn't — read them too. Those
     *  saved before are skipped (Chats.add). */
    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = this
        readShowing()
        runCatching { People.pruneHistory(this) }
        WhatsAppLink.start(this)
    }

    private fun readShowing() {
        runCatching { activeNotifications }.getOrNull()?.forEach(::onNotificationPosted)
    }

    /** Notification access was turned off (or Android stopped the listener):
     *  messages from the people followed aren't saved any more. */
    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (connected === this) connected = null
        if (Settings.load(this).anyAuto && !Health.ok(this, Health.Item.WHATSAPP)) {
            Health.notifyProblem(this, Health.Item.WHATSAPP, "ההודעות מוואטסאפ, SMS ומייל לא מגיעות", "ללחוץ כדי לאפשר שוב — לוקח חצי דקה")
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // The Phone app's call going on (not WhatsApp's): who it's with (PhoneCalls).
        if (sbn.notification.category == Notification.CATEGORY_CALL && sbn.packageName !in PACKAGES) {
            runCatching { PhoneCalls.saw(this, sbn) }
            return
        }
        if (sbn.packageName !in PACKAGES && sbn.packageName !in Sms.PACKAGES && sbn.packageName !in Mail.PACKAGES) return
        try {
            when (sbn.packageName) {
                in Sms.PACKAGES -> handleSms(sbn)
                in Mail.PACKAGES -> handleMail(sbn)
                else -> handle(sbn)
            }
        } catch (e: Exception) {
            Log.e(TAG, "couldn't read a notification", e)
        }
    }

    /**
     * An SMS: from someone followed, into their timeline (with their
     * WhatsApp messages); from a service, only an appointment or a deadline
     * (Sms.worthReading), into the service's own list. The messaging apps
     * show MessagingStyle notifications like WhatsApp's; older ones just a
     * title and a text.
     */
    private fun handleSms(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        // Group texts: not handled (no one subject).
        if (extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) return
        @Suppress("DEPRECATION")
        val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (bundles == null && n.category != Notification.CATEGORY_MESSAGE) return
        // Android 15 hid it ("sensitive": see Sms.kt): nothing to read.
        val title = chatName(extras, false) ?: return
        val me = person(extras, Notification.EXTRA_MESSAGING_PERSON)?.name?.toString()
        val messages = bundles?.mapNotNull { b ->
            if (b !is Bundle) return@mapNotNull null
            val text = b.getCharSequence("text")?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val sender = (person(b, "sender_person")?.name ?: b.getCharSequence("sender"))?.toString()
                ?.filterNot { it in DIRECTION_MARKS }?.trim()
                ?.takeIf { it.isNotEmpty() && it != me }
            ChatMessage(b.getLong("time"), sender, text, sms = true)
        } ?: listOfNotNull(
            (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
                ?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { ChatMessage(sbn.postTime, title, it, sms = true) },
        )
        if (messages.isEmpty()) return
        // Who sent it: a saved contact links to it (see Sms.isService).
        val lastSender = (bundles?.lastOrNull() as? Bundle)?.let { person(it, "sender_person") }
        val settings = Settings.load(this)
        val person = settings.contactFor(title)
        val service = Sms.isService(title, lastSender?.uri, known = lastSender != null)
        // Not followed: only the sender's name, to offer it in "להוסיף".
        if (person == null) Chats.smsSaw(this, title, service)
        // How the messaging app described the sender (no numbers, no text):
        // to see why one was taken for a contact or a service.
        Log.i(TAG, "SMS sender: person=${lastSender != null} link=${lastSender?.uri?.substringBefore(':') ?: "none"} service=$service")
        // What was decided, never what the message says.
        val added = when {
            // Followed: everything, but a service's ads; a followed service stays a service.
            person != null -> Chats.add(this, person, false, if (service) messages.filterNot { Sms.isAd(it.text) } else messages, service = service)
            !service -> {
                Log.i(TAG, "SMS from a contact not followed: not read")
                return
            }
            !settings.smsReminders || title in settings.ignoredSenders -> {
                Log.i(TAG, "SMS from $title: SMS reminders off for it")
                return
            }
            else -> messages.filter { it.sender != null && Sms.worthReading(it.text) }
                .takeIf { it.isNotEmpty() }?.let { Chats.add(this, title, false, it, service = true) } ?: run {
                    Log.i(TAG, "SMS from $title: nothing to remind of")
                    return
                }
        }
        Log.i(TAG, "SMS from ${person ?: title}: ${added.size} saved")
        if (added.isEmpty()) return
        Jobs.changes.value++
        val name = person ?: title
        Chats.load(this, name)?.let { ChatSummaryJob.messagesArrived(this, it, if (service) SERVICE_QUIET_MS else ChatSummaryJob.quietFor(it)) }
    }

    /**
     * An email (Mail.kt): from someone followed, into their timeline, with
     * their messages; from anyone else, only an appointment, a payment or a
     * deadline, into the sender's own list, as a service's SMS. Blocked
     * senders (by name) aren't read.
     */
    private fun handleMail(sbn: StatusBarNotification) {
        val mail = Mail.read(sbn) ?: return
        val settings = Settings.load(this)
        val person = settings.contactFor(mail.sender)
        // The name, to follow them by from "להוסיף".
        if (person == null) Chats.emailSaw(this, mail.sender)
        val message = ChatMessage(mail.time, mail.sender, mail.text, email = true)
        // What was decided, never what the email says.
        val added = when {
            person != null -> Chats.add(this, person, false, listOf(message))
            !settings.emailReminders || mail.sender in settings.ignoredSenders -> {
                Log.i(TAG, "email: reminders from emails off, or the sender blocked")
                return
            }
            Sms.isAd(mail.text) || !Mail.worthReading(mail) -> {
                Log.i(TAG, "email: nothing to remind of")
                return
            }
            else -> Chats.add(this, mail.sender, false, listOf(message), service = true)
        }
        Log.i(TAG, "email: ${added.size} saved" + if (person != null) " (followed)" else " (a service)")
        if (added.isEmpty()) return
        Jobs.changes.value++
        val name = person ?: mail.sender
        Chats.load(this, name)?.let { ChatSummaryJob.messagesArrived(this, it, if (person == null) SERVICE_QUIET_MS else ChatSummaryJob.quietFor(it)) }
    }

    private fun handle(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        // Only chat messages have these (not calls, backups, WhatsApp Web…).
        @Suppress("DEPRECATION")
        val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return
        // A group: said so, or WhatsApp's id for the chat is a group's.
        val group = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION) ||
            listOfNotNull(sbn.tag, n.shortcutId).any { it.endsWith("@g.us") }
        val title = chatName(extras, group) ?: return
        val me = person(extras, Notification.EXTRA_MESSAGING_PERSON)?.name?.toString()
        val pictures = HashMap<Triple<Long, String?, String>, Uri>()
        val messages = bundles.mapNotNull { b ->
            if (b !is Bundle) return@mapNotNull null
            val text = b.getCharSequence("text")?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val sender = (person(b, "sender_person")?.name ?: b.getCharSequence("sender"))?.toString()
                ?.filterNot { it in DIRECTION_MARKS }?.trim()
                ?.takeIf { it.isNotEmpty() && it != me }
            Chats.message(b.getLong("time"), sender, text).also { m ->
                // A picture's preview, if WhatsApp put one in the notification.
                if (m.media?.isImage == true && b.getString("type")?.startsWith("image/") == true) {
                    uri(b)?.let { pictures[Triple(m.time, m.sender, m.text)] = it }
                }
            }
        }
        val settings = Settings.load(this)
        val followed = settings.contactFor(title)
        if (WhatsAppLink.active(this)) {
            WhatsAppLink.wake(this)
            if (followed != null && followed in settings.quietChats) cancelNotification(sbn.key)
            return
        }
        val name = followed ?: run {
            // Not followed: only its name, to offer it in "להוסיף".
            Chats.saw(this, title, group)
            return
        }
        val added = Chats.add(this, name, group, messages)
        // Chats followed "quietly" (Settings.quietChats): saved, then the
        // notification is taken away, as if the chat were muted in WhatsApp
        // (a muted chat sends no notifications, so nothing could be saved).
        if (name in settings.quietChats) cancelNotification(sbn.key)
        if (added.isEmpty()) return
        for (m in added) pictures[Triple(m.time, m.sender, m.text)]?.let { savePicture(name, m, it) }
        Jobs.changes.value++
        if (added.any { it.voice != null || it.media != null } && !WhatsAppFolder.canRead(this)) {
            Health.notifyProblem(
                this, Health.Item.FILES, "הודעה קולית ממתינה",
                "כדי לשמוע אותה (ולקרוא תמונות ומסמכים) צריך לאפשר גישה לקבצים.",
            )
        }
        if (settings.whatsAppAutoSummary) {
            // Summarized (voice messages too) once the chat goes quiet.
            Chats.load(this, name)?.let { ChatSummaryJob.messagesArrived(this, it) }
        } else if (added.any { it.voice != null }) {
            handler.removeCallbacks(transcribeVoice)
            handler.postDelayed(transcribeVoice, VOICE_DELAY_MS)
        }
    }

    /** The chat's name: the group's, or the contact's. Some WhatsApp
     *  versions title a group's notification "Group: Sender" (or "Sender @
     *  Group") instead of giving the group's name. */
    private fun chatName(extras: Bundle, group: Boolean): String? {
        fun clean(s: CharSequence?) = s?.toString()?.filterNot { it in DIRECTION_MARKS }?.replace(COUNT_SUFFIX, "")?.trim()?.takeIf { it.isNotEmpty() }
        clean(extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))?.let { return it }
        val title = clean(extras.getCharSequence(Notification.EXTRA_TITLE)) ?: return null
        if (!group) return title
        return when {
            ": " in title -> clean(title.substringBefore(": "))
            " @ " in title -> clean(title.substringAfter(" @ "))
            else -> title
        }
    }

    /** Copies a picture's preview from the notification, if Android lets
     *  the app read it; else the picture is found among WhatsApp's files. */
    private fun savePicture(name: String, m: ChatMessage, uri: Uri) {
        try {
            val file = "${m.time}-notification.jpg"
            contentResolver.openInputStream(uri)?.use { input ->
                java.io.File(Chats.mediaDir(this), file).outputStream().use { input.copyTo(it) }
            } ?: return
            Chats.updateMessage(this, name, m) { it.copy(media = it.media?.copy(source = "notification:$uri", file = file)) }
        } catch (e: Exception) {
            Log.i(TAG, "can't read the picture in the notification: ${e.message}")
        }
    }

    private fun uri(b: Bundle): Uri? =
        if (Build.VERSION.SDK_INT >= 33) b.getParcelable("uri", Uri::class.java)
        else @Suppress("DEPRECATION") b.getParcelable("uri")

    private fun person(b: Bundle, key: String): Person? =
        if (Build.VERSION.SDK_INT >= 33) b.getParcelable(key, Person::class.java)
        else @Suppress("DEPRECATION") b.getParcelable(key)
}
