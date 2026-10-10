import Foundation

/// Audio file → transcript with speaker labels. The same steps as the
/// Android app's Pipeline.kt: decode → whisper in 5-minute chunks →
/// speaker identification → speaker assignment.
struct Pipeline {
    struct Models { var whisper: String; var segmentation: String; var embedding: String }

    var models: Models
    var language: String? = "he"
    var speakers = 2          // 0 = off, -1 = auto
    var beamSize = 1

    private static let chunkSeconds = 300

    func run(_ url: URL, progress: @escaping (String, Double) -> Void) throws -> Transcript {
        let threads = max(2, ProcessInfo.processInfo.activeProcessorCount - 2)
        progress("Decoding audio…", 0)
        var t = Date()
        let samples = try Audio.load(url)
        let decodeMs = Int(Date().timeIntervalSince(t) * 1000)

        progress("Loading model…", 0)
        t = Date()
        let whisper = try WhisperEngine(modelPath: models.whisper)
        var raw: [RawSegment] = []
        let chunk = Self.chunkSeconds * Audio.sampleRate
        let nChunks = max(1, (samples.count + chunk - 1) / chunk)
        for c in 0..<nChunks {
            let from = c * chunk
            let piece = Array(samples[from..<min(samples.count, from + chunk)])
            raw += try whisper.transcribe(piece, offset: Double(from) / Double(Audio.sampleRate), language: language,
                                          threads: threads, beamSize: beamSize) { pct in
                progress("Transcribing…", (Double(c) + Double(pct) / 100) / Double(nChunks))
            }
        }
        let transcribeMs = Int(Date().timeIntervalSince(t) * 1000)

        var turns: [Turn] = []
        var warning: String?
        var diarizeMs = 0
        if speakers != 0 {
            progress("Identifying speakers…", 1)
            t = Date()
            do {
                turns = try Diarizer.run(samples, numSpeakers: speakers, segmentationModel: models.segmentation,
                                         embeddingModel: models.embedding, threads: min(4, threads))
                if turns.isEmpty { warning = "No speaker labels: no speech detected" }
            } catch {
                warning = "No speaker labels: \(error.localizedDescription)"
            }
            diarizeMs = Int(Date().timeIntervalSince(t) * 1000)
        }
        let (segments, names): ([Segment], [String])
        if turns.isEmpty {
            segments = raw.map { Segment(start: $0.start, end: $0.end, text: $0.text, speaker: nil) }
            names = []
        } else {
            let (segs, n) = assignSpeakers(raw, turns)
            segments = segs
            names = (0..<n).map { "Speaker \($0 + 1)" }
        }
        return Transcript(
            language: language,
            model: URL(fileURLWithPath: models.whisper).deletingPathExtension().lastPathComponent.replacingOccurrences(of: "ggml-", with: ""),
            duration: Double(samples.count) / Double(Audio.sampleRate),
            speakers: names, warning: warning, segments: segments,
            timings: Timings(decodeMs: decodeMs, diarizeMs: diarizeMs, transcribeMs: transcribeMs, device: deviceName()),
            summary: nil)
    }
}

func deviceName() -> String {
    var info = utsname()
    uname(&info)
    let machine = withUnsafeBytes(of: &info.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
    return "\(machine) (\(ProcessInfo.processInfo.operatingSystemVersionString))"
}
