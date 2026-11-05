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
 * [ReminderReceiver] turns into a notification with "בוצע" and "בעוד שעה";
 * and a heads-up before an event with a time, or a task whose time was
 * said ([aheadOf]). An event the user quieted rings neither.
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
    /** The heads-up before it, not the reminder itself. */
    const val EXTRA_AHEAD = "ahead"
    const val SNOOZE_MS = 60 * 60_000L

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "תזכורות", NotificationManager.IMPORTANCE_HIGH),
        )
    }

    /** A task past its time: at its hour, or — one with a day and no hour —
     *  once its day is over. A call at 16:20 made a task "for today" (9:00, by
     *  default) late as it was made (28.10.2026). */
    fun late(t: ChatTask, now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Boolean {
        val due = t.due ?: return false
        if (t.done || t.at != null) return false
        if (t.timed) return due < now
        val dayOver = java.time.Instant.ofEpochMilli(due).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return dayOver <= now
    }

    /** Whether a reminder is the user's to do: theirs by name ("אני", "Me",
     *  their own name), or nobody's in particular; and every event. And a
     *  group's for everyone ("כולם") with a day: a deadline the whole group
     *  has is the user's too. A beta tester missed one in a group, with no
     *  reminder (4.11.2026); everyone's without a day, as a question to the
     *  group mostly is (MessageTasks.doer), stay theirs. */
    fun isMine(t: ChatTask, owner: String): Boolean = t.event || isMine(t.who, owner) || everyones(t)

    /** A group's for everyone, with a day not gone yet: the user's too (isMine), shown as everyone's.
     *  Not once its day has gone: in 0.9.39 every group's past ones came up on בית at once, late
     *  (the user, 5.11.2026: tasks they'd seen to "popped back up"). */
    fun everyones(t: ChatTask, now: Long = System.currentTimeMillis()): Boolean =
        t.who.trim() == Chats.EVERYONE && t.due != null &&
            t.due >= java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Whether `who` (a reminder's) is the user: by name, or nobody's in particular. */
    fun isMine(who: String, owner: String): Boolean {
        val w = who.trim()
        if (w.isEmpty() || w in setOf("אני", "Me", "me", "I")) return true
        val me = owner.trim()
        return me.isNotEmpty() && (w == me || w.substringBefore(' ') == me.substringBefore(' '))
    }

    private fun intent(context: Context, action: String, chat: String, id: Long, ahead: Boolean = false) =
        Intent(context, ReminderReceiver::class.java)
            .setAction(action)
            // Distinct data per reminder (and its heads-up), so each gets its own PendingIntent.
            .setData(Uri.parse("reminder://$id" + if (ahead) "/ahead" else ""))
            .putExtra(EXTRA_CHAT, chat)
            .putExtra(EXTRA_ID, id)
            .putExtra(EXTRA_AHEAD, ahead)

    private fun alarm(context: Context, chat: String, id: Long, flags: Int, ahead: Boolean = false): PendingIntent? =
        PendingIntent.getBroadcast(context, 0, intent(context, ACTION_FIRE, chat, id, ahead), flags or PendingIntent.FLAG_IMMUTABLE)

    /**
     * When to give a heads-up before `t`, if at all: an event with a time,
     * its lead (the event's own, or Settings.eventLeadMinutes) before it, if
     * that's after its reminder that morning or the evening before; a task
     * whose time was said (`timed`), its lead (Settings.taskLeadMinutes)
     * before that time. Not for a quieted event, nor a reminder the user set
     * only as when to be reminded ("בעוד שעה").
     */
    internal fun aheadOf(t: ChatTask, settings: Settings): Long? {
        if (t.quiet || !t.timed) return null
        return if (t.event) {
            val lead = t.lead ?: settings.eventLeadMinutes
            if (lead <= 0) null else (t.at!! - lead * 60_000L).takeIf { it > (t.due ?: 0L) }
        } else {
            val lead = t.lead ?: settings.taskLeadMinutes
            if (lead <= 0) null else t.due?.let { it - lead * 60_000L }
        }
    }

    /** Sets alarms for the user's open reminders in `after` that are due
     *  later, and their heads-ups, and cancels the rest of `before`'s. */
    fun sync(context: Context, chat: String, before: List<ChatTask>, after: List<ChatTask>) {
        val am = context.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        val owner = MyVoice.load(context).name
        val settings = Settings.load(context)
        // What's for an event is reminded of with it (Chats.eventFor), not on its own.
        val open = after.filter { !it.done && !it.quiet && isMine(it, owner) && Chats.eventOf(it, after)?.done != false }
        val wanted = open.filter { it.due != null && it.due > now }.associate { it.id to it.due!! }
        val ahead = open.mapNotNull { t -> aheadOf(t, settings)?.takeIf { it > now }?.let { t.id to it } }.toMap()
        for (t in before + after) {
            if (t.id !in wanted) alarm(context, chat, t.id, PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it); it.cancel() }
            if (t.id !in ahead) alarm(context, chat, t.id, PendingIntent.FLAG_NO_CREATE, ahead = true)?.let { am.cancel(it); it.cancel() }
        }
        fun set(at: Long, pi: PendingIntent) {
            try {
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                }
            } catch (e: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        }
        wanted.forEach { (id, at) -> set(at, alarm(context, chat, id, PendingIntent.FLAG_UPDATE_CURRENT)!!) }
        ahead.forEach { (id, at) -> set(at, alarm(context, chat, id, PendingIntent.FLAG_UPDATE_CURRENT, ahead = true)!!) }
        // Their events in the user's calendar, if they go there, follow too;
        // and what's shared with a group (Sharing).
        CalendarSync.later(context, chat)
        Sharing.later(context)
    }

    /** "בעוד שעה", "בעוד שעתיים", "בעוד 15 דק׳". */
    fun inText(minutes: Int): String = "בעוד " + leadText(minutes)

    /** "שעה", "שעתיים", "15 דק׳"; "בלי" for none. */
    fun leadText(minutes: Int): String = when {
        minutes <= 0 -> "בלי"
        minutes == 60 -> "שעה"
        minutes == 120 -> "שעתיים"
        minutes % 60 == 0 -> "${minutes / 60} שעות"
        else -> "$minutes דק׳"
    }

    /** After a restart, or the user's name changed: set every person's alarms again. */
    fun rescheduleAll(context: Context) {
        Chats.all(context).forEach { sync(context, it.name, it.tasks, it.tasks) }
    }

    /** "אשתי · בשיחה היום", "אמא · בוואטסאפ אתמול", "Maccabi · ב-SMS היום";
     *  `via` from Chats.via. */
    fun origin(chat: String, task: ChatTask, via: String): String = when {
        chat == SELF -> "תזכורת שלך"
        // Shared in a group (Sharing): the group, and who added it.
        task.source.startsWith("share:") -> Dates.bidi(chat) + task.source.removePrefix("share:").takeIf { it.isNotBlank() }?.let { " · " + Dates.bidi(it) }.orEmpty()
        else -> Dates.bidi(chat) + " · " + if (task.source == MANUAL) "תזכורת שלך" else "$via ${Dates.day(task.from)}"
    }

    const val MANUAL = "manual"
    /** Asked of the user out loud, at home (VoiceRequests). */
    const val VOICE = "voice"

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

    /** `ahead`: the heads-up before it ("בעוד שעה: …"); the reminder itself replaces it. */
    fun notify(context: Context, chat: String, task: ChatTask, ahead: Boolean = false) {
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
        val lead = if (ahead) (task.lead ?: Settings.load(context).let { if (task.event) it.eventLeadMinutes else it.taskLeadMinutes }) else 0
        if (ahead && task.at == null) {
            // A task's heads-up: "ב-10:00: להתקשר לרופא" — its time, not how long until it
            // (the designer's, UX review round 3, 27.10.2026: P1).
            b.setContentTitle("ב-" + Dates.time(task.due ?: 0) + ": " + task.what)
                .setContentText(origin(chat, task, via))
                .setStyle(Notification.BigTextStyle().bigText(listOfNotNull(task.what, more, Dates.time(task.due ?: 0) + " · " + origin(chat, task, via)).joinToString("\n")))
                .addAction(Notification.Action.Builder(null, "בוצע", action(ACTION_DONE)).build())
        } else if (task.at != null) {
            // An event: "היום: החתונה של דני" / "מחר: …" (the evening before an
            // early one); its heads-up, "בעוד שעה: …".
            val day = Dates.zoned(task.at).toLocalDate()
            val title = if (ahead) (if (task.timed) "ב-" + Dates.time(task.at) else inText(lead)) + ": " + task.what else when (day) {
                LocalDate.now() -> "היום: "
                LocalDate.now().plusDays(1) -> "מחר: "
                else -> Dates.dayTitle(task.at) + ": "
            } + task.what
            b.setContentTitle(title)
                .setContentText((if (task.timed) Dates.time(task.at) + " · " else "") + Dates.bidi(chat))
                .setStyle(Notification.BigTextStyle().bigText((listOfNotNull(task.what, more) + parts).joinToString("\n")))
        } else {
            // With its time, if it has one (round 3, P1); "להזכיר שוב" (an hour later), not "בעוד שעה".
            val text = (if (task.timed && task.due != null) "ב-" + Dates.time(task.due) + " · " else "") + origin(chat, task, via)
            b.setContentTitle(task.what)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(listOfNotNull(task.what, more, text).joinToString("\n")))
                .addAction(Notification.Action.Builder(null, "בוצע", action(ACTION_DONE)).build())
                .addAction(Notification.Action.Builder(null, "להזכיר שוב", action(ACTION_SNOOZE)).build())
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
            Reminders.ACTION_FIRE -> if (!task.done && !task.quiet && Chats.load(context, chat)?.let { Chats.eventOf(task, it.tasks) }?.done != false) {
                Reminders.notify(context, chat, task, ahead = intent.getBooleanExtra(Reminders.EXTRA_AHEAD, false))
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
