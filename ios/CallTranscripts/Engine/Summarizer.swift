import Foundation
import LlamaKit

/// On-device summary with Gemma 4 E4B — a port of the Android app's
/// Summarizer.kt (same prompts, same handling of long calls: split into
/// ~3,000-token parts at speaker turns, notes per part, then one summary).
final class Summarizer {
    static let contextTokens = 8192
    private static let maxOutputTokens = 900
    private static let singlePassTokens = 5500
    private static let partTokens = 3000
    private static let temperature: Float = 0.2

    private let llm: LlamaEngine
    private let threads: Int

    init(modelPath: String, threads: Int) throws {
        llm = try LlamaEngine(modelPath: modelPath)
        self.threads = threads
    }

    func cancel() { llm.cancel() }

    func summarize(_ t: Transcript, contact: String, date: Date,
                   progress: @escaping (String, Double) -> Void) throws -> Summary {
        let started = Date()
        let hebrew = t.language == "he" || isHebrew(t.segments.map(\.text).joined(separator: " "))
        let header = Self.header(contact: contact, date: date, duration: t.duration, hebrew: hebrew)
        let system = hebrew ? SummaryPrompts.systemHe : SummaryPrompts.systemEn
        let format = hebrew ? SummaryPrompts.formatHe : SummaryPrompts.formatEn
        let partFormat = hebrew ? SummaryPrompts.partFormatHe : SummaryPrompts.partFormatEn
        let lines = Self.turns(t, hebrew: hebrew)
        var passes = 0

        func chat(_ user: String, _ stage: String, _ base: Double, _ span: Double) throws -> String {
            passes += 1
            return try llm.chat(system: system, user: user, maxTokens: Self.maxOutputTokens, contextTokens: Self.contextTokens,
                                threads: threads, temperature: Self.temperature) { phase, done, total in
                let f = phase == 0 ? 0.7 * Double(done) / Double(max(total, 1)) : 0.7 + 0.3 * Double(done) / Double(max(total, 1))
                progress(stage, base + span * f)
            }
        }

        let all = lines.joined(separator: "\n")
        let text: String
        if llm.countTokens(all) <= Self.singlePassTokens {
            text = try chat("\(header)\n\n\(hebrew ? "תמלול השיחה:" : "Transcript:")\n\(all)\n\n\(format)", "Summarizing…", 0, 1)
        } else {
            let parts = split(lines, budget: Self.partTokens)
            var notes: [String] = []
            for (i, part) in parts.enumerated() {
                let user = "\(header)\n\n\(hebrew ? "זהו חלק \(i + 1) מתוך \(parts.count) של התמלול:" : "This is part \(i + 1) of \(parts.count) of the transcript:")\n\(part.joined(separator: "\n"))\n\n\(partFormat)"
                let n = try chat(user, "Summarizing part \(i + 1) of \(parts.count)…", 0.8 * Double(i) / Double(parts.count), 0.8 / Double(parts.count))
                notes.append("\(hebrew ? "### חלק" : "### Part") \(i + 1)\n\(n)")
            }
            while llm.countTokens(notes.joined(separator: "\n\n")) > Self.singlePassTokens && notes.count > 1 {
                notes = try split(notes, budget: Self.partTokens).map { group in
                    try chat("\(header)\n\n\(hebrew ? "להלן פרטים מחלקים עוקבים של השיחה:" : "Here are details from consecutive parts of the call:")\n\(group.joined(separator: "\n\n"))\n\n\(partFormat)", "Combining parts…", 0.8, 0)
                }
            }
            let intro = hebrew
                ? "להלן רשימות מכל חלקי השיחה, לפי הסדר. כתוב מהן סיכום אמיתי וקצר של כל השיחה, ושמור על שמות, תאריכים ומספרים:"
                : "Here are notes from all parts of the call, in order. Write a real, short summary of the whole call from them, keeping names, dates and numbers:"
            text = try chat("\(header)\n\n\(intro)\n\(notes.joined(separator: "\n\n"))\n\n\(format)", "Combining parts…", 0.8, 0.2)
        }
        return Summary(text: text, model: "gemma-4-E4B_q4_0-it", ms: Int(Date().timeIntervalSince(started) * 1000), passes: passes)
    }

    private func split(_ items: [String], budget: Int) -> [[String]] {
        var out: [[String]] = []
        var used = 0
        for item in items {
            let n = llm.countTokens(item) + 1
            if out.isEmpty || (used + n > budget && !out[out.count - 1].isEmpty) { out.append([]); used = 0 }
            out[out.count - 1].append(item)
            used += n
        }
        return out
    }

    /// One line per speaker turn; renamed speakers by name, else "דובר א/ב/…".
    private static func turns(_ t: Transcript, hebrew: Bool) -> [String] {
        if t.speakers.isEmpty { return t.segments.map(\.text) }
        let letters = Array(hebrew ? "אבגדהוזחטי" : "ABCDEFGHIJ")
        func label(_ i: Int) -> String {
            let name = t.speakers[i]
            return name != "Speaker \(i + 1)" ? name : (hebrew ? "דובר " : "Speaker ") + String(letters[i % letters.count])
        }
        var out: [String] = []
        var prev: Int?
        for s in t.segments {
            if !out.isEmpty, s.speaker == prev { out[out.count - 1] += " " + s.text } else { out.append("\(label(s.speaker ?? 0)): \(s.text)") }
            prev = s.speaker
        }
        return out
    }

    private static func header(contact: String, date: Date, duration: Double, hebrew: Bool) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: hebrew ? "he" : "en")
        f.dateFormat = "d MMMM yyyy"
        return hebrew ? "פרטי השיחה: שיחת טלפון עם \(contact), \(f.string(from: date)), משך \(formatTime(duration)) דקות."
                      : "Call details: phone call with \(contact), \(f.string(from: date)), length \(formatTime(duration))."
    }
}

func isHebrew(_ text: String) -> Bool {
    let he = text.unicodeScalars.filter { (0x0590...0x05FF).contains($0.value) }.count
    let latin = text.unicodeScalars.filter { ("A"..."z").contains($0) }.count
    return he > latin
}
