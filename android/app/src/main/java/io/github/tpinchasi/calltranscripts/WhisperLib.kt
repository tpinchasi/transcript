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
        return if (model.bundled) nativeInitFromAsset(context.assets, model.path) else nativeInit(model.path)
    }

    fun interface ProgressListener {
        fun onProgress(percent: Int)
    }

    @JvmStatic external fun nativeLoadBackends(libDir: String)
    @JvmStatic external fun nativeInit(modelPath: String): Long
    @JvmStatic external fun nativeInitFromAsset(assets: android.content.res.AssetManager, path: String): Long
    @JvmStatic external fun nativeFree(handle: Long)
    @JvmStatic external fun nativeCancel(handle: Long)
    @JvmStatic external fun nativeSystemInfo(): String
    @JvmStatic external fun nativeResample(input: FloatArray, inRate: Int, outRate: Int): FloatArray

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
