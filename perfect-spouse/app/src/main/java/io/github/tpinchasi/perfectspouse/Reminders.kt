package io.github.tpinchasi.perfectspouse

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
import java.time.LocalDate

/**
 * Notifications for reminders with a due time (ChatTask.due): an alarm per
 * open reminder of the user's own (see [isMine]) and per event, which
 * [ReminderReceiver] turns into a notification with "בוצע" and "בעוד שעה".
 * Others' tasks ("Dana: bring the cake") are listed, never rung. Alarms are
 * exact (USE_EXACT_ALARM, granted at install; in the Google Play version,
 * SCHEDULE_EXACT_ALARM, which the user allows: until then, about on time);
 * they don't survive a restart, so BootReceiver sets them again, as it does
 * once exact alarms are allowed.
 */
object Reminders {
    private const val TAG = "Reminders"
    const val CHANNEL = "reminders"
    const val ACTION_FIRE = "io.github.tpinchasi.perfectspouse.REMINDER"
    const val ACTION_DONE = "io.github.tpinchasi.perfectspouse.REMINDER_DONE"
    const val ACTION_SNOOZE = "io.github.tpinchasi.perfectspouse.REMINDER_SNOOZE"
    const val EXTRA_CHAT = "chat"
    const val EXTRA_ID = "id"
    const val SNOOZE_MS = 60 * 60_000L

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "תזכורות", NotificationManager.IMPORTANCE_HIGH),
        )
    }

    /** Whether a reminder is the user's to do: theirs by name ("אני", "Me",
     *  their own name), or nobody's in particular; and every event. */
    fun isMine(t: ChatTask, owner: String): Boolean = t.event || isMine(t.who, owner)

    /** Whether `who` (a reminder's) is the user: by name, or nobody's in particular. */
    fun isMine(who: String, owner: String): Boolean {
        val w = who.trim()
        if (w.isEmpty() || w in setOf("אני", "Me", "me", "I")) return true
        val me = owner.trim()
        return me.isNotEmpty() && (w == me || w.substringBefore(' ') == me.substringBefore(' '))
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

    /** Sets alarms for the user's open reminders in `after` that are due
     *  later, and cancels the rest of `before`'s. */
    fun sync(context: Context, chat: String, before: List<ChatTask>, after: List<ChatTask>) {
        val am = context.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        val owner = MyVoice.load(context).name
        // What's for an event is reminded of with it (Chats.eventFor), not on its own.
        val wanted = after.filter { !it.done && it.due != null && it.due > now && isMine(it, owner) && Chats.eventOf(it, after)?.done != false }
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
        // Their events in the user's calendar, if they go there, follow too.
        CalendarSync.later(context, chat)
    }

    /** After a restart, or the user's name changed: set every person's alarms again. */
    fun rescheduleAll(context: Context) {
        Chats.all(context).forEach { sync(context, it.name, it.tasks, it.tasks) }
    }

    /** "אשתי · בשיחה היום", "אמא · בוואטסאפ אתמול", "Maccabi · ב-SMS היום";
     *  `via` from Chats.via. */
    fun origin(chat: String, task: ChatTask, via: String): String = when {
        chat == SELF -> "תזכורת שלך"
        else -> Dates.bidi(chat) + " · " + if (task.source == MANUAL) "תזכורת שלך" else "$via ${Dates.day(task.from)}"
    }

    const val MANUAL = "manual"

    /** The user's own reminders, about no one followed (VoiceReminder): kept
     *  as a chat of their own, not shown among the people. */
    const val SELF = "התזכורות שלי"

    private val HE_MONTHS = listOf("ינואר", "פברואר", "מרץ", "אפריל", "מאי", "יוני", "יולי", "אוגוסט", "ספטמבר", "אוקטובר", "נובמבר", "דצמבר")

    /**
     * What the summary it came from says about it, beyond its own words: the
     * summary's sentence that names the same day ("…לאיילת ב-20/11, בפארק"),
     * which often has what the reminder's line left out (the place). Null if
     * none does, or it came from a call (its summary isn't the chat's).
     */
    fun details(chat: Chat?, task: ChatTask): String? {
        val time = task.at ?: task.due ?: return null
        if (task.source.startsWith("call:")) return null
        val summary = chat?.summaries?.lastOrNull { task.from >= it.from && task.to <= it.to } ?: return null
        val d = Dates.zoned(time).toLocalDate()
        val day = d.dayOfMonth
        val month = d.monthValue
        val forms = listOf(
            "$day/$month", "%02d/%02d".format(day, month), "$day.$month", "%02d.%02d".format(day, month),
            "$day ב${HE_MONTHS[month - 1]}", "$day ל${HE_MONTHS[month - 1]}", "$day ${HE_MONTHS[month - 1]}", d.toString(),
        ).map { Regex("""(?<![\d/.])""" + Regex.escape(it) + """(?![\d.]*\d)""") }
        val parsed = Summaries.parse(summary.text)
        val sentences = (parsed.short.split(Regex("""(?<=[.!?])\s+""")) + parsed.points).map { it.trim() }.filter { it.isNotEmpty() }
        return sentences.firstOrNull { s -> forms.any { it.containsMatchIn(s) } && !Chats.sameNote(s, task.what) }
    }

    fun notify(context: Context, chat: String, task: ChatTask) {
        createChannel(context)
        val c = Chats.load(context, chat)
        val via = Chats.via(c, task)
        val more = details(c, task)
        // An event's: what's for it ("להביא בגדי ים, מגבת ובגדים להחלפה").
        val parts = c?.tasks?.let { Chats.parts(task, it) }.orEmpty().filter { !it.done }.map { "• " + it.what }
        val open = PendingIntent.getActivity(
            context, task.id.toInt(),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_REMINDER, task.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun action(a: String) = PendingIntent.getBroadcast(
            context, 0, intent(context, a, chat, task.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.launcher_bg))
            .setAutoCancel(true)
            .setContentIntent(open)
            .setCategory(if (task.event) Notification.CATEGORY_EVENT else Notification.CATEGORY_REMINDER)
        if (task.at != null) {
            // An event: "היום: החתונה של דני" / "מחר: …" (the evening before an early one).
            val day = Dates.zoned(task.at).toLocalDate()
            val title = when (day) {
                LocalDate.now() -> "היום: "
                LocalDate.now().plusDays(1) -> "מחר: "
                else -> Dates.dayTitle(task.at) + ": "
            } + task.what
            b.setContentTitle(title)
                .setContentText((if (task.timed) Dates.time(task.at) + " · " else "") + Dates.bidi(chat))
                .setStyle(Notification.BigTextStyle().bigText((listOfNotNull(task.what, more) + parts).joinToString("\n")))
        } else {
            b.setContentTitle(task.what)
                .setContentText(origin(chat, task, via))
                .setStyle(Notification.BigTextStyle().bigText(listOfNotNull(task.what, more, origin(chat, task, via)).joinToString("\n")))
                .addAction(Notification.Action.Builder(null, "בוצע", action(ACTION_DONE)).build())
                .addAction(Notification.Action.Builder(null, "בעוד שעה", action(ACTION_SNOOZE)).build())
        }
        context.getSystemService(NotificationManager::class.java).notify(notificationId(task.id), b.build())
    }

    fun notificationId(id: Long) = 4_000_000 + (id.hashCode() and 0xFFFFF)
}

/** A reminder's alarm went off, or its notification's "בוצע"/"בעוד שעה" was tapped. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val chat = intent.getStringExtra(Reminders.EXTRA_CHAT) ?: return
        val id = intent.getLongExtra(Reminders.EXTRA_ID, 0)
        val task = Chats.load(context, chat)?.tasks?.firstOrNull { it.id == id } ?: return
        val nm = context.getSystemService(NotificationManager::class.java)
        when (intent.action) {
            // One for an event (set before it went with it) rings with the event.
            Reminders.ACTION_FIRE -> if (!task.done && Chats.load(context, chat)?.let { Chats.eventOf(task, it.tasks) }?.done != false) {
                Reminders.notify(context, chat, task)
            }
            Reminders.ACTION_DONE -> {
                Chats.setTask(context, chat, task, true)
                nm.cancel(Reminders.notificationId(id))
            }
            Reminders.ACTION_SNOOZE -> {
                Chats.setDue(context, chat, task, System.currentTimeMillis() + Reminders.SNOOZE_MS)
                nm.cancel(Reminders.notificationId(id))
            }
        }
        Jobs.changes.value++
        Log.i("ReminderReceiver", "${intent.action} $chat")
    }
}
