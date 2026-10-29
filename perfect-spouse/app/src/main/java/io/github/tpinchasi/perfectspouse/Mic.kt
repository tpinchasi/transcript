package io.github.tpinchasi.perfectspouse

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/** The microphone, for the user's voice sample (VoiceRecordDialog) and voice reminders (VoiceReminder). */
object Mic {
    private const val TAG = "Mic"

    /** Recording now: ListenService lets go of the microphone meanwhile. */
    @Volatile var busy = false
        private set

    /** Records into `pcm` (16kHz) for up to `maxSeconds`, or until
     *  `shouldStop`; `onProgress` gets the seconds so far and the level (0..1).
     *  `source`: VOICE_COMMUNICATION, processed as calls are (a voice sample
     *  should sound like a call), or VOICE_RECOGNITION, for speech to text.
     *
     *  Music and the like pause while it listens (audio focus, given back
     *  after). With `bluetooth`, a car's or a headset's microphone, if one is
     *  connected (Android 12 on): in the car, the phone's own, in its holder,
     *  heard the music playing through the car more than the user, and the
     *  reminder said wasn't heard (20.10.2026). `onDevice` gets its name, or
     *  null for the phone's own. */
    @SuppressLint("MissingPermission")  // checked before recording starts
    fun record(
        context: Context,
        pcm: PcmFile,
        maxSeconds: Int,
        onProgress: (Float, Float) -> Unit,
        shouldStop: () -> Boolean,
        source: Int = MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        bluetooth: Boolean = false,
        onDevice: (String?) -> Unit = {},
    ) {
        val audio = context.getSystemService(AudioManager::class.java)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .build()
        busy = true
        audio.requestAudioFocus(focus)
        val headset = if (bluetooth && Build.VERSION.SDK_INT >= 31) runCatching { toBluetooth(audio) }.getOrNull() else null
        try {
            val rate = PcmFile.RATE
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "microphone not available" }
            headset?.let { h -> audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == h.type }?.let { rec.setPreferredDevice(it) } }
            val buf = ShortArray(rate / 10)
            try {
                rec.startRecording()
                // Where it listens, as Android routed it.
                val routed = rec.routedDevice
                val via = if (routed == null) headset else routed.takeIf { it.type in BLUETOOTH }
                onDevice(via?.productName?.toString()?.trim()?.ifEmpty { "Bluetooth" })
                Log.i(TAG, "listening on ${routed?.type} (${routed?.productName}), bluetooth asked: $bluetooth, connected: ${headset != null}")
                while (pcm.size < maxSeconds * rate && !shouldStop()) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    val samples = FloatArray(n) { buf[it] / 32768f }
                    pcm.append(samples)
                    val rms = sqrt(samples.sumOf { it.toDouble() * it } / n).toFloat()
                    onProgress(pcm.seconds.toFloat(), (rms * 6).coerceAtMost(1f))
                }
            } finally {
                rec.stop()
                rec.release()
            }
        } finally {
            if (headset != null && Build.VERSION.SDK_INT >= 31) runCatching { audio.clearCommunicationDevice() }
            audio.abandonAudioFocusRequest(focus)
            busy = false
        }
    }

    /** A car's (hands-free) or a headset's microphone. */
    private val BLUETOOTH = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)

    /** The Bluetooth car kit or headset connected, its link up to listen
     *  through (it takes a moment: waited for, up to 3 seconds); null: none,
     *  or a call has the audio. */
    @RequiresApi(31)
    private fun toBluetooth(audio: AudioManager): AudioDeviceInfo? {
        if (audio.mode != AudioManager.MODE_NORMAL) return null
        val device = audio.availableCommunicationDevices.firstOrNull { it.type in BLUETOOTH } ?: return null
        val up = CountDownLatch(1)
        val listener = AudioManager.OnCommunicationDeviceChangedListener { d -> if (d?.id == device.id) up.countDown() }
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        audio.addOnCommunicationDeviceChangedListener(executor, listener)
        try {
            if (!audio.setCommunicationDevice(device)) return null
            if (audio.communicationDevice?.id != device.id) up.await(3, TimeUnit.SECONDS)
            // The link's audio a moment after it's reported.
            Thread.sleep(300)
        } finally {
            audio.removeOnCommunicationDeviceChangedListener(listener)
            executor.shutdown()
        }
        if (audio.communicationDevice?.id != device.id) {
            Log.w(TAG, "${device.productName}: no link")
            audio.clearCommunicationDevice()
            return null
        }
        return device
    }
}

/**
 * When to stop listening by itself (asked for, 20.10.2026: no "סיימתי" to
 * press): once the user has spoken — the level well above the room's, the
 * quietest heard so far — and then been quiet for [quietMs]. Before they
 * speak it waits (they may be thinking), up to the recording's limit.
 */
class EndOfSpeech(private val quietMs: Long = 1_500L, private val speechMs: Long = 400L) {
    private var room = Float.MAX_VALUE
    private var spoken = 0L
    private var quiet = 0L

    /** `ms` more at `level` (0..1, as Mic.record gives it); true: time to stop. */
    fun heard(level: Float, ms: Long): Boolean {
        room = minOf(room, level)
        if (level > maxOf(0.12f, room * 3f)) {
            spoken += ms
            quiet = 0
        } else if (spoken >= speechMs) quiet += ms
        return spoken >= speechMs && quiet >= quietMs
    }
}
