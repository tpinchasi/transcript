package io.github.tpinchasi.calltranscripts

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
 * Saves the messages of followed WhatsApp chats (Settings.autoContacts)
 * from WhatsApp's notifications — WhatsApp has no other way in. Its
 * notifications are MessagingStyle: each lists the chat's unread messages
 * with sender and time, so a message is seen even if one notification is
 * missed (Chats.add skips repeats).
 *
 * What it can't see: messages that never make a notification (the chat
 * is open on the phone, the chat is muted) and replies typed in WhatsApp
 * itself. Voice messages arrive as "🎤 Voice message (0:12)"; their audio
 * is found and transcribed afterwards (Chats.matchVoiceFiles), with the
 * summary that follows when the chat goes quiet (ChatSummaryJob).
 */
class WhatsAppListener : NotificationListenerService() {
    companion object {
        private const val TAG = "WhatsAppListener"
        private val PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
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

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in PACKAGES) return
        try {
            handle(sbn)
        } catch (e: Exception) {
            Log.e(TAG, "couldn't read a notification", e)
        }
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
        val settings = Settings.load(this)
        val name = settings.contactFor(title) ?: run {
            Chats.saw(this, title, group)
            return
        }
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
        val added = Chats.add(this, name, group, messages)
        // Chats followed "quietly" (Settings.quietChats): saved, then the
        // notification is taken away, as if the chat were muted in WhatsApp
        // (a muted chat sends no notifications, so nothing could be saved).
        if (name in settings.quietChats) cancelNotification(sbn.key)
        if (added.isEmpty()) return
        for (m in added) pictures[Triple(m.time, m.sender, m.text)]?.let { savePicture(name, m, it) }
        Jobs.changes.value++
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
