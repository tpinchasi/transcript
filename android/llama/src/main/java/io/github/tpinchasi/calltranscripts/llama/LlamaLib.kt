package io.github.tpinchasi.calltranscripts.llama

/** JNI bindings to llama.cpp (src/main/cpp/llama_jni.cpp). Text is passed
 *  as UTF-8 bytes; see the comment there. */
object LlamaLib {
    init {
        System.loadLibrary("llamajni")
        nativeInit()
    }

    fun interface ProgressListener {
        /** phase 0: reading the prompt (done/total tokens); phase 1: writing (tokens so far / max). */
        fun onProgress(phase: Int, done: Int, total: Int)
    }

    @JvmStatic private external fun nativeInit()
    @JvmStatic external fun nativeLoad(modelPath: String): Long
    @JvmStatic external fun nativeFree(handle: Long)
    @JvmStatic external fun nativeCancel(handle: Long)
    @JvmStatic external fun nativeCountTokens(handle: Long, text: ByteArray): Int

    /** One system+user chat turn; returns the reply (UTF-8), or null if cancelled.
     *  Throws RuntimeException on failure (e.g. prompt longer than the context). */
    @JvmStatic external fun nativeChat(
        handle: Long,
        system: ByteArray,
        user: ByteArray,
        maxTokens: Int,
        nCtx: Int,
        threads: Int,
        temperature: Float,
        listener: ProgressListener?,
    ): ByteArray?
}
