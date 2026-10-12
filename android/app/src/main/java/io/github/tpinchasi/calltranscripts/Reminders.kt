package io.github.tpinchasi.calltranscripts

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log

/**
 * Notifications for reminders with a due time (ChatTask.due): an alarm per
 * open reminder, which [ReminderReceiver] turns into a notification with a
 * Done button. Alarms are exact if the user allowed "Alarms & reminders",
 * else Android may deliver them a few minutes late. They don't survive a
 * restart, so BootReceiver sets them again.
 */
object Reminders {
    private const val TAG = "Reminders"
    const val CHANNEL = "reminders"
    const val ACTION_FIRE = "io.github.tpinchasi.calltranscripts.REMINDER"
    const val ACTION_DONE = "io.github.tpinchasi.calltranscripts.REMINDER_DONE"
    const val EXTRA_CHAT = "chat"
    const val EXTRA_ID = "id"

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH),
        )
    }

    private fun intent(context: Context, action: String, chat: String, id: Long) =
        Intent(context, ReminderReceiver::class.java)
            .setAction(action)
            // Distinct data per reminder, so each gets its own PendingIntent.
            .setData(Uri.parse("reminder://$id"))
            .putExtra(EXTRA_CHAT, chat)
            .putExtra(EXTRA_ID, id)

    private fun alarm(context: Context, chat: String, id: Long, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, 0, intent(context, ACTION_FIRE, chat, id), flags or PendingIntent.FLAG_IMMUTABLE)

    /** Sets alarms for the open reminders in `after` that are due later,
     *  and cancels the rest of `before`'s. */
    fun sync(context: Context, chat: String, before: List<ChatTask>, after: List<ChatTask>) {
        val am = context.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        val wanted = after.filter { !it.done && it.due != null && it.due > now }
        for (t in before + after) {
            if (wanted.none { it.id == t.id }) {
                alarm(context, chat, t.id, PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it); it.cancel() }
            }
        }
        for (t in wanted) {
            val pi = alarm(context, chat, t.id, PendingIntent.FLAG_UPDATE_CURRENT)!!
            try {
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.due!!, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.due!!, pi)
                }
            } catch (e: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.due!!, pi)
            }
        }
    }

    /** After a restart: set every chat's alarms again. */
    fun rescheduleAll(context: Context) {
        Chats.all(context).forEach { sync(context, it.name, emptyList(), it.tasks) }
    }

    fun notify(context: Context, chat: String, task: ChatTask) {
        createChannel(context)
        val open = PendingIntent.getActivity(
            context, task.id.toInt(),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_CHAT, chat),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val done = PendingIntent.getBroadcast(
            context, 0, intent(context, ACTION_DONE, chat, task.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(task.what)
            .setContentText(
                when {
                    task.at != null -> "📅 " + when (task.timed) {
                        true -> java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
                        false -> java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
                    }.format(java.time.Instant.ofEpochMilli(task.at).atZone(java.time.ZoneId.systemDefault())) + " · $chat"
                    task.who.isNotEmpty() -> "${task.who} · $chat"
                    else -> chat
                },
            )
            .setStyle(Notification.BigTextStyle().bigText(task.what))
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Done", done).build())
            .build()
        context.getSystemService(NotificationManager::class.java).notify(notificationId(task.id), n)
    }

    fun notificationId(id: Long) = 4_000_000 + (id.hashCode() and 0xFFFFF)
}

/** A reminder's alarm went off, or its notification's Done was tapped. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val chat = intent.getStringExtra(Reminders.EXTRA_CHAT) ?: return
        val id = intent.getLongExtra(Reminders.EXTRA_ID, 0)
        val task = Chats.load(context, chat)?.tasks?.firstOrNull { it.id == id } ?: return
        when (intent.action) {
            Reminders.ACTION_FIRE -> if (!task.done) Reminders.notify(context, chat, task)
            Reminders.ACTION_DONE -> {
                Chats.setTask(context, chat, task, true)
                context.getSystemService(NotificationManager::class.java).cancel(Reminders.notificationId(id))
                Jobs.changes.value++
            }
        }
        Log.i("ReminderReceiver", "${intent.action} $chat")
    }
}
