import Foundation
import SwiftUI
import UIKit

/// A call imported into the app: its audio, transcript and summary, stored
/// in Documents/Calls/<id>/.
struct Call: Identifiable, Codable, Equatable {
    var id: UUID
    var title: String
    var date: Date
    var audioFile: String   // file name inside the call's folder
    var duration: Double?
    var error: String?
}

/// The app's calls, plus a queue that transcribes and summarizes them one
/// at a time on a background thread.
@MainActor
final class Library: ObservableObject {
    @Published private(set) var calls: [Call] = []
    @Published private(set) var progress: [UUID: (stage: String, fraction: Double)] = [:]
    @Published private(set) var revision = 0   // bumped when a transcript changes

    private var queue: [(UUID, Bool)] = []    // (call, summaryOnly)
    private var working = false
    private let root: URL

    init() {
        root = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Calls")
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        load()
    }

    func folder(_ call: Call) -> URL { root.appendingPathComponent(call.id.uuidString) }
    func audioURL(_ call: Call) -> URL { folder(call).appendingPathComponent(call.audioFile) }

    func transcript(_ call: Call) -> Transcript? {
        guard let data = try? Data(contentsOf: folder(call).appendingPathComponent("transcript.json")) else { return nil }
        return try? JSONDecoder().decode(Transcript.self, from: data)
    }

    func save(_ transcript: Transcript, for call: Call) {
        if let data = try? JSONEncoder().encode(transcript) {
            try? data.write(to: folder(call).appendingPathComponent("transcript.json"), options: .atomic)
        }
        revision += 1
    }

    /// Imports a recording shared from Notes ("Share → Call Transcripts") or
    /// picked from Files, and queues it for transcription.
    func importFile(_ url: URL) {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let id = UUID()
        let call = Call(id: id, title: url.deletingPathExtension().lastPathComponent,
                        date: (try? url.resourceValues(forKeys: [.creationDateKey]).creationDate) ?? Date(),
                        audioFile: "audio." + (url.pathExtension.isEmpty ? "m4a" : url.pathExtension))
        do {
            try FileManager.default.createDirectory(at: folder(call), withIntermediateDirectories: true)
            try FileManager.default.copyItem(at: url, to: audioURL(call))
        } catch {
            return
        }
        calls.insert(call, at: 0)
        persist()
        enqueue(call)
    }

    func enqueue(_ call: Call, summaryOnly: Bool = false) {
        queue.append((call.id, summaryOnly))
        progress[call.id] = ("Waiting…", 0)
        runNext()
    }

    func rename(_ call: Call, to title: String) {
        guard let i = calls.firstIndex(where: { $0.id == call.id }) else { return }
        calls[i].title = title
        persist()
    }

    func delete(_ call: Call) {
        try? FileManager.default.removeItem(at: folder(call))
        calls.removeAll { $0.id == call.id }
        persist()
    }

    private func runNext() {
        guard !working, !queue.isEmpty else { return }
        let (id, summaryOnly) = queue.removeFirst()
        guard let call = calls.first(where: { $0.id == id }) else { runNext(); return }
        working = true
        // Saved now and cleared on success: if the app is killed or crashes
        // meanwhile, the call says so next time (no automatic retry, so a
        // recording that crashes the app can't put it in a crash loop).
        if let i = calls.firstIndex(where: { $0.id == id }) {
            calls[i].error = "The app stopped while working on this call. Tap Transcribe to try again."
            persist()
        }
        // Transcription takes minutes: keep the screen (and the app) awake.
        UIApplication.shared.isIdleTimerDisabled = true
        let settings = AppSettings.load()
        let audio = audioURL(call)
        let existing = transcript(call)
        Task.detached(priority: .userInitiated) { [weak self] in
            let report: @Sendable (String, Double) -> Void = { stage, f in
                Task { @MainActor in self?.progress[id] = (stage, f) }
            }
            var failure: String?
            var result = existing
            do {
                if !summaryOnly {
                    result = try Pipeline(models: ModelFiles.pipeline(), language: settings.language,
                                          speakers: settings.speakers).run(audio, progress: report)
                    if let result { await self?.finishTranscript(result, for: call) }
                }
                if var t = result, let gemma = ModelFiles.summaryModel(), settings.summaries || summaryOnly {
                    t.summary = try Summarizer(modelPath: gemma.path, threads: 4)
                        .summarize(t, contact: call.title, date: call.date, progress: report)
                    await self?.finishTranscript(t, for: call)
                }
            } catch {
                failure = error.localizedDescription
            }
            await self?.finished(call, error: failure)
        }
    }

    private func finishTranscript(_ t: Transcript, for call: Call) {
        save(t, for: call)
        if let i = calls.firstIndex(where: { $0.id == call.id }) {
            calls[i].duration = t.duration
            calls[i].error = nil
            persist()
        }
    }

    private func finished(_ call: Call, error: String?) {
        progress[call.id] = nil
        if let i = calls.firstIndex(where: { $0.id == call.id }) {
            calls[i].error = error
            persist()
        }
        working = false
        UIApplication.shared.isIdleTimerDisabled = !queue.isEmpty
        runNext()
    }

    private var indexURL: URL { root.appendingPathComponent("calls.json") }

    private func load() {
        if let data = try? Data(contentsOf: indexURL), let list = try? JSONDecoder().decode([Call].self, from: data) {
            calls = list
        }
    }

    private func persist() {
        if let data = try? JSONEncoder().encode(calls) { try? data.write(to: indexURL, options: .atomic) }
    }
}
