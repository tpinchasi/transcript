package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import io.github.tpinchasi.calltranscripts.WhisperLib
import io.github.tpinchasi.calltranscripts.llama.EngineFailure
import org.json.JSONArray
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Decode (into a [PcmFile] on disk) → transcribe (in 5-minute chunks, like
 * the desktop app) → speaker identification → assign speakers. Runs synchronously; call from a worker
 * thread.
 *
 * The steps are also used piecemeal by [LiveSession], which transcribes a
 * call's recording while the call is still going.
 */
class Pipeline(private val context: Context) {
    companion object {
        private const val CHUNK_SECONDS = 300
        /** What the speech model takes, loaded and transcribing, with some to spare. */
        private const val WHISPER_BYTES = 1536L * 1024 * 1024
        /** sherpa-onnx's diarization stops getting faster beyond ~4 threads. */
        private const val DIARIZATION_THREADS = 4

        /** Where to cut a call to its first `limitSeconds` (a pause in the last
         *  five seconds before, so no word is cut); null if it's no longer, or
         *  hardly (a second). */
        internal fun cutPoint(pcm: PcmFile, limitSeconds: Int): Int? {
            if (limitSeconds <= 0) return null
            val limit = limitSeconds * PcmFile.RATE
            if (pcm.size <= limit + PcmFile.RATE) return null
            return pcm.quietPoint(limit - 5 * PcmFile.RATE, limit)
        }
    }

    @Volatile private var whisperHandle = 0L
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        whisperHandle.takeIf { it != 0L }?.let { WhisperLib.nativeCancel(Models.currentWhisper(it)) }
    }

    /**
     * `limitSeconds`: only the call's start, so many seconds of it (0, all
     * of it; Settings.callMinutes), cut at a pause; the transcript then says
     * how long the whole call was. `resume`: a transcript of the call's start
     * (Transcript.cut): what it has stays, only the rest is transcribed, and
     * the speakers are found again over the whole call (the pieces already
     * there by their span: they have no word timings).
     */
    fun run(
        uri: Uri,
        model: ModelRef,
        settings: Settings,
        progress: (stage: String, fraction: Float) -> Unit,
        limitSeconds: Int = 0,
        resume: Transcript? = null,
    ): Transcript {
        progress("מכינים את ההקלטה…", 0f)
        var t = SystemClock.elapsedRealtime()
        // One transcription at a time, so one scratch file will do.
        val file = File(context.cacheDir, "transcribing.pcm").apply { delete() }
        PcmFile(file).use { pcm ->
            try {
                AudioDecoder.decode(context, uri, pcm)
                val decodeMs = SystemClock.elapsedRealtime() - t
                checkCancelled()
                val whole = pcm.seconds
                val cutAt = cutPoint(pcm, limitSeconds)
                if (cutAt != null) pcm.truncate(cutAt)
                val kept = resume?.takeIf { it.cut }?.segments.orEmpty()
                val start = if (kept.isEmpty()) 0 else minOf(pcm.size, (resume!!.duration * PcmFile.RATE).toInt())

                t = SystemClock.elapsedRealtime()
                progress("מתכוננים…", 0f)
                val handle = openWhisper(model)
                val raw = kept.map { RawSegment(it.start, it.end, it.text, emptyList()) }.toMutableList()
                try {
                    val chunk = CHUNK_SECONDS * PcmFile.RATE
                    val nChunks = maxOf(1, (pcm.size - start + chunk - 1) / chunk)
                    for (c in 0 until nChunks) {
                        val from = start + c * chunk
                        if (from >= pcm.size) break
                        raw += transcribePiece(
                            handle, pcm.read(from, minOf(pcm.size, from + chunk)),
                            from.toDouble() / PcmFile.RATE, settings, Device.transcriptionThreads(),
                        ) { pct -> progress("מתמללים את השיחה…", (c + pct / 100f) / nChunks) }
                    }
                } finally {
                    closeWhisper(handle)
                }
                val transcribeMs = SystemClock.elapsedRealtime() - t
                val transcript = finish(pcm, raw, model, settings, decodeMs, transcribeMs, progress)
                return if (cutAt != null) transcript.copy(wholeDuration = whole) else transcript
            } finally {
                file.delete()
            }
        }
    }


    /** `onScreen`: the voice button's, whose question to the summary model follows at once. */
    fun openWhisper(model: ModelRef, onScreen: Boolean = false): Long {
        // Not both models at once where memory is tight: the summary model,
        // kept loaded between jobs, holds ~2.9GB, and the speech model ~1GB
        // more. On an 8GB S24 Android then killed the home screen
        // (wallpaper gone, a black screen, 16.10.2026). Live calls freed it
        // already; calls, voice messages and voice reminders now do too.
        // On the NPU (Npu), not unless the speech model leaves 1.5GB free:
        // the summary model's memory there can't be given back, it left an
        // S25 Ultra 0.93GB of 4.8GB, and with the speech model beside it in
        // another app Android killed 75 apps in 20s, this one twice
        // (5.11.2026). In the background this app could be one of them.
        if (Device.memoryTight(context) || (SummaryModel.onNpu && !onScreen && !Device.roomFor(context, WHISPER_BYTES))) SummaryModel.freeIfIdle()
        val handle = Models.openWhisper(context, model)
        require(handle != 0L) { "Couldn't load ${model.name} — is the file complete?" }
        whisperHandle = handle
        return handle
    }

    fun closeWhisper(handle: Long) {
        whisperHandle = 0L
        Models.freeWhisper(handle)
    }

    /** The text of a short recording (a WhatsApp voice message), with an
     *  already open whisper `handle`: no speakers, no timings. */
    fun transcribeText(handle: Long, uri: Uri, settings: Settings): String {
        val file = File(context.cacheDir, "voice.pcm").apply { delete() }
        PcmFile(file).use { pcm ->
            try {
                AudioDecoder.decode(context, uri, pcm)
                val chunk = CHUNK_SECONDS * PcmFile.RATE
                return (0 until pcm.size step chunk).flatMap { from ->
                    transcribePiece(
                        handle, pcm.read(from, minOf(pcm.size, from + chunk)),
                        from.toDouble() / PcmFile.RATE, settings, Device.transcriptionThreads(),
                    ) {}
                }.joinToString(" ") { it.text }
            } finally {
                file.delete()
            }
        }
    }

    /** Whisper over one piece of audio starting `offset` seconds into the
     *  call. `audioCtx`: a short recording's window (VoiceReminder.window);
     *  0, the whole 30 seconds. */
    fun transcribePiece(
        handle: Long,
        samples: FloatArray,
        offset: Double,
        settings: Settings,
        threads: Int,
        audioCtx: Int = 0,
        onProgress: (Int) -> Unit,
    ): List<RawSegment> {
        checkCancelled()
        var tries = 0
        while (true) {
            val h = Models.currentWhisper(handle)
            val onNpu = Models.whisperOnNpu(h)
            // Its encoder on the NPU: the threads only decode (Device.npuTranscriptionThreads).
            val n = if (onNpu) Device.npuTranscriptionThreads() else threads
            val bytes = try {
                Npu.computing(context, Npu.Engine.WHISPER, onNpu) {
                    if (audioCtx > 0) WhisperLib.nativeTranscribeWindow(h, samples, settings.language, n, settings.beamSize, audioCtx) { onProgress(it) }
                    else WhisperLib.nativeTranscribe(h, samples, settings.language, n, settings.beamSize) { onProgress(it) }
                }
            } catch (e: EngineFailure) {
                // The NPU couldn't take it ("ggml-hex: fastrpc_mmap failed", the voice button on an
                // S25 Ultra, 7.11.2026, which stopped the app): opened afresh and tried again, as
                // Gemma's steps are (Summarizer.step).
                if (!onNpu || cancelled) throw e
                tries++
                Npu.stepFailed(context, Npu.Engine.WHISPER, e.message, tries)
                Models.reopenWhisper(context, handle)
                continue
            } ?: run { checkCancelled(); error("transcription failed") }
            if (tries > 0) Npu.recovered(context, Npu.Engine.WHISPER, tries, if (onNpu) "on the NPU" else "on the CPU")
            return parseSegments(bytes, offset)
        }
    }

    /**
     * Speaker identification over the whole call, then speaker assignment.
     * Runs after transcription rather than alongside it: alongside, its
     * threads competed with whisper's for the same cores (with the app off
     * screen, 12 threads on 6 cores), which on a phone that's already
     * throttling made long calls disproportionately slow.
     */
    fun finish(
        pcm: PcmFile,
        raw: List<RawSegment>,
        model: ModelRef,
        settings: Settings,
        decodeMs: Long,
        transcribeMs: Long,
        progress: (String, Float) -> Unit,
        afterCallMs: Long = 0,
    ): Transcript {
        var turns: List<Turn> = emptyList()
        var warning: String? = null
        var diarizeMs = 0L
        if (settings.speakers != 0) {
            progress("מזהים מי אמר מה…", 1f)
            val t = SystemClock.elapsedRealtime()
            try {
                val threads = Device.limit(minOf(DIARIZATION_THREADS, Device.allowedCores()))
                turns = Diarization.run(context, pcm, settings.speakers, threads)
                if (turns.isEmpty()) warning = "No speaker labels: no speech detected"
            } catch (e: Exception) {
                warning = "No speaker labels: ${e.message}"
            }
            diarizeMs = SystemClock.elapsedRealtime() - t
            checkCancelled()
        }
        val (segments, names) = if (turns.isNotEmpty()) {
            val (segs, n) = assignSpeakers(raw, turns)
            segs to List(n) { "Speaker ${it + 1}" }
        } else {
            raw.map { Segment(it.start, it.end, it.text) } to emptyList()
        }
        // Voiceprints, to tell which speaker is the phone's owner (MyVoice.kt).
        var voices: List<FloatArray?>? = null
        if (names.isNotEmpty()) {
            val t = SystemClock.elapsedRealtime()
            voices = try {
                MyVoice.speakerVoices(context, pcm, segments, names.size)
            } catch (e: Exception) {
                null
            }
            diarizeMs += SystemClock.elapsedRealtime() - t
        }
        return Transcript(
            language = settings.language,
            model = model.name.removePrefix("ggml-").removeSuffix(".bin"),
            duration = pcm.seconds,
            speakers = names,
            warning = warning,
            segments = segments,
            voices = voices,
            timings = Timings(
                decodeMs, diarizeMs, transcribeMs, Device.transcriptionThreads(),
                "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})",
                Device.socName(),
                totalMs = if (afterCallMs > 0) 0 else decodeMs + transcribeMs + diarizeMs,
                afterCallMs = afterCallMs,
            ),
        )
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
