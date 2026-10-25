package io.github.tpinchasi.perfectspouse

import android.app.Notification
import android.service.notification.StatusBarNotification

/**
 * Emails, read from Gmail's notifications (MessageListener), with the
 * notification access the app already has: no Google sign-in, so no
 * restricted Gmail scope (ROADMAP.md). A new email's notification has the
 * sender's name (as Gmail shows it, not the address), the subject, and the
 * first lines of the email; attachments aren't there.
 *
 * From the people followed (by the name shown), every email, into their
 * timeline. From anyone else, as a service's SMS (Sms.kt): only an
 * appointment, a payment or a deadline, never an ad; and never from a sender
 * the user blocked, by name (Settings.ignoredSenders: "AliExpress" writes
 * from a new address each time, under the same name).
 */
object Mail {
    val PACKAGES = setOf("com.google.android.gm")

    data class Email(val time: Long, val sender: String, val subject: String, val body: String) {
        /** As kept: the subject, then the first lines. */
        val text: String get() = listOf(subject, body).filter { it.isNotBlank() }.joinToString("\n")
    }

    private const val MARKS = "‎‏‪‫‬‭‮⁦⁧⁨⁩"
    /** Padding after the subject that only fills the inbox's preview line:
     *  Airbnb's hundreds of joiners, figure spaces and soft hyphens (25.10.2026). */
    private val INVISIBLE = Regex("[\u034F\u00AD\u200B-\u200D\u2060\uFEFF]")
    private val SPACES = Regex("[\\s\u00A0\u2007\u202F]+")

    /** `text` without invisible characters, each line's spaces as one, and no empty lines. */
    fun clean(text: String): String = text.filterNot { it in MARKS }.replace(INVISIBLE, "").lines()
        .map { it.replace(SPACES, " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    /** A new email, from one of Gmail's notifications; null for the rest
     *  (the summary of several, "sending…", a failure). */
    fun read(sbn: StatusBarNotification): Email? {
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        if (n.category != null && n.category != Notification.CATEGORY_EMAIL) return null
        val e = n.extras
        fun text(key: String) = e.getCharSequence(key)?.toString()?.let(::clean).orEmpty()
        val sender = text(Notification.EXTRA_TITLE).ifEmpty { return null }
        val subject = text(Notification.EXTRA_TEXT)
        // The expanded text: the subject, then the start of the email.
        val body = text(Notification.EXTRA_BIG_TEXT).removePrefix(subject).trim()
        if (subject.isEmpty() && body.isEmpty()) return null
        return Email(n.`when`.takeIf { it > 0 } ?: sbn.postTime, sender, subject, body)
    }

    /** Whether an email from someone not followed is worth a reminder: as a service's SMS. */
    fun worthReading(email: Email): Boolean = Sms.worthReading(email.text)
}
