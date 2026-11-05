package io.github.tpinchasi.calltranscripts

// JNI bindings to the native engine this app shares with Call Transcripts
// (../android/app/src/main/cpp). Their package and class names are fixed by
// the native code's symbol names (Java_io_github_tpinchasi_calltranscripts_…),
// so they live here, apart from the app's own code; they hold nothing but the
// native functions. See the comments in the native sources.

/** whisper.cpp (whisper_jni.cpp). */
object WhisperLib {
    init {
        System.loadLibrary("whisperjni")
    }

    @Volatile private var backendsLoaded = false

    /** Loads the CPU backend best suited to this phone; safe to call repeatedly. */
    fun init(libDir: String) {
        if (backendsLoaded) return
        synchronized(this) {
            if (!backendsLoaded) {
                nativeLoadBackends(libDir)
                backendsLoaded = true
            }
        }
    }

    fun interface ProgressListener {
        fun onProgress(percent: Int)
    }

    @JvmStatic external fun nativeLoadBackends(libDir: String)
    /** Loads the NPU's backend (once); true if the NPU is then there to use. */
    @JvmStatic external fun nativeLoadNpu(libDir: String): Boolean
    /** The NPU's name ("HTP0") if its backend loaded and the app may use it; null if not. */
    @JvmStatic external fun nativeNpu(): String?
    /** `npu`: the encoder on the NPU ([nativeNpu]); the decoder stays on the CPU. */
    @JvmStatic external fun nativeInit(modelPath: String, npu: Boolean): Long
    @JvmStatic external fun nativeInitFromAsset(assets: android.content.res.AssetManager, path: String, npu: Boolean): Long
    @JvmStatic external fun nativeFree(handle: Long)
    @JvmStatic external fun nativeCancel(handle: Long)
    @JvmStatic external fun nativeSystemInfo(): String

    /** Streaming resampler: open, feed blocks, free. */
    @JvmStatic external fun nativeResamplerOpen(inRate: Int, outRate: Int): Long
    /** The output for the input so far; `last` flushes the end. */
    @JvmStatic external fun nativeResample(handle: Long, input: FloatArray, last: Boolean): FloatArray
    @JvmStatic external fun nativeResamplerFree(handle: Long)

    /** Decoder for a call recording that's still being written (no MP4
     *  index yet; see aac_growing.c). Each decode returns only the audio
     *  written since the previous one. */
    @JvmStatic external fun nativeGrowingOpen(audioSpecificConfig: ByteArray): Long
    /** Mono float PCM at the stream's rate; `final` = the file is complete.
     *  Null if the file can't be opened. */
    @JvmStatic external fun nativeGrowingDecode(handle: Long, path: String, final: Boolean): FloatArray?
    @JvmStatic external fun nativeGrowingOffset(handle: Long): Long
    @JvmStatic external fun nativeGrowingResumeAt(handle: Long, offset: Long)
    @JvmStatic external fun nativeGrowingFree(handle: Long)

    /** Returns UTF-8 JSON bytes (see whisper_jni.cpp), or null if cancelled/failed. */
    @JvmStatic external fun nativeTranscribe(
        handle: Long,
        samples: FloatArray,
        language: String?,
        threads: Int,
        beamSize: Int,
        listener: ProgressListener?,
    ): ByteArray?

    /** As nativeTranscribe, with the encoder over `audioCtx` (50 per second)
     *  rather than the whole 30 seconds: for a short recording. */
    @JvmStatic external fun nativeTranscribeWindow(
        handle: Long,
        samples: FloatArray,
        language: String?,
        threads: Int,
        beamSize: Int,
        audioCtx: Int,
        listener: ProgressListener?,
    ): ByteArray?
}

/** sherpa-onnx speaker identification (diarize_jni.cpp). */
object Diarizer {
    init {
        System.loadLibrary("whisperjni")
    }

    /** [start, end, speaker] per turn, from a 16kHz 16-bit PCM file. */
    @JvmStatic external fun nativeDiarize(
        pcmPath: String, segmentation: String, embedding: String,
        numSpeakers: Int, threshold: Float, threads: Int,
    ): FloatArray?

    /** As [nativeDiarize] with the voiceprints on the NPU (Qualcomm's QNN
     *  libraries in `libDir`, the model for this chip at `model` in
     *  `assets`): the turns, then how many voiceprints were made on the NPU
     *  and on the CPU. Empty if the NPU couldn't be used ([nativeNpuWhy]). */
    @JvmStatic external fun nativeDiarizeOnNpu(
        pcmPath: String, segmentation: String, embedding: String,
        numSpeakers: Int, threshold: Float, threads: Int,
        libDir: String, assets: android.content.res.AssetManager, model: String,
    ): FloatArray?

    @JvmStatic external fun nativeNpuWhy(): String
}

/** sherpa-onnx speaker embeddings — voiceprints (diarize_jni.cpp). */
object Voice {
    init {
        System.loadLibrary("whisperjni")
    }

    /** A voiceprint of the speech in `ranges` ([start, end] seconds pairs). */
    @JvmStatic external fun nativeEmbedding(pcmPath: String, model: String, ranges: FloatArray, threads: Int): FloatArray?

    /** Voiceprints of several groups' speech (`groups`: each [start, end] seconds pairs), the model
     *  loaded once; on the NPU (`npuModel`, as Diarizer.nativeDiarizeOnNpu) in pieces of at most its
     *  10 seconds, averaged. groups × dim values (NaN: too little speech), then 1 if the NPU was used. */
    @JvmStatic external fun nativeEmbeddings(
        pcmPath: String, model: String, groups: Array<FloatArray>, threads: Int,
        libDir: String?, assets: android.content.res.AssetManager?, npuModel: String?,
    ): FloatArray?
}
