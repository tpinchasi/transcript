package io.github.tpinchasi.calltranscripts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import android.util.Log

/** Starts near-live transcription when a call is answered or placed
 *  (phone state OFFHOOK). The end of the call is detected by LiveSession
 *  itself, from the audio mode. */
class CallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_OFFHOOK) return
        val s = Settings.load(context)
        // Every call while anything is automatic: which contact it is only
        // shows once the recording appears (LiveSession checks then).
        if (!s.anyAuto || !s.liveDuringCalls) return
        try {
            TranscribeService.callStarted(context)
        } catch (e: Exception) {
            // Background start not allowed (battery not unrestricted): the
            // recording is still picked up after the call, the normal way.
            Log.w("CallReceiver", "couldn't start live transcription", e)
        }
    }
}
