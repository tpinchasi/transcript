package io.github.tpinchasi.perfectspouse

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** "להפסיק לנטר" on a service's notification: its SMS and emails
 *  aren't read any more, by the name shown (Settings.ignoredSenders; undone
 *  in Settings), and what was kept from it is deleted (People.stopReading). */
class BlockSender : BroadcastReceiver() {
    companion object {
        const val EXTRA_SENDER = "sender"
        const val EXTRA_NOTIFICATION = "notification"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val sender = intent.getStringExtra(EXTRA_SENDER) ?: return
        intent.getIntExtra(EXTRA_NOTIFICATION, 0).takeIf { it != 0 }?.let { context.getSystemService(NotificationManager::class.java).cancel(it) }
        Toast.makeText(context, "לא נקרא יותר הודעות מ-" + Dates.bidi(sender), Toast.LENGTH_LONG).show()
        // Deleting is files and locks: not on the main thread (PersonScreen's hung there, 8.11.2026).
        val done = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                People.stopReading(app, sender)
                Jobs.changes.value++
            } finally {
                done.finish()
            }
        }.start()
    }
}
