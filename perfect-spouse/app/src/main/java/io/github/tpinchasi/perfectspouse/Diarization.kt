package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.os.SystemClock
import io.github.tpinchasi.calltranscripts.Diarizer
import io.github.tpinchasi.calltranscripts.Voice
import java.io.File
import kotlin.math.sqrt

/** "Who spoke when", via sherpa-onnx — same models and settings as the
 *  desktop app's diarize.py. Models are bundled in assets/diarization/.
 *  Runs in native code straight from the call's [PcmFile] (diarize_jni.cpp):
 *  a long call doesn't fit in a Java array.
 *
 *  On a Snapdragon NPU it may use ([Npu]), the voiceprints it makes along
 *  the way are made there: 7 ms each instead of ~200 ms on four CPU cores,
 *  the same voiceprints; an 80-second call's speakers in 6s instead of 21,
 *  the same turns (S25 Ultra, 5.11.2026). Qualcomm's runtime for it and the
 *  model prepared for the phone's chip come from Google Play, to phones with
 *  that chip only (a module per chip: speakers/, android/npu/build-speakers.sh).
 *  Without them (another phone, an APK from elsewhere), on the CPU as before. */
object Diarization {
    // See AUTO_THRESHOLD in diarize.py: sherpa's default over-splits phone audio.
    private const val AUTO_THRESHOLD = 1.15f

    /*
     * Who's who, in two steps. sherpa groups 10-second stretches by their
     * voiceprints, and asked for 2 groups it can put both people in one: the
     * stretches where both talk at once are unlike either voice, so they're
     * the last to join, and the two voices join first. A call of 3:24 came
     * out 146s to one speaker and 2s to the other (5.11.2026), and so did a
     * 1:20 one. No one threshold fits every call either (0.9 split that one
     * and joined another). So: sherpa splits finely (SPLIT), then each group
     * gets one voiceprint from up to VOICE_SECONDS of its longer turns, much
     * steadier than a stretch's, and the closest groups are joined until
     * there are as many as wanted and the closest two are unlike
     * (SAME_VOICE). Groups too short for a voiceprint are where both talk at
     * once, or noise: left out, the words there go to the nearest speaker.
     * On the Mac, of 16 calls: the 14 where 2 groups were right came out the
     * same (97-100% of the time); the two above, 83s/60s and 26s/38s. One
     * person's groups were 0.64-0.91 alike, two people's 0.05-0.41; 30 seconds
     * of a group's speech gave the same speakers as 60.
     */
    private const val SPLIT = 0.7f
    private const val SAME_VOICE = 0.6f
    private const val VOICE_SECONDS = 30.0
    /** A group with less speech than this in turns of a second or more has no voiceprint. */
    private const val MIN_VOICE_SECONDS = 3.0

    /** The voiceprint model prepared for this phone's chip, in its module's assets. */
    private fun npuModel(chip: String) = "voiceprint-$chip.bin"

    fun run(context: Context, pcm: PcmFile, numSpeakers: Int, threads: Int): List<Turn> {
        val (segmentation, embedding) = models(context)
        fun diarize(speakers: Int, threshold: Float): List<Turn> {
            val r = onNpu(context, pcm, segmentation, embedding, speakers, threshold, threads)
                ?: Diarizer.nativeDiarize(pcm.file.path, segmentation.path, embedding.path, speakers, threshold, threads)
                ?: error("speaker identification failed")
            return (0 until r.size / 3)
                .map { Turn(r[3 * it].toDouble(), r[3 * it + 1].toDouble(), r[3 * it + 2].toInt()) }
                .sortedBy { it.start }
        }
        if (numSpeakers <= 0) return diarize(-1, AUTO_THRESHOLD)
        val fine = diarize(-1, SPLIT)
        val t = SystemClock.elapsedRealtime()
        var where = "the CPU"
        val joined = joinAll(fine, numSpeakers) { groups ->
            voiceprints(context, pcm, embedding, groups, threads).also { where = it.second }.first
        }
        if (joined != null) {
            Trail.note(
                context,
                "speakers: ${fine.map { it.speaker }.distinct().size} groups, ${joined.map { it.speaker }.distinct().size} " +
                    "speaker(s) by their voiceprints on $where in ${"%.1f".format((SystemClock.elapsedRealtime() - t) / 1000.0)}s",
            )
            return joined
        }
        // Too little speech for a voiceprint: sherpa's own groups.
        return diarize(numSpeakers, AUTO_THRESHOLD)
    }

    /**
     * Finely split `turns` joined into at most `most` speakers by their
     * voiceprints (see SPLIT); null if no group has enough speech for one.
     * `voiceprint` makes one from [start, end] pairs, in seconds.
     */
    internal fun join(turns: List<Turn>, most: Int, voiceprint: (FloatArray) -> FloatArray?): List<Turn>? =
        joinAll(turns, most) { all -> all.map(voiceprint) }

    /** As [join], with every group's voiceprint made at once (`voiceprints`: one per group's ranges, in order). */
    internal fun joinAll(turns: List<Turn>, most: Int, voiceprints: (List<FloatArray>) -> List<FloatArray?>): List<Turn>? {
        class Group(val ids: MutableSet<Int>, var seconds: Double, var voice: FloatArray)
        val wanted = turns.groupBy { it.speaker }.mapNotNull { (id, own) ->
            val ranges = mutableListOf<Float>()
            var used = 0.0
            for (t in own.filter { it.end - it.start >= 1.0 }.sortedByDescending { it.end - it.start }) {
                if (used >= VOICE_SECONDS) break
                ranges += (t.start + 0.15).toFloat()
                ranges += (t.end - 0.15).toFloat()
                used += t.end - t.start - 0.3
            }
            if (used < MIN_VOICE_SECONDS) null else Triple(id, own.sumOf { it.end - it.start }, ranges.toFloatArray())
        }
        if (wanted.isEmpty()) return null
        val voices = voiceprints(wanted.map { it.third })
        val groups = wanted.zip(voices).mapNotNull { (w, v) ->
            v?.takeIf { x -> x.none { it.isNaN() } }?.let { Group(mutableSetOf(w.first), w.second, normalize(it)) }
        }.toMutableList()
        if (groups.isEmpty()) return null
        while (groups.size > 1) {
            var a = 0
            var b = 1
            var best = -2f
            for (i in groups.indices) for (j in i + 1 until groups.size) {
                val c = dot(groups[i].voice, groups[j].voice)
                if (c > best) { best = c; a = i; b = j }
            }
            if (groups.size <= most && best < SAME_VOICE) break
            val x = groups[a]
            val y = groups[b]
            x.voice = normalize(FloatArray(x.voice.size) { (x.voice[it] * x.seconds + y.voice[it] * y.seconds).toFloat() })
            x.seconds += y.seconds
            x.ids += y.ids
            groups.removeAt(b)
        }
        val speaker = groups.withIndex().flatMap { (i, g) -> g.ids.map { it to i } }.toMap()
        return turns.mapNotNull { t -> speaker[t.speaker]?.let { t.copy(speaker = it) } }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float = a.indices.sumOf { a[it].toDouble() * b[it] }.toFloat()

    private fun normalize(v: FloatArray): FloatArray {
        val n = sqrt(v.sumOf { it.toDouble() * it }).toFloat().takeIf { it > 0 } ?: return v
        return FloatArray(v.size) { v[it] / n }
    }

    /**
     * Every group's voiceprint (Voice.nativeEmbeddings), the model loaded
     * once: on the NPU where the speakers' voiceprints go there (onNpu), in
     * pieces of its 10 seconds averaged (on 16 calls on the Mac, the same
     * speakers as one voiceprint each, 6.11.2026); else on the CPU. And where.
     */
    private fun voiceprints(context: Context, pcm: PcmFile, embedding: File, groups: List<FloatArray>, threads: Int): Pair<List<FloatArray?>, String> {
        val model = Npu.chip()?.let(::npuModel)?.takeIf { context.assets.list("speakers")?.contains(it) == true }
        val onNpu = model != null && Npu.forLoad(context, Npu.Engine.SPEAKERS)
        val r = (if (onNpu) Npu.computing(context, Npu.Engine.SPEAKERS, true) {
            Voice.nativeEmbeddings(
                pcm.file.path, embedding.path, groups.toTypedArray(), threads,
                context.applicationInfo.nativeLibraryDir, context.assets, "speakers/$model",
            )
        } else null) ?: Voice.nativeEmbeddings(pcm.file.path, embedding.path, groups.toTypedArray(), threads, null, null, null)
            ?: return groups.map { null } to "the CPU"
        val dim = (r.size - 1) / groups.size.coerceAtLeast(1)
        val npu = r.last() == 1f
        return groups.indices.map { i -> r.copyOfRange(i * dim, (i + 1) * dim).takeIf { v -> v.none { it.isNaN() } } } to
            if (npu) "the NPU" else "the CPU"
    }

    /** The turns, with the voiceprints on the NPU; null to do it all on the CPU. */
    private fun onNpu(context: Context, pcm: PcmFile, segmentation: File, embedding: File, speakers: Int, threshold: Float, threads: Int): FloatArray? {
        val model = Npu.chip()?.let(::npuModel)?.takeIf { context.assets.list("speakers")?.contains(it) == true } ?: return null
        if (!Npu.forLoad(context, Npu.Engine.SPEAKERS)) return null
        val t = SystemClock.elapsedRealtime()
        val r = Npu.computing(context, Npu.Engine.SPEAKERS, true) {
            Diarizer.nativeDiarizeOnNpu(
                pcm.file.path, segmentation.path, embedding.path, speakers, threshold, threads,
                context.applicationInfo.nativeLibraryDir, context.assets, "speakers/$model",
            )
        } ?: return null
        if (r.isEmpty()) {
            Npu.failed(context, Npu.Engine.SPEAKERS, Diarizer.nativeNpuWhy())
            return null
        }
        val (there, here) = r[r.size - 2].toInt() to r[r.size - 1].toInt()
        Trail.note(
            context,
            "speakers: $there voiceprints on the NPU" + (if (here > 0) ", $here on the CPU" else "") +
                " in ${(SystemClock.elapsedRealtime() - t) / 1000}s",
        )
        return r.copyOf(r.size - 2)
    }

    /** sherpa's C API reads models from files, so they're copied out of the
     *  APK once (~30MB): (segmentation, embedding). */
    fun models(context: Context): Pair<File, File> {
        val dir = File(context.filesDir, "diarization").apply { mkdirs() }
        val files = listOf("segmentation.onnx", "embedding.onnx").map { name ->
            File(dir, name).also { f ->
                val size = context.assets.openFd("diarization/$name").use { it.length }
                if (f.length() != size) {
                    val tmp = File(dir, "$name.tmp")
                    context.assets.open("diarization/$name").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    tmp.renameTo(f)
                }
            }
        }
        return files[0] to files[1]
    }
}
