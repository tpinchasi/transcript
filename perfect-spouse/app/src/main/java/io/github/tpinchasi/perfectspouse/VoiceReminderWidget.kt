package io.github.tpinchasi.perfectspouse

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** "תזכורת קולית" on the home screen: one tap opens the app, already
 *  recording a voice reminder (ui/VoiceReminder.kt). */
class VoiceReminderWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val open = PendingIntent.getActivity(
            context, 20,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_VOICE_REMINDER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val views = RemoteViews(context.packageName, R.layout.widget_voice_reminder)
            .apply { setOnClickPendingIntent(R.id.widget_root, open) }
        ids.forEach { manager.updateAppWidget(it, views) }
    }
}
