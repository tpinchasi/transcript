package io.github.tpinchasi.calltranscripts.llama

/**
 * A step the engine (llama.cpp, whisper.cpp) threw on, thrown by their JNI
 * bridges. The NPU's backend throws where the NPU can't take a step
 * ("ggml-hex: fastrpc_mmap failed", an S25 Ultra, 7.11.2026); uncaught, it
 * stopped the app. The model it happened on isn't used again: it's loaded
 * afresh (SummaryModel.reload, Models.reopenWhisper).
 */
class EngineFailure(message: String) : RuntimeException(message)
