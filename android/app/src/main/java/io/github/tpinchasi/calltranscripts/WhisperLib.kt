package io.github.tpinchasi.calltranscripts

/** JNI bindings to whisper.cpp (src/main/cpp/whisper_jni.cpp). */
object WhisperLib {
    init {
        System.loadLibrary("whisperjni")
    }

    @Volatile private var backendsLoaded = false

    /** Loads the CPU backend best suited to this phone; safe to call repeatedly. */
    fun init(context: android.content.Context) {
        if (backendsLoaded) return
        synchronized(this) {
            if (!backendsLoaded) {
                nativeLoadBackends(context.applicationInfo.nativeLibraryDir)
                backendsLoaded = true
            }
        }
    }

    fun load(context: android.content.Context, model: ModelRef): Long {
        init(context)
        return if (model.bundled) nativeInitFromAsset(context.assets, model.path, false) else nativeInit(model.path, false)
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

    /** Streaming resampler (see PcmSink): open, feed blocks, free. */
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
    /** Where in the file decoding has got to, to resume from (nativeGrowingResumeAt). */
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
}
