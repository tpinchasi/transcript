import Foundation
// Imported privately: llama.cpp and whisper.cpp each ship their own copy of
// ggml's headers, in different versions, and Swift refuses to have both in
// one module. This framework keeps llama.cpp's to itself and exposes only
// the Swift API below.
@_implementationOnly import llama

public struct LlamaError: LocalizedError {
    public let message: String
    init(_ message: String) { self.message = message }
    public var errorDescription: String? { message }
}

/// A chat model (Gemma 4) via llama.cpp, on the GPU (Metal).
public final class LlamaEngine {
    private let model: OpaquePointer
    private let vocab: OpaquePointer
    private var cancelled = false

    public init(modelPath: String) throws {
        llama_backend_init()
        var params = llama_model_default_params()
        #if targetEnvironment(simulator)
        params.n_gpu_layers = 0  // see WhisperEngine: the Simulator's GPU can't hold the model
        #else
        params.n_gpu_layers = 999
        #endif
        guard let model = llama_model_load_from_file(modelPath, params) else {
            throw LlamaError("Couldn't load the summary model")
        }
        self.model = model
        vocab = llama_model_get_vocab(model)
    }

    deinit { llama_model_free(model) }

    public func cancel() { cancelled = true }

    private func tokenize(_ text: String, addSpecial: Bool) -> [llama_token] {
        let utf8 = Array(text.utf8CString.dropLast())
        var tokens = [llama_token](repeating: 0, count: utf8.count + 8)
        var n = llama_tokenize(vocab, utf8, Int32(utf8.count), &tokens, Int32(tokens.count), addSpecial, true)
        if n < 0 {
            tokens = [llama_token](repeating: 0, count: Int(-n))
            n = llama_tokenize(vocab, utf8, Int32(utf8.count), &tokens, Int32(tokens.count), addSpecial, true)
        }
        return Array(tokens.prefix(Int(max(n, 0))))
    }

    public func countTokens(_ text: String) -> Int { tokenize(text, addSpecial: false).count }

    /// One system+user turn, in Gemma 4's chat format (rendered from the
    /// model's own template by llama.cpp; thinking off).
    public func chat(system: String, user: String, maxTokens: Int, contextTokens: Int, threads: Int, temperature: Float,
              progress: ((_ phase: Int, _ done: Int, _ total: Int) -> Void)? = nil) throws -> String {
        cancelled = false
        let prompt = "<|turn>system\n\(system)<turn|>\n<|turn>user\n\(user)<turn|>\n<|turn>model\n"
        var tokens = tokenize(prompt, addSpecial: true)
        guard tokens.count + maxTokens <= contextTokens else { throw LlamaError("Prompt too long: \(tokens.count) tokens") }

        var cparams = llama_context_default_params()
        cparams.n_ctx = UInt32(contextTokens)
        cparams.n_batch = 512
        cparams.n_threads = Int32(threads)
        cparams.n_threads_batch = Int32(threads)
        guard let ctx = llama_init_from_model(model, cparams) else { throw LlamaError("Out of memory for the summary model") }
        defer { llama_free(ctx) }
        let sampler = llama_sampler_chain_init(llama_sampler_chain_default_params())!
        defer { llama_sampler_free(sampler) }
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40))
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95, 1))
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature))
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(UInt32.random(in: 0...UInt32.max)))

        // Read the prompt in batches.
        var i = 0
        while i < tokens.count {
            if cancelled { throw CancellationError() }
            let n = min(512, tokens.count - i)
            let rc = tokens.withUnsafeMutableBufferPointer { llama_decode(ctx, llama_batch_get_one($0.baseAddress! + i, Int32(n))) }
            guard rc == 0 else { throw LlamaError("Summary failed (decode \(rc))") }
            i += n
            progress?(0, i, tokens.count)
        }
        // Write the reply.
        var bytes: [UInt8] = []
        var piece = [CChar](repeating: 0, count: 256)
        for step in 0..<maxTokens {
            if cancelled { throw CancellationError() }
            var tok = llama_sampler_sample(sampler, ctx, -1)
            if llama_vocab_is_eog(vocab, tok) { break }
            let n = llama_token_to_piece(vocab, tok, &piece, Int32(piece.count), 0, false)
            if n > 0 { bytes += piece.prefix(Int(n)).map { UInt8(bitPattern: $0) } }
            if bytes.count >= 7, String(decoding: bytes.suffix(7), as: UTF8.self) == "<turn|>" { bytes.removeLast(7); break }
            guard llama_decode(ctx, llama_batch_get_one(&tok, 1)) == 0 else { throw LlamaError("Summary failed") }
            if step % 8 == 0 { progress?(1, step, maxTokens) }
        }
        return String(decoding: bytes, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
