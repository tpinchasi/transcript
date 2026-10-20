package io.github.tpinchasi.perfectspouse

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** "להפסיק לקרוא ולמחוק" on a service's notification: its SMS and emails
 *  aren't read any more, by the name shown (Settings.ignoredSenders; undone
 *  in Settings), and what was kept from it is deleted (People.stopReading). */
class BlockSender : BroadcastReceiver() {
    companion object {
        const val EXTRA_SENDER = "sender"
        const val EXTRA_NOTIFICATION = "notification"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val sender = intent.getStringExtra(EXTRA_SENDER) ?: return
        People.stopReading(context, sender)
        intent.getIntExtra(EXTRA_NOTIFICATION, 0).takeIf { it != 0 }?.let { context.getSystemService(NotificationManager::class.java).cancel(it) }
        Jobs.changes.value++
        Toast.makeText(context, "לא נקרא יותר מ-" + Dates.bidi(sender) + ", ומה שנשמר נמחק. אפשר לחזור לקרוא בהגדרות.", Toast.LENGTH_LONG).show()
    }
}
