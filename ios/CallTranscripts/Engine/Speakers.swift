import Foundation

// Labels whisper segments with diarization speakers. A port of
// assign_speakers() in the desktop app's diarize.py (and Speakers.kt on
// Android) — see the comments there for why it works this way.

struct Turn { var start: Double; var end: Double; var speaker: Int }

/// A whisper segment before speaker assignment; `words` holds (start, end)
/// per space-separated word of `text`.
struct RawSegment { var start: Double; var end: Double; var text: String; var words: [(Double, Double)] }

private let minRunWords = 3
private let minRunSeconds = 1.5

private func speakerAt(_ turns: [Turn], _ start: Double, _ end: Double) -> Int {
    turns.max { min(end, $0.end) - max(start, $0.start) < min(end, $1.end) - max(start, $1.start) }!.speaker
}

private func runs(_ labels: [Int], _ times: ArraySlice<(Double, Double)>) -> [(Int, Int)] {
    var runs: [(Int, Int)] = []
    var i = 0
    while i < labels.count {
        var j = i
        while j < labels.count && labels[j] == labels[i] { j += 1 }
        runs.append((i, j))
        i = j
    }
    let base = times.startIndex
    func short(_ r: (Int, Int)) -> Bool {
        r.1 - r.0 < minRunWords || times[base + r.1 - 1].1 - times[base + r.0].0 < minRunSeconds
    }
    while runs.count > 1, let k = runs.firstIndex(where: short) {
        if k > 0 { runs[k - 1].1 = runs[k].1 } else { runs[1].0 = runs[0].0 }
        runs.remove(at: k)
    }
    return runs
}

private func split(_ seg: RawSegment, _ turns: [Turn]) -> [Segment] {
    let words = seg.text.split(whereSeparator: \.isWhitespace).map(String.init)
    let times = seg.words
    if words.isEmpty || words.count != times.count {
        return [Segment(start: seg.start, end: seg.end, text: seg.text, speaker: speakerAt(turns, seg.start, seg.end))]
    }
    var pieces: [(Int, Int)] = []
    var i = 0
    for j in words.indices.filter({ words[$0] == "-" }) + [words.count] {
        if j > i {
            let labels = (i..<j).map { speakerAt(turns, times[$0].0, times[$0].1) }
            pieces += runs(labels, times[i..<j]).map { (i + $0.0, i + $0.1) }
        }
        i = j + 1
    }
    var out: [Segment] = []
    for (a, b) in pieces {
        let start = a == 0 ? seg.start : times[a].0
        let end = b == words.count ? seg.end : times[b - 1].1
        let speaker = speakerAt(turns, start, end)
        let text = words[a..<b].joined(separator: " ")
        if var last = out.last, last.speaker == speaker {
            last.end = end
            last.text += " " + text
            out[out.count - 1] = last
        } else {
            out.append(Segment(start: start, end: end, text: text, speaker: speaker))
        }
    }
    return out
}

/// Segments with speakers numbered 0, 1, … by first appearance, and the count.
func assignSpeakers(_ segments: [RawSegment], _ turns: [Turn]) -> ([Segment], Int) {
    var out: [Segment] = []
    for seg in segments {
        let near = turns.filter { $0.start <= seg.end + 10 && $0.end >= seg.start - 10 }
        out += split(seg, near.isEmpty ? turns : near)
    }
    var order: [Int: Int] = [:]
    for i in out.indices {
        let s = out[i].speaker!
        if order[s] == nil { order[s] = order.count }
        out[i].speaker = order[s]
    }
    return (out, order.count)
}
