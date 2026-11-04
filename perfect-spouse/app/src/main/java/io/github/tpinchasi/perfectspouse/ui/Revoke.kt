package io.github.tpinchasi.perfectspouse.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import io.github.tpinchasi.perfectspouse.BuildConfig
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.MessageListener
import io.github.tpinchasi.perfectspouse.WhatsAppFolder

/**
 * "לבטל" beside each permission that's on, in Settings: as easy to take back
 * as to give, from the app (asked for by a beta tester, 4.11.2026: giving
 * was a tap, taking back meant finding it in Android's settings). How far
 * the app can go depends on the permission:
 * - [Revoke.Now]: the app lets go itself (the voice notes' folder).
 * - [Revoke.OnClose]: Android takes it back once the app is closed
 *   (Context.revokeSelfPermissionsOnKill, Android 13+): the recordings, the
 *   phone's state, SMS.
 * - [Revoke.Page]: only Android may switch it off: its own page for that one
 *   switch opens (notifications, notification access, exact alarms), or the
 *   app's page (battery).
 * Auto-recording is the Phone app's setting, and a linked WhatsApp has its
 * own "לנתק": no "לבטל" for them.
 */
sealed interface Revoke {
    data object Now : Revoke
    data class OnClose(val permissions: List<String>) : Revoke
    data class Page(val intent: Intent) : Revoke

    companion object {
        fun of(context: Context, item: Health.Item): Revoke? {
            val pkg = Uri.parse("package:" + context.packageName)
            fun details() = Page(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
            fun runtime(vararg p: String) = if (Build.VERSION.SDK_INT >= 33) OnClose(p.toList()) else details()
            return when (item) {
                Health.Item.NOTIFICATIONS -> Page(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName))
                Health.Item.RECORDINGS -> runtime(Health.AUDIO_PERMISSION)
                Health.Item.CALL_START -> runtime(Manifest.permission.READ_PHONE_STATE)
                Health.Item.SMS -> runtime(Manifest.permission.READ_SMS)
                Health.Item.WHATSAPP -> Page(
                    if (Build.VERSION.SDK_INT >= 30) Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(AndroidSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(context, MessageListener::class.java).flattenToString())
                    else Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                )
                Health.Item.FILES -> if (BuildConfig.PLAY) Now else Page(Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg))
                Health.Item.ALARMS -> if (Build.VERSION.SDK_INT >= 31) Page(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg)) else null
                Health.Item.BATTERY -> details()
                Health.Item.AUTO_RECORD, Health.Item.WHATSAPP_LINK -> null
            }
        }

        /** Done now, or the page opened; an [OnClose] is the caller's, to ask first. */
        fun go(context: Context, item: Health.Item, how: Revoke) {
            when (how) {
                Now -> if (item == Health.Item.FILES) WhatsAppFolder.release(context)
                is Page -> runCatching { context.startActivity(how.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                is OnClose -> {}
            }
        }
    }
}
