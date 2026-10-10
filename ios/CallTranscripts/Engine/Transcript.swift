import Foundation

// Same JSON as the Android app and the desktop app (NAME.json).

struct Segment: Codable, Equatable {
    var start: Double
    var end: Double
    var text: String
    var speaker: Int?
}

struct Timings: Codable, Equatable {
    var decodeMs: Int
    var diarizeMs: Int
    var transcribeMs: Int
    var device: String

    enum CodingKeys: String, CodingKey {
        case decodeMs = "decode_ms", diarizeMs = "diarize_ms", transcribeMs = "transcribe_ms", device
    }
    var totalMs: Int { decodeMs + diarizeMs + transcribeMs }
}

struct Summary: Codable, Equatable {
    var text: String
    var model: String
    var ms: Int
    var passes: Int
}

struct Transcript: Codable, Equatable {
    var language: String?
    var model: String
    var duration: Double
    var speakers: [String]
    var warning: String?
    var segments: [Segment]
    var timings: Timings?
    var summary: Summary?

    /// Readable text, same format as the desktop .txt.
    var text: String {
        if speakers.isEmpty { return segments.map(\.text).joined(separator: "\n") }
        var turns: [String] = []
        var prev: Int?
        for s in segments {
            if !turns.isEmpty, s.speaker == prev {
                turns[turns.count - 1] += " " + s.text
            } else {
                turns.append("[\(formatTime(s.start))] \(speakers[s.speaker ?? 0]): \(s.text)")
            }
            prev = s.speaker
        }
        return turns.joined(separator: "\n\n")
    }
}

func formatTime(_ seconds: Double) -> String {
    let s = max(0, Int(seconds))
    return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                     : String(format: "%02d:%02d", s / 60, s % 60)
}
