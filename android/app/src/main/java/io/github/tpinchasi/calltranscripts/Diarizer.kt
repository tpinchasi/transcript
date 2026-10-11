package io.github.tpinchasi.calltranscripts

import android.content.Context
import java.io.File

/** "Who spoke when", via sherpa-onnx — same models and settings as the
 *  desktop app's diarize.py. Models are bundled in assets/diarization/.
 *  Runs in native code straight from the call's [PcmFile] (diarize_jni.cpp):
 *  a long call doesn't fit in a Java array. */
object Diarizer {
    // See AUTO_THRESHOLD in diarize.py: sherpa's default over-splits phone audio.
    private const val AUTO_THRESHOLD = 1.15f

    init {
        System.loadLibrary("whisperjni")
    }

    fun run(context: Context, pcm: PcmFile, numSpeakers: Int, threads: Int): List<Turn> {
        val (segmentation, embedding) = models(context)
        val r = nativeDiarize(
            pcm.file.path, segmentation.path, embedding.path,
            if (numSpeakers > 0) numSpeakers else -1, AUTO_THRESHOLD, threads,
        ) ?: error("speaker identification failed")
        return (0 until r.size / 3)
            .map { Turn(r[3 * it].toDouble(), r[3 * it + 1].toDouble(), r[3 * it + 2].toInt()) }
            .sortedBy { it.start }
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

    /** [start, end, speaker] per turn; see diarize_jni.cpp. */
    @JvmStatic private external fun nativeDiarize(
        pcmPath: String, segmentation: String, embedding: String,
        numSpeakers: Int, threshold: Float, threads: Int,
    ): FloatArray?
}
