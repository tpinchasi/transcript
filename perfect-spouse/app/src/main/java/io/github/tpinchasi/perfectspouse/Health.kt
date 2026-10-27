package io.github.tpinchasi.perfectspouse

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * "Is everything working?": each thing the app needs from the phone, whether
 * it's there, and where to fix it. The same checks drive the first-run setup
 * (OnboardingScreen), the Today banner and Settings.
 */
object Health {
    enum class Item(val title: String, val problem: String) {
        // Titles in Settings: the designer's words (UX review round 3, 27.10.2026: L1).
        NOTIFICATIONS("קבלת התראות", "התראות כבויות — לא נוכל להזכיר לך"),
        RECORDINGS("הקלטות שיחות", "אין גישה להקלטות השיחות"),
        CALL_START("זיהוי תחילת שיחה", "סיכומי שיחות יגיעו קצת יותר מאוחר"),
        WHATSAPP("גישה להודעות וואטסאפ, SMS ומייל", "ההודעות מוואטסאפ, SMS ומייל לא מגיעות אלינו"),
        FILES("גישה להודעות קוליות ולתמונות", "הודעות קוליות ותמונות לא נקראות"),
        BATTERY("האפליקציה תמשיך לנטר ולסכם שיחות והתכתבויות גם כשהיא סגורה", "הסיכומים לא קורים לבד"),
        ALARMS("תזכורות לאירועים ומשימות", "תזכורות עלולות להגיע באיחור"),
        AUTO_RECORD("הקלטה אוטומטית של שיחות", "השיחה האחרונה לא הוקלטה"),
        SMS("הודעות SMS קודמות", "לא נוכל להביא הודעות SMS ישנות כשמוסיפים מישהו"),
        /** Only a problem once linked and then dropped (WhatsAppLink): linking is up to the user. */
        WHATSAPP_LINK("וואטסאפ מחובר", "וואטסאפ ניתק את האפליקציה — ההודעות נשמרות רק מההתראות"),
    }

    val AUDIO_PERMISSION: String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun ok(context: Context, item: Item): Boolean = when (item) {
        Item.NOTIFICATIONS -> NotificationManagerCompat.from(context).areNotificationsEnabled()
        // Google's Phone app keeps its recordings to itself: they come shared (SharedCalls).
        Item.RECORDINGS -> granted(context, AUDIO_PERMISSION) || Recorders.kind(context) == Recorders.Kind.GOOGLE
        Item.CALL_START -> granted(context, Manifest.permission.READ_PHONE_STATE)
        Item.WHATSAPP -> context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        Item.FILES -> WhatsAppFolder.canRead(context)
        Item.BATTERY -> context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        Item.ALARMS -> Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        // Samsung's switch where it can be read; elsewhere, no call went unrecorded lately.
        Item.AUTO_RECORD -> autoRecord(context) ?: (prefs(context).getLong(NOT_RECORDED, 0) == 0L)
        Item.SMS -> granted(context, Manifest.permission.READ_SMS)
        Item.WHATSAPP_LINK -> WhatsAppLink.problem(context) == null
    }

    /** What this version of the app has: the Google Play one doesn't read the SMS inbox (PLAY.md). */
    fun applies(item: Item): Boolean = !(BuildConfig.PLAY && item == Item.SMS)

    /** What's not working, most important first (the Today banner shows the
     *  first). `banner`: leaving out what the user put off for now. */
    fun problems(context: Context, banner: Boolean = false): List<Item> = listOf(
        Item.NOTIFICATIONS, Item.RECORDINGS, Item.WHATSAPP, Item.WHATSAPP_LINK, Item.AUTO_RECORD, Item.BATTERY, Item.FILES, Item.CALL_START, Item.ALARMS, Item.SMS,
    ).filter { applies(it) && !ok(context, it) && !(banner && postponed(context, it)) }

    /** Without these the app can't do its job: their banner can't be put off. */
    fun essential(item: Item) = item == Item.NOTIFICATIONS || item == Item.RECORDINGS

    /** What's wrong, in a line: auto-record known to be off says so. */
    fun problem(context: Context, item: Item): String =
        if (item == Item.AUTO_RECORD && autoRecord(context) == false) "הקלטת השיחות כבויה — אין שיחות לסכם" else item.problem

    /** "לא עכשיו" on a banner: not shown for a week; auto-record known to be
     *  off, for a day (without it, there are no calls to summarize). */
    fun postpone(context: Context, item: Item) = prefs(context).edit().putLong("postponed:${item.name}", System.currentTimeMillis()).apply()

    private fun postponed(context: Context, item: Item) = !essential(item) &&
        System.currentTimeMillis() - prefs(context).getLong("postponed:${item.name}", 0) <
        if (item == Item.AUTO_RECORD && autoRecord(context) == false) DAY_MS else WEEK_MS

    /** Something stopped working while the app wasn't open: say so, at most
     *  once a day for each thing; the notification opens its fix. */
    fun notifyProblem(context: Context, item: Item, title: String, text: String) {
        if (!Settings.notifies(context)) return
        val p = prefs(context)
        val now = System.currentTimeMillis()
        if (now - p.getLong("told:${item.name}", 0) < 24 * 3600_000L) return
        p.edit().putLong("told:${item.name}", now).apply()
        TranscribeService.createChannels(context)
        val fix = PendingIntent.getActivity(
            context, 10 + item.ordinal, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_FIX, item.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(context, TranscribeService.CHANNEL_HEALTH)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.launcher_bg))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(fix)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(5_000_100 + item.ordinal, n)
    }

    /** Where to fix it: a system settings screen (runtime permissions are
     *  asked in the app instead; null for those). */
    fun settingsIntent(context: Context, item: Item): Intent? {
        val pkg = Uri.parse("package:${context.packageName}")
        return when (item) {
            Item.NOTIFICATIONS -> Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
            Item.WHATSAPP -> Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            // Google Play's version: a folder is picked (Setup), and the
            // battery's settings are opened rather than asked in a dialog.
            Item.FILES -> if (BuildConfig.PLAY) null else Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg)
            Item.BATTERY -> if (BuildConfig.PLAY) Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
            Item.ALARMS -> if (Build.VERSION.SDK_INT >= 31) Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg) else null
            Item.AUTO_RECORD -> callSettingsIntent()
            Item.RECORDINGS, Item.CALL_START, Item.SMS, Item.WHATSAPP_LINK -> null
        }
    }

    /** The app's own page in Android's settings (permissions denied for
     *  good; "Allow restricted settings"). */
    fun appDetailsIntent(context: Context) =
        Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    /** The Phone app's call settings, where its call recording is (the dialer if that isn't there). */
    fun callSettingsIntent() = Intent(android.telecom.TelecomManager.ACTION_SHOW_CALL_SETTINGS)

    fun batteryIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 7, settingsIntent(context, Item.BATTERY)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * Samsung's own "record calls automatically" switch (Phone → Settings →
     * Record calls), as the Phone app keeps it: on, off, or null where it
     * isn't there or can't be read, or where another Phone app records
     * (Recorders: even on a Samsung, if Google's is the one used).
     */
    fun autoRecord(context: Context): Boolean? = if (Recorders.kind(context) != Recorders.Kind.SAMSUNG) null else runCatching {
        AndroidSettings.System.getString(context.contentResolver, "record_calls_automatically_on_off")
    }.getOrNull()?.let { it == "1" }

    /** Whether call recordings turn up at all: any in the last 30 days. */
    fun recordingsSeenRecently(context: Context): Boolean = runCatching {
        val since = System.currentTimeMillis() / 1000 - 30 * 24 * 3600
        Recordings.list(context).any { it.addedSec >= since }
    }.getOrDefault(false)

    // A call that went on for a while but left no recording: auto-record is
    // probably off (LiveSession notices). Told at most once a day, as is a
    // call starting with auto-record off.
    private const val NOT_RECORDED = "callNotRecorded"
    private const val TOLD = "callNotRecordedTold"
    private const val DAY_MS = 24 * 3600_000L
    private const val WEEK_MS = 7 * DAY_MS

    fun callNotRecorded(context: Context) {
        prefs(context).edit().putLong(NOT_RECORDED, System.currentTimeMillis()).apply()
        tellNotRecorded(context, "השיחה האחרונה לא הוקלטה", "כדי שנוכל לסכם, צריך להפעיל הקלטה אוטומטית באפליקציית הטלפון.")
    }

    /** A call started with Samsung's auto-record off (CallReceiver): said
     *  then, while the call can still be recorded. */
    fun callStartedNotRecorded(context: Context) =
        tellNotRecorded(context, "השיחה לא מוקלטת", "הקלטה אוטומטית של שיחות כבויה, אז לא נוכל לסכם את השיחה. ללחוץ כדי להפעיל אותה.")

    private fun tellNotRecorded(context: Context, title: String, text: String) {
        if (!Settings.notifies(context)) return
        val now = System.currentTimeMillis()
        val p = prefs(context)
        if (now - p.getLong(TOLD, 0) < DAY_MS) return
        p.edit().putLong(TOLD, now).apply()
        TranscribeService.createChannels(context)
        val how = PendingIntent.getActivity(
            context, 8, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_FIX, Item.AUTO_RECORD.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(context, TranscribeService.CHANNEL_HEALTH)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.launcher_bg))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(how)
            .addAction(Notification.Action.Builder(null, "איך מפעילים", how).build())
            .build()
        context.getSystemService(NotificationManager::class.java).notify(5_000_001, n)
    }

    /** A call recording turned up: auto-record works. */
    fun callRecorded(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(5_000_001)
        if (prefs(context).getLong(NOT_RECORDED, 0) != 0L) prefs(context).edit().remove(NOT_RECORDED).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences("health", Context.MODE_PRIVATE)
}
