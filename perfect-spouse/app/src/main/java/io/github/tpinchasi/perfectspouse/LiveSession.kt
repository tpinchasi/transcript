package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.media.AudioManager
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaFormat
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.telephony.TelephonyManager
import android.util.Log
import io.github.tpinchasi.calltranscripts.WhisperLib
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CancellationException

/**
 * Transcribes calls while they're still going on ("near-live").
 *
 * Samsung's call recorder writes each recording into Recordings/Call/ as the
 * call goes, adding the MP4 index only at hang-up. Every few seconds this
 * decodes whatever new audio has been written (aac_growing.c, which doesn't
 * need the index, and only reads what's new) and transcribes it about a
 * minute at a time, cutting at the quietest moment so words aren't split.
 *
 * A session lasts as long as the phone is in a call with someone followed
 * (one whose recording is of no one followed ends it a few seconds in),
 * and follows every recording made meanwhile — with call waiting there can
 * be several:
 *  - a recording that stops growing (its call put on hold) has everything
 *    so far transcribed and saved, and picks up from there if it resumes;
 *  - a recording that's finished (its call ended) gets the rest
 *    transcribed and its speakers identified, and is handed to `onDone`
 *    right away;
 *  - at the end of the session, the rest are finished the same way.
 * Summaries are left to the caller, for after the session: the summary
 * model is too big to run alongside a call.
 *
 * Progress per recording (what's transcribed, and where in the file that
 * got to) is kept in cacheDir/live/, so if the app is stopped mid-call a
 * later session continues from there.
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
        /** How long a finished recording's index is waited for (finishedDurationMs). */
        private const val INDEX_WAIT_MS = 10_000L
        /** A recording counts as finished once its file has stayed the same
         *  size this long: more may still come after the call seems over, or
         *  after the media store lists it (asked for, 24.10.2026). */
        private const val SETTLE_MS = 5_000L
        /** At most this long waited for that, after the call. */
        private const val SETTLE_MAX_MS = 60_000L
        private const val PIECE_SECONDS = 60
        /** During the call: fewer threads, so the phone stays cooler and the
         *  call itself keeps a core or two. Still well ahead of real time. */
        private const val LIVE_THREADS = 4
        private val FOLDERS = listOf("Recordings/Call", "Call")
        private const val RATE = PcmFile.RATE
        /** AAC-LC, 48kHz, mono: what Samsung's recorder writes, if no finished
         *  recording is around to read the settings from. */
        private val DEFAULT_ASC = byteArrayOf(0x11, 0x88.toByte())
        /** Saved progress older than this is from a call long over. */
        private const val STALE_MS = 24 * 60 * 60 * 1000L
        /** A call this long that left no recording means auto-record is off. */
        private const val NOT_RECORDED_MS = 90_000L
        /** How long a call whose recording isn't one to transcribe is looked
         *  at, in case it's a waiting call's turn and its recording is coming. */
        private const val OTHERS_MS = 5_000L
    }

    data class Result(val recording: Recording, val transcript: Transcript)

    /** The recording file couldn't be read while being written (the app may
     *  need "all files" access on this phone). */
    class NoAccessException(message: String) : Exception(message)

    /** True until the call is over; after that, only finishing up is left
     *  (and a new call needs a session of its own). */
    @Volatile var followingCall = true
        private set

    private val stateDir = File(context.cacheDir, "live").apply { mkdirs() }
    private val tracks = mutableListOf<Track>()
    /** Only so much of each call is transcribed (Settings.callMinutes), in
     *  samples; 0, all of it. Past it, the recording isn't even decoded. */
    private val limit = settings.callSeconds * RATE
    private var handle = 0L
    private var asc = DEFAULT_ASC
    private var sourceRate = 48_000
    private var sawFolder = false
    /** A recording of this call was visible (even if not one to transcribe). */
    private var sawRecording = false
    private var progress: (String, Float) -> Unit = { _, _ -> }

    /**
     * Whether a call is going on — including one on hold, or one waiting.
     * The phone state stays "off hook" through all of that; the audio mode
     * can leave MODE_IN_CALL for a moment while switching calls, so it's
     * only the fallback.
     */
    private fun callGoingOn(): Boolean = try {
        @Suppress("DEPRECATION")
        context.getSystemService(TelephonyManager::class.java).callState != TelephonyManager.CALL_STATE_IDLE
    } catch (e: SecurityException) {
        context.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_IN_CALL
    }

    /** Over = idle for a couple of seconds, so a blip while calls are
     *  switched doesn't end the session. */
    private fun callOver(): Boolean {
        repeat(3) {
            if (callGoingOn()) return false
            Thread.sleep(1_000)
        }
        return !callGoingOn()
    }

    /**
     * Follows the call(s) until the phone is idle, handing each finished
     * transcript to `onDone` (saving it is the caller's job). Throws
     * [NoAccessException] if no recording could be read during the call.
     */
    fun run(callStartMs: Long, progress: (String, Float) -> Unit, onDone: (Result) -> Unit) {
        this.progress = progress
        cleanUpStale()
        trail("a call began" + (if (limit > 0) "; up to ${settings.callMinutes} min of it" else "; all of it"))
        progress("שיחה פעילה — בודקים עם מי היא…", 0f)
        try {
            // During the call.
            var everTracked = false
            val began = SystemClock.elapsedRealtime()
            while (true) {
                discover(callStartMs)
                everTracked = everTracked || tracks.isNotEmpty()
                // The call is recorded, and with no one followed: nothing to
                // wait for, and the rest of the work goes on. Switching to a
                // waiting call starts a session of its own (CallReceiver).
                if (!everTracked && sawRecording && SystemClock.elapsedRealtime() - began >= OTHERS_MS) {
                    Log.i(TAG, "a call with no one followed")
                    trail("a call with no one followed")
                    return
                }
                if (tracks.isNotEmpty()) step(onDone)
                // Look for the recording often until it's there.
                val until = SystemClock.elapsedRealtime() + if (everTracked) POLL_MS else 3_000
                while (callGoingOn() && SystemClock.elapsedRealtime() < until) Thread.sleep(500)
                if (!callGoingOn() && callOver()) break
            }
            followingCall = false

            // After hang-up: let the recorder finish each file, then the rest.
            val endedAt = SystemClock.elapsedRealtime()
            trail("the call is over, ${(endedAt - began) / 1000}s after it was noticed; ${tracks.size} recording(s) to finish")
            progress("השיחה הסתיימה — מסיימים לתמלל אותה…", 0f)
            if (!everTracked) {
                if (!sawRecording) checkAccess(callStartMs)
                return
            }
            Health.callRecorded(context)
            discover(callStartMs)
            for (t in tracks.toList()) {
                t.endedAt = t.endedAt.takeIf { it > 0 } ?: endedAt
                settled(t, SETTLE_MAX_MS)
                finishOrDrop(t, onDone) { finish(t, waitForFinished(t), Device.transcriptionThreads()) }
            }
        } finally {
            followingCall = false
            // Leaves the saved progress of anything unfinished, for a later session.
            tracks.forEach { it.close(deleteState = false) }
            tracks.clear()
            if (handle != 0L) pipeline.closeWhisper(handle)
            handle = 0L
        }
    }

    /** One round during the call: decode what's new in each recording, then
     *  do the most pressing piece of work. */
    private fun step(onDone: (Result) -> Unit) {
        // Deleted meanwhile: nothing more to do.
        tracks.filter { !it.file.exists() }.forEach { it.close(deleteState = true); tracks -= it }
        val finished = Recordings.list(context).associateBy { it.fileName }
        for (t in tracks) t.decode(final = false)

        // A call that ended (e.g. the one that was waiting): finish it now.
        // Listed isn't over, though (Samsung's recorder lists a recording from its first second): not
        // while it's the only call going on, and only once its file has stayed the same for 5 seconds.
        tracks.firstOrNull { finished.containsKey(it.name) && (tracks.size > 1 || !callGoingOn()) }?.let { t ->
            if (!settled(t, SETTLE_MS)) return@let
            trail(
                "${t.name}: listed by the media store while the call goes on (it says ${finished.getValue(t.name).durationMs} ms; " +
                    "${Trail.s(t.pcm.seconds)} read, the file ${t.file.length()} bytes) — finishing it now",
            )
            t.endedAt = SystemClock.elapsedRealtime()
            finishOrDrop(t, onDone) { finish(t, finished.getValue(t.name), LIVE_THREADS) }
            return
        }
        // A call put on hold: transcribe all of it so far and save that.
        tracks.firstOrNull { !it.growing && it.pending > 0 }?.let { t ->
            transcribe(t, t.pcm.size, LIVE_THREADS, "בהמתנה — תומלל עד")
            return
        }
        // The call going on: transcribe the next minute, if there is one.
        tracks.filter { it.pending >= PIECE_SECONDS * RATE }.maxByOrNull { it.pending }?.let { t ->
            val end = t.pcm.size
            transcribe(t, t.pcm.quietPoint(end - 5 * RATE, end - RATE / 2), LIVE_THREADS, "מתמללים את השיחה תוך כדי:")
        }
    }

    /** Finishes a recording and stops following it. If that fails, the
     *  recording is left to the normal after-the-call route, and the session
     *  goes on with the others. */
    private fun finishOrDrop(t: Track, onDone: (Result) -> Unit, finish: () -> Result) {
        try {
            onDone(finish())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "couldn't finish ${t.name}", e)
            trail("${t.name}: couldn't finish it: $e")
        }
        t.close(deleteState = true)
        tracks -= t
    }

    /** Starts following call recordings that appeared since the call began. */
    private fun discover(callStartMs: Long) {
        val root = Environment.getExternalStorageDirectory()
        val files = FOLDERS.mapNotNull { File(root, it).listFiles()?.also { sawFolder = true } }.flatMap { it.asList() }
        val done = File(context.filesDir, "transcripts")
        for (f in files.sortedBy { it.lastModified() }) {
            if (!f.isFile || !f.name.endsWith(".m4a") || f.lastModified() < callStartMs - 10_000) continue
            if (tracks.any { it.name == f.name } || File(done, f.name + ".json").exists()) continue
            sawRecording = true
            Health.callRecorded(context)
            // Only calls to transcribe automatically (all, or chosen contacts).
            if (!settings.autoForContact(Recording(0, Uri.EMPTY, f.name, 0, 0).contact)) continue
            if (tracks.isEmpty()) {
                // A call to transcribe: don't hold gigabytes of memory meanwhile.
                SummaryModel.freeIfIdle()
                audioConfig(f)
            }
            Log.i(TAG, "live-transcribing ${f.name}")
            trail("following ${f.name}: ${f.length()} bytes so far")
            tracks += Track(f)
            progress("השיחה מוקלטת — מתמללים אותה תוך כדי" + if (tracks.size > 1) " (${tracks.last().title})" else "", 0f)
        }
    }

    /** Transcribes a recording up to `until` (samples), in pieces of at most
     *  5 minutes like [Pipeline.run], saving the progress after each. */
    private fun transcribe(t: Track, until: Int, threads: Int, label: String) {
        val end = if (limit > 0) minOf(until, limit) else until
        // Loaded on first use: a call that isn't transcribed doesn't load it.
        if (handle == 0L && end > t.done) handle = pipeline.openWhisper(model)
        while (t.done < end) {
            val cut = if (end - t.done > 300 * RATE) t.pcm.quietPoint(t.done + 295 * RATE, t.done + 300 * RATE) else end
            val start = SystemClock.elapsedRealtime()
            t.raw += pipeline.transcribePiece(handle, t.pcm.read(t.done, cut), t.done.toDouble() / RATE, settings, threads) {}
            t.transcribeMs += SystemClock.elapsedRealtime() - start
            t.done = cut
            t.save()
            progress(
                (if (limit > 0 && t.done >= limit) "תמללנו את ${settings.callMinutes} הדקות הראשונות של השיחה"
                else "$label ${formatTime(t.done.toDouble() / RATE)}") + if (tracks.size > 1) " (${t.title})" else "",
                0f,
            )
        }
    }

    /** The rest of a finished recording, then speakers. */
    private fun finish(t: Track, found: Recording, threads: Int): Result {
        progress("מסיימים לתמלל את השיחה: ${t.title}", 0f)
        t.decode(final = true)
        trail("${t.name}: ${Trail.s(t.pcm.seconds)} read by the end (the file ${t.file.length()} bytes; the media store says ${found.durationMs} ms)")
        val recording = found.copy(durationMs = finishedDurationMs(found))
        // Less audio than the finished recording holds: reading it while it
        // grew lost its way (a call of 42s came out as its first 8s). It has
        // its index now, so it's decoded the normal way.
        val whole = (recording.durationMs * RATE / 1000).toInt().let { if (limit > 0) minOf(it, limit) else it }
        if (whole - t.pcm.size > 2 * RATE) t.decodeFinished(recording.uri)
        else trail("${t.name}: the finished recording is ${recording.durationMs} ms; what was read is kept")
        // Only the call's start: the speakers and the length are of it too.
        val cut = limit > 0 && (t.pcm.size > limit + RATE || recording.durationMs > (limit / RATE + 1) * 1000L)
        if (cut && t.pcm.size > maxOf(limit, t.done)) t.pcm.truncate(maxOf(limit, t.done))
        transcribe(t, t.pcm.size, threads, "מסיימים לתמלל את השיחה:")
        val transcript = pipeline.finish(
            t.pcm, t.raw, model, settings, t.decodeMs, t.transcribeMs, progress,
            afterCallMs = 1,  // placeholder, set below once speakers are done
        )
        val afterCall = SystemClock.elapsedRealtime() - t.endedAt
        trail("${t.name}: transcribed ${Trail.s(transcript.duration)}" + (if (cut) " (the start, by the limit)" else ""))
        return Result(
            recording,
            transcript.copy(
                wholeDuration = if (cut) maxOf(recording.durationMs / 1000.0, t.pcm.seconds) else null,
                timings = transcript.timings?.copy(afterCallMs = afterCall),
            ),
        )
    }

    /** The finished recording's length, from its own index: the media
     *  store's (`found.durationMs`) is still 0, or the half-written file's,
     *  right after hang-up — a 13-second call was finished at what was read
     *  live, and offered whole only later (22.10.2026). The index is written
     *  at hang-up: waited for, up to a few seconds. */
    private fun finishedDurationMs(found: Recording): Long {
        val deadline = SystemClock.elapsedRealtime() + INDEX_WAIT_MS
        while (true) {
            val ms = runCatching {
                MediaMetadataRetriever().run {
                    try {
                        setDataSource(context, found.uri)
                        extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    } finally {
                        release()
                    }
                }
            }.getOrNull()
            if (ms != null && ms > 0) {
                if (ms > found.durationMs + 1000) Log.i(TAG, "${found.fileName}: ${ms}ms long, the media store said ${found.durationMs}ms")
                trail("${found.fileName}: its index says $ms ms (${INDEX_WAIT_MS - (deadline - SystemClock.elapsedRealtime())} ms waited)")
                return maxOf(ms, found.durationMs)
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                trail("${found.fileName}: no length in its index after ${INDEX_WAIT_MS} ms; the media store's ${found.durationMs} ms it is")
                return found.durationMs
            }
            Thread.sleep(1_000)
        }
    }

    /** Whether `t`'s file stays the same size for [SETTLE_MS], waited for up
     *  to `maxMs` (at least that long): more may still be on its way. */
    private fun settled(t: Track, maxMs: Long): Boolean {
        val start = SystemClock.elapsedRealtime()
        var size = t.file.length()
        var since = start
        while (true) {
            Thread.sleep(500)
            val now = SystemClock.elapsedRealtime()
            val s = t.file.length()
            if (s != size) {
                size = s
                since = now
            }
            if (now - since >= SETTLE_MS) {
                trail("${t.name}: the file stayed at $size bytes for ${SETTLE_MS / 1000}s (${now - start} ms waited)")
                return true
            }
            if (now - start >= maxOf(maxMs, SETTLE_MS)) {
                // (During a call it's looked at every round: said only after it.)
                if (maxMs > SETTLE_MS) trail("${t.name}: still growing (${size} bytes) after ${now - start} ms")
                return false
            }
        }
    }

    /** A line in the call's trail (Trail): what was decided, and on what. */
    private fun trail(text: String) = Trail.note(context, text)

    /** Nothing could be read during the call: say why, if it's a lack of access. */
    private fun checkAccess(callStartMs: Long) {
        if (!sawFolder) {
            trail("can't list the call-recordings folder")
            throw NoAccessException("can't list the call-recordings folder")
        }
        // A recording of this call exists now, but wasn't visible while it
        // was being written: Android hid it from the app.
        Thread.sleep(5_000)
        if (Recordings.list(context).any {
                it.addedSec * 1000 >= callStartMs - 10_000 && !Store.has(context, it) && settings.autoForContact(it.contact)
            }) {
            trail("the recording wasn't visible during the call")
            throw NoAccessException("the recording wasn't visible during the call")
        }
        // Otherwise there was no recording: auto-record is probably off — if
        // the call went on for a while (an unanswered call isn't recorded).
        if (System.currentTimeMillis() - callStartMs > NOT_RECORDED_MS) Health.callNotRecorded(context)
    }

    /** Waits until the recorder has finished the file and MediaStore lists it. */
    private fun waitForFinished(t: Track): Recording {
        val start = SystemClock.elapsedRealtime()
        val deadline = start + 60_000
        while (SystemClock.elapsedRealtime() < deadline) {
            Recordings.list(context).firstOrNull { it.fileName == t.name }?.let {
                trail("${t.name}: listed by the media store ${SystemClock.elapsedRealtime() - start} ms after the call")
                return it
            }
            Thread.sleep(1_000)
        }
        trail("${t.name}: not listed by the media store a minute after the call")
        throw IllegalStateException("${t.name} didn't finish saving")
    }

    /** The recorder's audio settings (AudioSpecificConfig and sample rate),
     *  read from the newest finished recording; Samsung's are fixed. */
    private fun audioConfig(current: File) {
        val previous = Recordings.list(context).firstOrNull { it.fileName != current.name && it.fileName.endsWith(".m4a") }
            ?: return
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, previous.uri, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val csd = f.getByteBuffer("csd-0")
                if (f.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC && csd != null) {
                    asc = ByteArray(csd.remaining()).also { csd.get(it) }
                    sourceRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    return
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "couldn't read audio settings from ${previous.fileName}", e)
        } finally {
            ex.release()
        }
    }

    private fun cleanUpStale() {
        val now = System.currentTimeMillis()
        stateDir.listFiles()?.filter { now - it.lastModified() > STALE_MS }?.forEach { it.delete() }
    }

    /** A call recording being followed. Its audio so far is in `pcm`
     *  (16kHz), of which the first `done` samples are transcribed. */
    private inner class Track(val file: File) {
        val name: String = file.name
        val title = Recording(0, Uri.EMPTY, name, 0, 0).title
        private val stateFile = File(stateDir, "$name.json")
        val pcm = PcmFile(File(stateDir, "$name.pcm"))
        private val decoder = WhisperLib.nativeGrowingOpen(asc)
        private val sink = PcmSink(pcm, sourceRate)
        var done = 0
        val raw = mutableListOf<RawSegment>()
        var decodeMs = 0L
        var transcribeMs = 0L
        /** Whether the file grew since the previous look. */
        var growing = true
            private set
        private var lastLength = -1L
        /** When its call ended, as far as is known. */
        var endedAt = 0L
        /** Said once in the trail: the file grew, and nothing new could be read from it. */
        private var stuckSaid = false

        /** Audio decoded and not transcribed yet, up to the limit. */
        val pending: Int get() = (if (limit > 0) minOf(pcm.size, limit) else pcm.size) - done

        init {
            check(decoder != 0L) { "couldn't start the audio decoder" }
            if (!resume()) pcm.truncate(0)
        }

        fun decode(final: Boolean) {
            val length = file.length()
            growing = length != lastLength
            lastLength = length
            if (!growing && !final) return
            // Past the call's start that's transcribed: nothing to decode for.
            if (limit > 0 && pcm.size >= limit) return
            val t = SystemClock.elapsedRealtime()
            val before = pcm.size
            while (true) {  // a piece at a time
                val audio = WhisperLib.nativeGrowingDecode(decoder, file.path, final)
                    ?: run {
                        trail("$name: can't be read while it's being recorded")
                        throw NoAccessException("can't read $name while it's being recorded")
                    }
                if (audio.isEmpty()) break
                sink.write(audio)
            }
            if (final) sink.flush()
            if (!final && pcm.size == before && pcm.size > 0 && !stuckSaid) {
                stuckSaid = true
                trail("$name: grew to $length bytes, and nothing new could be read (${Trail.s(pcm.seconds)} so far)")
            }
            decodeMs += SystemClock.elapsedRealtime() - t
        }

        /** All of the finished recording, in place of what was read while it
         *  grew; what's transcribed stays (the audio starts at the same
         *  point). If it can't be decoded, what there is stays. */
        fun decodeFinished(uri: Uri) {
            Log.w(TAG, "$name: ${formatTime(pcm.seconds)} read during the call, decoding the finished recording")
            val t = SystemClock.elapsedRealtime()
            val file = File(stateDir, "$name.whole.pcm").apply { delete() }
            try {
                PcmFile(file).use { whole ->
                    AudioDecoder.decode(context, uri, whole)
                    trail("$name: ${Trail.s(pcm.seconds)} read during the call; the finished recording decodes to ${Trail.s(whole.seconds)}")
                    if (whole.size <= pcm.size) return
                    pcm.truncate(0)
                    var i = 0
                    while (i < whole.size) {
                        val j = minOf(whole.size, i + 60 * RATE)
                        pcm.append(whole.read(i, j))
                        i = j
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "couldn't decode the finished $name", e)
                trail("$name: couldn't decode the finished recording: $e")
            } finally {
                file.delete()
                decodeMs += SystemClock.elapsedRealtime() - t
            }
        }

        /** Saves progress: what's transcribed, and how far into the file the
         *  audio in `pcm` goes. Audio first, so the two always match. */
        fun save() {
            pcm.sync()
            val json = JSONObject()
                .put("offset", WhisperLib.nativeGrowingOffset(decoder))
                .put("samples", pcm.size)
                .put("done", done)
                .put("decodeMs", decodeMs)
                .put("transcribeMs", transcribeMs)
                .put("raw", JSONArray().apply { raw.forEach { put(it.toJson()) } })
            val tmp = File(stateDir, "$name.json.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(json.toString().toByteArray())
                out.fd.sync()
            }
            tmp.renameTo(stateFile)
        }

        /** Continues from saved progress, if there's any that fits. */
        private fun resume(): Boolean {
            if (!stateFile.exists()) return false
            return try {
                val json = JSONObject(stateFile.readText())
                val samples = json.getInt("samples")
                if (pcm.size < samples) return false
                pcm.truncate(samples)
                WhisperLib.nativeGrowingResumeAt(decoder, json.getLong("offset"))
                done = json.getInt("done")
                decodeMs = json.getLong("decodeMs")
                transcribeMs = json.getLong("transcribeMs")
                val arr = json.getJSONArray("raw")
                for (i in 0 until arr.length()) raw += rawSegmentFromJson(arr.getJSONObject(i))
                Log.i(TAG, "resuming $name at ${formatTime(done.toDouble() / RATE)}")
                true
            } catch (e: Exception) {
                Log.w(TAG, "couldn't resume $name", e)
                raw.clear()
                done = 0
                decodeMs = 0
                transcribeMs = 0
                WhisperLib.nativeGrowingResumeAt(decoder, 0)
                false
            }
        }

        fun close(deleteState: Boolean) {
            sink.close()
            WhisperLib.nativeGrowingFree(decoder)
            pcm.close()
            if (deleteState) {
                stateFile.delete()
                pcm.file.delete()
            }
        }
    }
}

private fun RawSegment.toJson(): JSONObject = JSONObject()
    .put("start", start)
    .put("end", end)
    .put("text", text)
    .put("words", JSONArray().apply { words.forEach { put(JSONArray().put(it[0]).put(it[1])) } })

private fun rawSegmentFromJson(o: JSONObject): RawSegment {
    val w = o.getJSONArray("words")
    return RawSegment(
        o.getDouble("start"), o.getDouble("end"), o.getString("text"),
        List(w.length()) { w.getJSONArray(it).let { p -> doubleArrayOf(p.getDouble(0), p.getDouble(1)) } },
    )
}
