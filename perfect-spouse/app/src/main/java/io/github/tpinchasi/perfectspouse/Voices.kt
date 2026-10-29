package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.sqrt

/**
 * The voices of the people the owner chose to take requests from, out loud
 * (VoiceRequests): each recorded once, saying the owner's name a few times
 * and a sentence (ui/VoiceRequests.kt), kept as voiceprints, as the owner's
 * own voice is (MyVoice, the same model). Only on the phone; the owner
 * removes one in Settings.
 */
object Voices {
    private const val TAG = "Voices"
    /** A sentence is someone's if it's at least this similar to their voice… */
    private const val MIN_SIMILARITY = 0.40f
    /** …and clearly more than to anyone else's, the owner's included. */
    private const val MIN_MARGIN = 0.05f

    data class Voice(val person: String, val samples: List<FloatArray>) {
        val centroid: FloatArray by lazy { normalize(FloatArray(samples[0].size) { i -> samples.sumOf { normalize(it)[i].toDouble() }.toFloat() }) }
    }

    private fun dir(context: Context) = File(context.filesDir, "voices").apply { mkdirs() }

    /** One file per person, named by a hash of the name (any letters, any length). */
    private fun file(context: Context, person: String) = File(dir(context), "%08x.json".format(person.hashCode()))

    fun all(context: Context): List<Voice> = dir(context).listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
        try {
            val o = JSONObject(f.readText())
            val arr = o.getJSONArray("samples")
            Voice(o.getString("person"), List(arr.length()) { i -> arr.getJSONArray(i).let { e -> FloatArray(e.length()) { e.getDouble(it).toFloat() } } })
                .takeIf { it.samples.isNotEmpty() }
        } catch (e: Exception) {
            Log.w(TAG, "unreadable voice ${f.name}", e)
            null
        }
    }.sortedBy { it.person }

    fun save(context: Context, person: String, samples: List<FloatArray>) {
        val o = JSONObject().put("person", person).put("samples", JSONArray().apply {
            samples.forEach { s -> put(JSONArray().apply { s.forEach { put(it.toDouble()) } }) }
        })
        val f = file(context, person)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(f)
    }

    fun forget(context: Context, person: String) {
        file(context, person).delete()
    }

    /** A voiceprint of `audio` (16 kHz). */
    fun voiceprint(context: Context, audio: ShortArray): FloatArray? {
        val f = File.createTempFile("request", ".pcm", context.cacheDir)
        try {
            PcmFile(f).use { pcm ->
                pcm.append(FloatArray(audio.size) { audio[it] / 32768f })
                return MyVoice.voiceprint(context, pcm)
            }
        } finally {
            f.delete()
        }
    }

    /** Whose voice `print` is, of those chosen, and how similar; null: no one's (or the owner's). */
    fun whose(context: Context, print: FloatArray, log: (String) -> Unit = {}): Pair<String, Float>? {
        val v = normalize(print)
        val sims = all(context).map { it.person to cosine(v, it.centroid) }.sortedByDescending { it.second }
        val owner = MyVoice.load(context).centroid?.let { cosine(v, it) }
        log("voices: " + sims.joinToString { "${it.first} %.2f".format(it.second) } + (owner?.let { ", owner %.2f".format(it) } ?: ""))
        val best = sims.firstOrNull() ?: return null
        val next = maxOf(sims.getOrNull(1)?.second ?: -1f, owner ?: -1f)
        return best.takeIf { it.second >= MIN_SIMILARITY && it.second - next >= MIN_MARGIN }
    }

    private fun normalize(v: FloatArray): FloatArray {
        val n = sqrt(v.sumOf { it.toDouble() * it }).toFloat().takeIf { it > 0 } ?: return v
        return FloatArray(v.size) { v[it] / n }
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float = a.indices.sumOf { a[it].toDouble() * b[it] }.toFloat()
}
