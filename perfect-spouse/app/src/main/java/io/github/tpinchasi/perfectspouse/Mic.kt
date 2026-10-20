package io.github.tpinchasi.perfectspouse

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt

/** The microphone, for the user's voice sample (VoiceRecordDialog) and voice reminders (VoiceReminder). */
object Mic {
    /** Records into `pcm` (16kHz) for up to `maxSeconds`, or until
     *  `shouldStop`; `onProgress` gets the seconds so far and the level (0..1).
     *  `source`: VOICE_COMMUNICATION, processed as calls are (a voice sample
     *  should sound like a call), or VOICE_RECOGNITION, for speech to text. */
    @SuppressLint("MissingPermission")  // checked before recording starts
    fun record(
        pcm: PcmFile,
        maxSeconds: Int,
        onProgress: (Float, Float) -> Unit,
        shouldStop: () -> Boolean,
        source: Int = MediaRecorder.AudioSource.VOICE_COMMUNICATION,
    ) {
        val rate = PcmFile.RATE
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "microphone not available" }
        val buf = ShortArray(rate / 10)
        try {
            rec.startRecording()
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
