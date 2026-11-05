package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.os.SystemClock
import io.github.tpinchasi.calltranscripts.Diarizer
import java.io.File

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

    /** The voiceprint model prepared for this phone's chip, in its module's assets. */
    private fun npuModel(chip: String) = "voiceprint-$chip.bin"

    fun run(context: Context, pcm: PcmFile, numSpeakers: Int, threads: Int): List<Turn> {
        val (segmentation, embedding) = models(context)
        val speakers = if (numSpeakers > 0) numSpeakers else -1
        val r = onNpu(context, pcm, segmentation, embedding, speakers, threads)
            ?: Diarizer.nativeDiarize(pcm.file.path, segmentation.path, embedding.path, speakers, AUTO_THRESHOLD, threads)
            ?: error("speaker identification failed")
        return (0 until r.size / 3)
            .map { Turn(r[3 * it].toDouble(), r[3 * it + 1].toDouble(), r[3 * it + 2].toInt()) }
            .sortedBy { it.start }
    }

    /** The turns, with the voiceprints on the NPU; null to do it all on the CPU. */
    private fun onNpu(context: Context, pcm: PcmFile, segmentation: File, embedding: File, speakers: Int, threads: Int): FloatArray? {
        val model = Npu.chip()?.let(::npuModel)?.takeIf { context.assets.list("speakers")?.contains(it) == true } ?: return null
        if (!Npu.forLoad(context, Npu.Engine.SPEAKERS)) return null
        val t = SystemClock.elapsedRealtime()
        val r = Npu.computing(context, Npu.Engine.SPEAKERS, true) {
            Diarizer.nativeDiarizeOnNpu(
                pcm.file.path, segmentation.path, embedding.path, speakers, AUTO_THRESHOLD, threads,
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
