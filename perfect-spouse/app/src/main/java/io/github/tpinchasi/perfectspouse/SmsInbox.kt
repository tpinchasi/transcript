package io.github.tpinchasi.perfectspouse

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * The phone's SMS, read on demand (READ_SMS) when the user brings in what was
 * said before they added someone (CatchUp). New SMS still come from the
 * messaging app's notifications (MessageListener); this is only for the past,
 * which notifications can't give.
 *
 * An SMS is matched to a person by number (the one picked from the contacts,
 * Settings.phones; the app doesn't read the contacts), and to a service by
 * its sender name ("Maccabi") or short code, which is also its address.
 */
object SmsInbox {
    private const val TAG = "SmsInbox"
    private const val MARKS = "‎‏‪‫‬‭‮⁦⁧⁨⁩"

    fun canRead(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** A number's last 9 digits: the same however it's written ("+972 50-…", "050…"). */
    private fun key(s: String): String? = s.filter { it.isDigit() }.takeIf { d -> d.length >= 7 && s.none { it.isLetter() } }?.takeLast(9)

    /** Whether an SMS's `address` is `name`'s: the name itself (a sender
     *  name, a short code, a number not in the contacts), or one of `numbers`. */
    fun matches(address: String, name: String, numbers: Collection<String>): Boolean {
        val a = address.filterNot { it in MARKS }.trim()
        if (a.isEmpty()) return false
        if (a.equals(name.filterNot { it in MARKS }.trim(), ignoreCase = true)) return true
        val k = key(a) ?: return false
        return (numbers + name).any { key(it) == k }
    }

    /** Whether `name`'s SMS can be found: a service (its name is its
     *  address), a number, or someone whose number is known. */
    fun canFind(name: String, numbers: Collection<String>, service: Boolean): Boolean =
        service || numbers.isNotEmpty() || key(name) != null

    /** `name`'s SMS from `since` (epoch ms), both ways, oldest first. */
    fun messages(context: Context, name: String, numbers: Collection<String>, since: Long): List<ChatMessage> {
        if (!canRead(context)) return emptyList()
        val out = mutableListOf<ChatMessage>()
        try {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.DATE, Telephony.Sms.BODY, Telephony.Sms.TYPE),
                "${Telephony.Sms.DATE} >= ?", arrayOf(since.toString()), "${Telephony.Sms.DATE} ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val address = c.getString(0) ?: continue
                    val body = c.getString(2)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    if (!matches(address, name, numbers)) continue
                    val sender = when (c.getInt(3)) {
                        Telephony.Sms.MESSAGE_TYPE_INBOX -> name
                        Telephony.Sms.MESSAGE_TYPE_SENT -> null
                        else -> continue  // drafts, unsent
                    }
                    out += ChatMessage(c.getLong(1), sender, body, sms = true, history = true)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "can't read SMS", e)
        }
        return out
    }
}
