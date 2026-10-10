import Foundation
import whisper

/// whisper.cpp on the GPU (Metal). One instance per transcription.
final class WhisperEngine {
    private let ctx: OpaquePointer

    init(modelPath: String) throws {
        var params = whisper_context_default_params()
        #if targetEnvironment(simulator)
        // The Simulator's emulated GPU can't take buffers this large (it
        // crashes in MTLSimDriver); real iPhones use the GPU.
        params.use_gpu = false
        #else
        params.use_gpu = true
        #endif
        params.flash_attn = true
        guard let ctx = whisper_init_from_file_with_params(modelPath, params) else {
            throw EngineError("Couldn't load the speech model")
        }
        self.ctx = ctx
    }

    deinit { whisper_free(ctx) }

    private final class ProgressBox { let f: (Int) -> Void; init(_ f: @escaping (Int) -> Void) { self.f = f } }

    /// Transcribes `samples` (16kHz mono), timed from `offset` seconds.
    func transcribe(_ samples: [Float], offset: Double, language: String?, threads: Int, beamSize: Int,
                    progress: ((Int) -> Void)? = nil) throws -> [RawSegment] {
        var params = whisper_full_default_params(beamSize > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY)
        if beamSize > 1 { params.beam_search.beam_size = Int32(beamSize) }
        params.n_threads = Int32(threads)
        params.print_progress = false
        params.print_realtime = false
        params.print_timestamps = false
        params.print_special = false
        params.translate = false
        params.token_timestamps = true
        params.entropy_thold = 2.4  // same as the desktop and Android apps
        let box = progress.map(ProgressBox.init)
        if let box {
            params.progress_callback = { _, _, pct, user in
                Unmanaged<ProgressBox>.fromOpaque(user!).takeUnretainedValue().f(Int(pct))
            }
            params.progress_callback_user_data = Unmanaged.passUnretained(box).toOpaque()
        }
        let rc: Int32 = (language ?? "auto").withCString { lang in
            params.language = lang
            return samples.withUnsafeBufferPointer { whisper_full(ctx, params, $0.baseAddress, Int32($0.count)) }
        }
        withExtendedLifetime(box) {}
        guard rc == 0 else { throw EngineError("Transcription failed") }

        // Token timings → word timings, like _parse_segment() in transcribe.py.
        let eot = whisper_token_eot(ctx)
        var out: [RawSegment] = []
        for i in 0..<whisper_full_n_segments(ctx) {
            // Lenient decoding: a segment may end mid-character.
            let text = String(decoding: Data(bytes: whisper_full_get_segment_text(ctx, i), count: strlen(whisper_full_get_segment_text(ctx, i))), as: UTF8.self)
                .trimmingCharacters(in: .whitespaces)
            if text.isEmpty { continue }
            var words: [(Double, Double)] = []
            for j in 0..<whisper_full_n_tokens(ctx, i) {
                let td = whisper_full_get_token_data(ctx, i, j)
                if td.id >= eot { continue }  // special and timestamp tokens
                let a = Double(td.t0) / 100 + offset, b = Double(td.t1) / 100 + offset
                let startsWord = whisper_full_get_token_text(ctx, i, j).pointee == 0x20  // leading space
                if startsWord || words.isEmpty { words.append((a, b)) } else { words[words.count - 1].1 = b }
            }
            out.append(RawSegment(start: Double(whisper_full_get_segment_t0(ctx, i)) / 100 + offset,
                                  end: Double(whisper_full_get_segment_t1(ctx, i)) / 100 + offset,
                                  text: text, words: words))
        }
        return out
    }
}

struct EngineError: LocalizedError {
    let message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}
