// Runs the iOS app's engine code (CallTranscripts/Engine) on the Mac, with
// the macOS builds of the same frameworks — a quick check without Xcode or
// an iPhone. Build and run with Tools/engine-test.sh.
import Foundation

let args = CommandLine.arguments
guard args.count >= 5 else {
    print("usage: engine-test AUDIO WHISPER_MODEL SEGMENTATION_ONNX EMBEDDING_ONNX [GEMMA_GGUF]")
    exit(2)
}
let pipeline = Pipeline(models: .init(whisper: args[2], segmentation: args[3], embedding: args[4]))
var last = ""
let transcript = try pipeline.run(URL(fileURLWithPath: args[1])) { stage, _ in
    if stage != last { print("…", stage); last = stage }
}
print("\n=== transcript (\(formatTime(transcript.duration)), \(transcript.segments.count) segments, speakers: \(transcript.speakers))")
print(String(transcript.text.prefix(700)))
print("\n=== timings:", transcript.timings.map { "decode \($0.decodeMs)ms, speech-to-text \($0.transcribeMs)ms, speakers \($0.diarizeMs)ms" } ?? "-")
let json = try JSONEncoder().encode(transcript)
let roundTrip = try JSONDecoder().decode(Transcript.self, from: json)
print("JSON round trip:", roundTrip == transcript ? "ok" : "MISMATCH")

if args.count >= 6 {
    let summarizer = try Summarizer(modelPath: args[5], threads: 8)
    let summary = try summarizer.summarize(transcript, contact: "test", date: Date()) { stage, _ in
        if stage != last { print("…", stage); last = stage }
    }
    print("\n=== summary (\(summary.ms)ms, \(summary.passes) pass):\n\(summary.text)")
}
