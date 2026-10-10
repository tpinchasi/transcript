package io.github.tpinchasi.calltranscripts

import android.content.Context
import android.media.AudioManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import java.io.File

/**
 * Transcribes a call while it's still going on ("near-live").
 *
 * Samsung's call recorder writes the recording into Recordings/Call/ as the
 * call goes, adding the MP4 index only at hang-up. Every few seconds this
 * decodes whatever new audio has been written (WhisperLib.nativeDecodeGrowingMp4,
 * which doesn't need the index) and transcribes it about a minute at a time,
 * cutting at the quietest moment so words aren't split. After hang-up only
 * the last stretch is left, plus speaker identification, which needs the
 * whole call.
 */
class LiveSession(
    private val context: Context,
    private val settings: Settings,
    private val model: ModelRef,
    private val pipeline: Pipeline,
) {
    companion object {
        private const val TAG = "LiveSession"
        private const val POLL_MS = 15_000L
        private const val PIECE_SECONDS = 60
        /** During the call: fewer threads, so the phone stays cooler and the
         *  call itself keeps a core or two. Still well ahead of real time. */
        private const val LIVE_THREADS = 4
        private val FOLDERS = listOf("Recordings/Call", "Call")
        private const val RATE = AudioDecoder.SAMPLE_RATE
        /** AAC-LC, 48kHz, mono: what Samsung's recorder writes, if no finished
         *  recording is around to read the settings from. */
        private val DEFAULT_ASC = byteArrayOf(0x11, 0x88.toByte())
    }

    data class Result(val recording: Recording, val transcript: Transcript)

    /** The recording file couldn't be read while being written (the app may
     *  need "all files" access on this phone). */
    class NoAccessException(message: String) : Exception(message)

    private fun inCall(): Boolean =
        context.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_IN_CALL

    fun run(callStartMs: Long, progress: (String, Float) -> Unit): Result? {
        progress("Call in progress — waiting for the recording…", 0f)
        val file = waitForRecording(callStartMs) ?: return null
        Log.i(TAG, "live-transcribing ${file.name}")
        val (asc, sourceRate) = audioConfig(file)

        val audio = FloatList()          // the whole call so far, 16kHz
        var done = 0                     // samples of `audio` already transcribed
        var decodedSource = 0L           // source-rate samples decoded so far
        val raw = mutableListOf<RawSegment>()
        var decodeMs = 0L
        var transcribeMs = 0L

        fun decodeNew(): Boolean {
            val t = SystemClock.elapsedRealtime()
            val pcm = WhisperLib.nativeDecodeGrowingMp4(file.path, asc, decodedSource)
                ?: throw NoAccessException("can't read ${file.name} while it's being recorded")
            decodedSource += pcm.size
            if (pcm.isNotEmpty()) audio.addAll(if (sourceRate == RATE) pcm else WhisperLib.nativeResample(pcm, sourceRate, RATE))
            decodeMs += SystemClock.elapsedRealtime() - t
            return pcm.isNotEmpty()
        }

        fun transcribe(until: Int, threads: Int, label: String) {
            if (until <= done) return
            val t = SystemClock.elapsedRealtime()
            raw += pipeline.transcribePiece(handle, audio.slice(done, until), done.toDouble() / RATE, settings, threads) {}
            transcribeMs += SystemClock.elapsedRealtime() - t
            done = until
            progress("$label ${formatTime(done.toDouble() / RATE)}", 0f)
        }

        handle = pipeline.openWhisper(model)
        try {
            // During the call.
            while (inCall()) {
                sleepWhileInCall(POLL_MS)
                decodeNew()
                if (audio.size - done >= PIECE_SECONDS * RATE) {
                    transcribe(quietPoint(audio, audio.size - 5 * RATE, audio.size - RATE / 2), LIVE_THREADS, "Transcribing during the call:")
                }
            }

            // After hang-up: let the recorder finish the file, then the rest.
            val endedAt = SystemClock.elapsedRealtime()
            progress("Call ended — finishing the transcript…", 0f)
            val recording = waitForFinished(file)
            decodeNew()
            val threads = Device.transcriptionThreads(settings)
            while (audio.size - done > 300 * RATE) {
                transcribe(quietPoint(audio, done + 295 * RATE, done + 300 * RATE), threads, "Finishing the transcript:")
            }
            transcribe(audio.size, threads, "Finishing the transcript:")
            pipeline.closeWhisper(handle)
            handle = 0L

            val transcript = pipeline.finish(
                audio.toArray(), raw, model, settings, decodeMs, transcribeMs, progress,
                afterCallMs = 1,  // placeholder, set below once speakers are done
            )
            val afterCall = SystemClock.elapsedRealtime() - endedAt
            return Result(recording, transcript.copy(timings = transcript.timings?.copy(afterCallMs = afterCall)))
        } finally {
            if (handle != 0L) pipeline.closeWhisper(handle)
        }
    }

    private var handle = 0L

    private fun sleepWhileInCall(ms: Long) {
        val until = SystemClock.elapsedRealtime() + ms
        while (inCall() && SystemClock.elapsedRealtime() < until) Thread.sleep(500)
    }

    /** The recording Samsung started for this call: the newest .m4a in the
     *  call-recordings folder modified since the call began. */
    private fun waitForRecording(callStartMs: Long): File? {
        val root = Environment.getExternalStorageDirectory()
        var sawFolder = false
        while (true) {
            val files = FOLDERS.mapNotNull { File(root, it).listFiles() }.also { if (it.isNotEmpty()) sawFolder = true }.flatMap { it.toList() }
            files.filter { it.isFile && it.name.endsWith(".m4a") && it.lastModified() >= callStartMs - 10_000 }
                .maxByOrNull { it.lastModified() }
                ?.let { return it }
            if (!inCall()) {
                if (!sawFolder) throw NoAccessException("can't list the call-recordings folder")
                // A recording of this call exists now, but wasn't visible while
                // it was being written: Android hid it from the app.
                Thread.sleep(5_000)
                if (Recordings.list(context).any { it.addedSec * 1000 >= callStartMs - 10_000 }) {
                    throw NoAccessException("the recording wasn't visible during the call")
                }
                return null  // no recording (auto-record off?)
            }
            Thread.sleep(3_000)
        }
    }

    /** Waits until the recorder has finished the file and MediaStore lists it. */
    private fun waitForFinished(file: File): Recording {
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (SystemClock.elapsedRealtime() < deadline) {
            Recordings.list(context).firstOrNull { it.fileName == file.name }?.let { return it }
            Thread.sleep(1_000)
        }
        throw IllegalStateException("${file.name} didn't finish saving")
    }

    /** The recorder's audio settings (AudioSpecificConfig and sample rate),
     *  read from the newest finished recording; Samsung's are fixed. */
    private fun audioConfig(current: File): Pair<ByteArray, Int> {
        val previous = Recordings.list(context).firstOrNull { it.fileName != current.name && it.fileName.endsWith(".m4a") }
        if (previous != null) {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(context, previous.uri, null)
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    val csd = f.getByteBuffer("csd-0")
                    if (f.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC && csd != null) {
                        val asc = ByteArray(csd.remaining()).also { csd.get(it) }
                        return asc to f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "couldn't read audio settings from ${previous.fileName}", e)
            } finally {
                ex.release()
            }
        }
        return DEFAULT_ASC to 48_000
    }

    /** Index in [from, to) at the quietest 100ms, to cut between words. */
    private fun quietPoint(audio: FloatList, from: Int, to: Int): Int {
        val win = RATE / 10
        var best = to
        var bestEnergy = Double.MAX_VALUE
        var i = maxOf(from, 0)
        while (i + win <= to) {
            var e = 0.0
            for (j in i until i + win step 4) e += audio[j] * audio[j]
            if (e < bestEnergy) { bestEnergy = e; best = i + win / 2 }
            i += win / 2
        }
        return best
    }

    /** A growable float array. */
    private class FloatList {
        private var data = FloatArray(1 shl 20)
        var size = 0
            private set
        operator fun get(i: Int) = data[i]
        fun addAll(a: FloatArray) {
            while (size + a.size > data.size) data = data.copyOf(data.size * 2)
            a.copyInto(data, size)
            size += a.size
        }
        fun slice(from: Int, to: Int) = data.copyOfRange(from, to)
        fun toArray() = data.copyOf(size)
    }
}
