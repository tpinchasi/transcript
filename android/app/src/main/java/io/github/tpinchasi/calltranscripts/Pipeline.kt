package io.github.tpinchasi.calltranscripts

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import org.json.JSONArray
import java.util.concurrent.CancellationException

/** Decode → diarize → transcribe (in 5-minute chunks, like the desktop
 *  app) → assign speakers. Runs synchronously; call from a worker thread. */
class Pipeline(private val context: Context) {
    companion object {
        private const val CHUNK_SECONDS = 300
        /** sherpa-onnx's diarization stops scaling at ~4 threads. */
        private const val DIARIZATION_THREADS = 4
    }

    @Volatile private var whisperHandle = 0L
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        whisperHandle.takeIf { it != 0L }?.let { WhisperLib.nativeCancel(it) }
    }

    fun run(
        uri: Uri,
        model: ModelRef,
        settings: Settings,
        progress: (stage: String, fraction: Float) -> Unit,
    ): Transcript {
        val threads = settings.threads.takeIf { it > 0 } ?: Device.performanceCores()

        progress("Decoding audio…", 0f)
        var t = SystemClock.elapsedRealtime()
        val samples = AudioDecoder.decode(context, uri)
        val decodeMs = SystemClock.elapsedRealtime() - t
        val duration = samples.size.toDouble() / AudioDecoder.SAMPLE_RATE
        checkCancelled()

        // Speaker identification runs alongside speech-to-text rather than
        // before it: it stops getting faster beyond ~4 threads, and whisper's
        // token-by-token decoding leaves cores idle that it can use.
        var turns: List<Turn> = emptyList()
        var warning: String? = null
        var diarizeMs = 0L
        val diarization = if (settings.speakers != 0) {
            Thread({
                val t0 = SystemClock.elapsedRealtime()
                try {
                    turns = Diarizer.run(context.assets, samples, settings.speakers, DIARIZATION_THREADS)
                    if (turns.isEmpty()) warning = "No speaker labels: no speech detected"
                } catch (e: Exception) {
                    warning = "No speaker labels: ${e.message}"
                }
                diarizeMs = SystemClock.elapsedRealtime() - t0
            }, "diarize").apply { start() }
        } else {
            null
        }

        t = SystemClock.elapsedRealtime()
        val raw = try {
            transcribe(samples, model, settings, threads, progress)
        } finally {
            if (diarization?.isAlive == true) progress("Identifying speakers…", 1f)
            diarization?.join()
        }
        val transcribeMs = SystemClock.elapsedRealtime() - t
        checkCancelled()

        val (segments, names) = if (turns.isNotEmpty()) {
            val (segs, n) = assignSpeakers(raw, turns)
            segs to List(n) { "Speaker ${it + 1}" }
        } else {
            raw.map { Segment(it.start, it.end, it.text) } to emptyList()
        }
        return Transcript(
            language = settings.language,
            model = model.name.removePrefix("ggml-").removeSuffix(".bin"),
            duration = duration,
            speakers = names,
            warning = warning,
            segments = segments,
            timings = Timings(
                decodeMs, diarizeMs, transcribeMs, threads,
                "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})",
                Device.socName(),
                totalMs = decodeMs + transcribeMs,  // speakers ran in parallel, inside transcribeMs
            ),
        )
    }

    /** Whisper over `samples` in 5-minute chunks. */
    private fun transcribe(
        samples: FloatArray,
        model: ModelRef,
        settings: Settings,
        threads: Int,
        progress: (String, Float) -> Unit,
    ): List<RawSegment> {
        progress("Loading model…", 0f)
        val handle = WhisperLib.load(context, model)
        require(handle != 0L) { "Couldn't load ${model.name} — is the file complete?" }
        whisperHandle = handle
        val raw = mutableListOf<RawSegment>()
        try {
            val chunk = CHUNK_SECONDS * AudioDecoder.SAMPLE_RATE
            val nChunks = maxOf(1, (samples.size + chunk - 1) / chunk)
            for (c in 0 until nChunks) {
                checkCancelled()
                val from = c * chunk
                val piece = samples.copyOfRange(from, minOf(samples.size, from + chunk))
                val offset = from.toDouble() / AudioDecoder.SAMPLE_RATE
                val bytes = WhisperLib.nativeTranscribe(
                    handle, piece, settings.language, threads, settings.beamSize,
                ) { pct -> progress("Transcribing…", (c + pct / 100f) / nChunks) }
                    ?: run { checkCancelled(); error("transcription failed") }
                raw += parseSegments(bytes, offset)
            }
        } finally {
            whisperHandle = 0L
            WhisperLib.nativeFree(handle)
        }
        return raw
    }

    private fun checkCancelled() {
        if (cancelled) throw CancellationException("cancelled")
    }

    /** Like _parse_segment() in transcribe.py: token timings → word timings. */
    private fun parseSegments(bytes: ByteArray, offset: Double): List<RawSegment> {
        // Invalid UTF-8 (a token holding half a character) decodes to U+FFFD.
        val arr = JSONArray(String(bytes, Charsets.UTF_8))
        return (0 until arr.length()).mapNotNull { i ->
            val s = arr.getJSONObject(i)
            val text = s.getString("text").trim()
            if (text.isEmpty()) return@mapNotNull null
            val words = mutableListOf<DoubleArray>()
            val tokens = s.getJSONArray("tokens")
            for (j in 0 until tokens.length()) {
                val tok = tokens.getJSONArray(j)
                val a = tok.getLong(0) / 1000.0 + offset
                val b = tok.getLong(1) / 1000.0 + offset
                if (tok.getInt(2) == 1 || words.isEmpty()) words += doubleArrayOf(a, b) else words.last()[1] = b
            }
            RawSegment(s.getLong("t0") / 1000.0 + offset, s.getLong("t1") / 1000.0 + offset, text, words)
        }
    }
}
