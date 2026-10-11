package io.github.tpinchasi.calltranscripts

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.sqrt

/**
 * The phone owner's voice and name, so calls get labelled "<your name>" and
 * "<the contact>" instead of "Speaker 1/2".
 *
 * A voiceprint is a speaker embedding from the same model speaker
 * identification uses (sherpa-onnx, diarize_jni.cpp). The owner's voice is a
 * set of voiceprints — from a recording made in Settings, and from calls
 * where they tapped "This is me" (their voice as it sounds in calls, the best
 * reference) — compared by cosine similarity with each speaker of a call.
 */
object Voice {
    private const val TAG = "Voice"
    /** A speaker is the owner if their voiceprint is at least this similar
     *  to the owner's… */
    private const val MIN_SIMILARITY = 0.35f
    /** …and clearly more similar than any other speaker in the call. */
    private const val MIN_MARGIN = 0.10f
    /** Speech used per speaker: their longest stretches, up to this long. */
    private const val MAX_SECONDS = 90.0

    init {
        System.loadLibrary("whisperjni")
    }

    data class Profile(val name: String, val samples: List<FloatArray>) {
        val hasVoice: Boolean get() = samples.isNotEmpty()
        /** The average of the (normalized) voiceprints. */
        val centroid: FloatArray? by lazy {
            if (samples.isEmpty()) null
            else normalize(FloatArray(samples[0].size) { i -> samples.sumOf { normalize(it)[i].toDouble() }.toFloat() })
        }
    }

    private fun file(context: Context) = File(context.filesDir, "voice.json")

    fun load(context: Context): Profile {
        val f = file(context)
        if (!f.exists()) return Profile("", emptyList())
        return try {
            val o = JSONObject(f.readText())
            val arr = o.getJSONArray("samples")
            Profile(o.optString("name"), List(arr.length()) { i ->
                arr.getJSONArray(i).let { e -> FloatArray(e.length()) { e.getDouble(it).toFloat() } }
            })
        } catch (e: Exception) {
            Log.w(TAG, "unreadable voice profile", e)
            Profile("", emptyList())
        }
    }

    fun save(context: Context, p: Profile) {
        val o = JSONObject()
            .put("name", p.name)
            .put("samples", JSONArray().apply {
                p.samples.forEach { s -> put(JSONArray().apply { s.forEach { put(it.toDouble()) } }) }
            })
        val tmp = File(context.filesDir, "voice.json.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file(context))
    }

    fun setName(context: Context, name: String) = save(context, load(context).copy(name = name.trim()))

    fun addSample(context: Context, voiceprint: FloatArray) {
        val p = load(context)
        save(context, p.copy(samples = p.samples + voiceprint))
    }

    fun forgetVoice(context: Context) = save(context, load(context).copy(samples = emptyList()))

    /** A voiceprint of all of a [PcmFile] (e.g. the owner's recording). */
    fun voiceprint(context: Context, pcm: PcmFile): FloatArray? =
        embedding(context, pcm, floatArrayOf(0f, pcm.seconds.toFloat()))

    /**
     * Each speaker's voiceprint, from their longer stretches of speech (the
     * edges trimmed, where the other speaker may still be talking). Null for
     * a speaker who said too little.
     */
    fun speakerVoices(context: Context, pcm: PcmFile, segments: List<Segment>, speakers: Int): List<FloatArray?> =
        List(speakers) { spk ->
            val ranges = mutableListOf<Float>()
            var total = 0.0
            for (s in segments.filter { it.speaker == spk && it.end - it.start >= 1.0 }.sortedByDescending { it.end - it.start }) {
                if (total >= MAX_SECONDS) break
                ranges += (s.start + 0.15).toFloat()
                ranges += (s.end - 0.15).toFloat()
                total += s.end - s.start - 0.3
            }
            if (total < 3.0) null else embedding(context, pcm, ranges.toFloatArray())
        }

    /**
     * Names the speakers of a call: the owner gets their name, and in a
     * two-person call the other one gets the contact's. Only default
     * ("Speaker N") names are replaced, so names set by hand stay.
     */
    fun label(context: Context, t: Transcript, recording: Recording): Transcript {
        val profile = load(context)
        val me = profile.centroid ?: return t
        val voices = t.voices ?: return t
        if (profile.name.isBlank() || t.speakers.isEmpty()) return t
        val sims = voices.map { v -> v?.let { cosine(normalize(it), me) } ?: -1f }
        Log.i(TAG, "${recording.fileName}: similarity to owner ${sims.joinToString { "%.2f".format(it) }}")
        val best = sims.indices.maxByOrNull { sims[it] } ?: return t
        val runnerUp = sims.filterIndexed { i, _ -> i != best }.maxOrNull() ?: -1f
        if (sims[best] < MIN_SIMILARITY || sims[best] - runnerUp < MIN_MARGIN) return t
        return named(t, best, profile.name, recording)
    }

    /** `t` with speaker `me` named `name` and, in a two-person call, the
     *  other speaker named after the contact. Replaces default names only —
     *  or, with `force` (the user said "this is me"), the owner's name in any
     *  case and the other's if it was the owner's name (a wrong guess). */
    fun named(t: Transcript, me: Int, name: String, recording: Recording, force: Boolean = false): Transcript {
        val names = t.speakers.toMutableList()
        fun isDefault(i: Int) = names[i] == "Speaker ${i + 1}"
        if (force || isDefault(me)) names[me] = name
        if (names.size == 2) {
            val other = 1 - me
            if (isDefault(other) || (force && names[other] == name)) {
                names[other] = recording.contact?.takeIf { it != name } ?: "Speaker ${other + 1}"
            }
        }
        return t.copy(speakers = names)
    }

    /** Adds voiceprints to a transcript made without them (decoding the
     *  recording again). */
    fun withVoices(context: Context, t: Transcript, recording: Recording): Transcript {
        if (t.voices != null || t.speakers.isEmpty()) return t
        val file = File.createTempFile("voices", ".pcm", context.cacheDir)
        try {
            PcmFile(file).use { pcm ->
                AudioDecoder.decode(context, recording.uri, pcm)
                return t.copy(voices = speakerVoices(context, pcm, t.segments, t.speakers.size))
            }
        } finally {
            file.delete()
        }
    }

    private fun embedding(context: Context, pcm: PcmFile, ranges: FloatArray): FloatArray? =
        nativeEmbedding(pcm.file.path, Diarizer.models(context).second.path, ranges, 2)

    private fun normalize(v: FloatArray): FloatArray {
        val n = sqrt(v.sumOf { it.toDouble() * it }).toFloat().takeIf { it > 0 } ?: return v
        return FloatArray(v.size) { v[it] / n }
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float = a.indices.sumOf { a[it].toDouble() * b[it] }.toFloat()

    /** See diarize_jni.cpp. */
    @JvmStatic private external fun nativeEmbedding(pcmPath: String, model: String, ranges: FloatArray, threads: Int): FloatArray?
}
