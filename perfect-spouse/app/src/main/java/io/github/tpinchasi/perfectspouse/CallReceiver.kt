package io.github.tpinchasi.perfectspouse

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.util.Log

/** Keeps the phone's calls' times (PhoneCalls), and starts near-live
 *  transcription when a call is answered or placed (phone state OFFHOOK)
 *  on a phone whose recorder allows it (Recorders.live). The end of the
 *  call is detected by LiveSession itself, from the audio mode. Only the
 *  phone's own calls: WhatsApp's and other apps' are left alone. */
class CallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val s = Settings.load(context)
        if (!s.anyAuto) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        // A WhatsApp call (or another app's) puts the phone off hook too, but
        // the Phone app doesn't record it: no recording to wait for, nothing
        // to warn about, and not a call to keep (18.10.2026: "the last call
        // wasn't recorded" after a WhatsApp call). One that only rang is
        // dropped at hang-up, as any unanswered call.
        if (state == TelephonyManager.EXTRA_STATE_OFFHOOK && !phoneCall(context)) {
            Log.i("CallReceiver", "an app's call, not the phone's: left alone")
            return
        }
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> PhoneCalls.ringing(context)
            TelephonyManager.EXTRA_STATE_IDLE -> {
                PhoneCalls.idle(context)
                runCatching { NewRecordingJob.afterCall(context) }
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> PhoneCalls.offHook(context)
        }
        if (state != TelephonyManager.EXTRA_STATE_OFFHOOK) return
        // Samsung's auto-record is off: no recording, no summary. Said now,
        // while this call can still be recorded; and no recording to wait for.
        // (One started by hand is picked up after the call.)
        if (Health.autoRecord(context) == false) {
            Health.callStartedNotRecorded(context)
            return
        }
        // Every call while anything is automatic: which contact it is only
        // shows once the recording appears (LiveSession checks then, and
        // stops at once if it's no one followed). Not with Battery Saver on:
        // the call is picked up after it ends.
        // Other makers' recorders: picked up after the call (NewRecordingJob).
        if (!s.liveDuringCalls || !Recorders.live(context)) return
        if (context.getSystemService(android.os.PowerManager::class.java).isPowerSaveMode) return
        try {
            TranscribeService.callStarted(context)
        } catch (e: Exception) {
            // Background start not allowed (battery not unrestricted): the
            // recording is still picked up after the call, the normal way.
            Log.w("CallReceiver", "couldn't start live transcription", e)
        }
    }

    /** A call of the phone's own (the SIM's), not an app's: apps' calls are
     *  "self-managed", which Telecom leaves out of this. Unknown: taken for one. */
    private fun phoneCall(context: Context): Boolean = try {
        context.getSystemService(TelecomManager::class.java).isInManagedCall
    } catch (e: SecurityException) {
        true
    }
}
