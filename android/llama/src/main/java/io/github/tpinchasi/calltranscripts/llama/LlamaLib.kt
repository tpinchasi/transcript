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

    /** All of a model's layers, for [nativeLoad]'s `npuLayers`. */
    const val ALL_LAYERS = 99

    @JvmStatic private external fun nativeInit()
    /** The NPU's name ("HTP0": a Snapdragon's Hexagon, 8 Gen 3 and later) if
     *  this phone has one the app can use; null if not. */
    @JvmStatic external fun nativeNpu(): String?
    /** `npuLayers`: how many layers go on the NPU ([nativeNpu]; [ALL_LAYERS]
     *  for all); 0, the CPU only, as on a phone without one. With some but not
     *  all, the rest are read from the mapped file, as [nativeLoadCopying]'s. */
    @JvmStatic external fun nativeLoad(modelPath: String, npuLayers: Int): Long
    /** Like [nativeLoad], with only the first `copyLayers` layers' weights
     *  copied into the CPU's own layout; the rest are read from the mapped
     *  file, which Android can drop rather than kill other apps. */
    @JvmStatic external fun nativeLoadCopying(modelPath: String, copyLayers: Int): Long
    @JvmStatic external fun nativeFree(handle: Long)
    @JvmStatic external fun nativeCancel(handle: Long)
    @JvmStatic external fun nativeCountTokens(handle: Long, text: ByteArray): Int
    /** From now on, [nativeChat]'s and [nativeChatImage]'s replies on
     *  `handle` have no letters but Hebrew and Latin (the tokens with others
     *  are ruled out). Off by default. */
    @JvmStatic external fun nativeSetHebrewOnly(handle: Long, on: Boolean)

    /** Loads the model's vision part (mmproj) for [nativeChatImage]. */
    @JvmStatic external fun nativeLoadVision(handle: Long, mmprojPath: String, threads: Int): Boolean
    @JvmStatic external fun nativeFreeVision(handle: Long)
    /** Where the picture goes in [nativeChatImage]'s `user`. */
    @JvmStatic external fun nativeMediaMarker(): String

    /** Like [nativeChat], about a picture: `rgb` is width×height pixels, RGBRGB…;
     *  `user` holds [nativeMediaMarker] where the picture goes. */
    @JvmStatic external fun nativeChatImage(
        handle: Long,
        system: ByteArray,
        user: ByteArray,
        width: Int,
        height: Int,
        rgb: ByteArray,
        maxTokens: Int,
        nCtx: Int,
        threads: Int,
        temperature: Float,
        listener: ProgressListener?,
    ): ByteArray?

    /** Keeps a context between [nativeChat]'s and [nativeFirstTokenProbability]'s
     *  turns of up to `upTo` tokens of context: a turn that starts as the one
     *  before reads only the rest. 0 (the default): none kept. */
    @JvmStatic external fun nativeKeepContext(handle: Long, upTo: Int)

    /** How sure the model is of a one-word answer: the chance (0..1) that its
     *  reply to one system+user turn begins with `prefix` (UTF-8, e.g. "כן"),
     *  from the prompt alone — nothing is written. -1 if cancelled. Throws
     *  RuntimeException on failure, like [nativeChat]. */
    @JvmStatic external fun nativeFirstTokenProbability(
        handle: Long,
        system: ByteArray,
        user: ByteArray,
        prefix: ByteArray,
        nCtx: Int,
        threads: Int,
    ): Float

    /** One turn of a conversation with tools, in the OpenAI chat format: `messages` a JSON array
     *  of {role: system|user|assistant|tool, content, tool_calls?: [{id?, type:"function", function:{name, arguments: "<json string>"}}], tool_call_id?, name?},
     *  `tools` a JSON array of {type:"function", function:{name, description, parameters}} (may be "[]").
     *  Returns UTF-8 JSON {"content": "...", "tool_calls": [{"id": "...", "name": "...", "arguments": "<json string>"}]}
     *  (tool_calls [] when none), or null if cancelled. Throws RuntimeException on failure, like nativeChat.
     *  `keep`: keep this turn's context (whatever its size) for the next turn, which starts with the same
     *  tokens (an agent's next turn then reads only what was added); false: kept only under nativeKeepContext's rule. */
    @JvmStatic external fun nativeChatTools(
        handle: Long,
        messages: ByteArray,
        tools: ByteArray,
        maxTokens: Int,
        nCtx: Int,
        threads: Int,
        temperature: Float,
        keep: Boolean,
        listener: ProgressListener?,
    ): ByteArray?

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
