import Foundation

struct AppSettings: Codable {
    var language: String? = "he"
    var speakers = 2          // 0 = off, -1 = auto-detect
    var summaries = true

    static func load() -> AppSettings {
        guard let data = UserDefaults.standard.data(forKey: "settings"),
              let s = try? JSONDecoder().decode(AppSettings.self, from: data) else { return AppSettings() }
        return s
    }

    func save() { UserDefaults.standard.set(try? JSONEncoder().encode(self), forKey: "settings") }
}

/// Model files: the Hebrew speech model and the speaker models ship inside
/// the app (see setup.sh); the summary model (Gemma 4 E4B, 4.9GB) is
/// downloaded on first use into Application Support.
enum ModelFiles {
    static let whisperName = "ggml-ivrit-large-v3-turbo-q5_0"
    static let gemmaName = "gemma-4-E4B_q4_0-it.gguf"
    static let gemmaURL = URL(string: "https://huggingface.co/google/gemma-4-E4B-it-qat-q4_0-gguf/resolve/main/gemma-4-E4B_q4_0-it.gguf")!

    static func pipeline() throws -> Pipeline.Models {
        guard let whisper = Bundle.main.path(forResource: whisperName, ofType: "bin"),
              let seg = Bundle.main.path(forResource: "segmentation", ofType: "onnx"),
              let emb = Bundle.main.path(forResource: "embedding", ofType: "onnx") else {
            throw EngineError("Models are missing from the app (run ios/setup.sh before building)")
        }
        return .init(whisper: whisper, segmentation: seg, embedding: emb)
    }

    static var supportDir: URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    static func summaryModel() -> URL? {
        let url = supportDir.appendingPathComponent(gemmaName)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }
}

/// Downloads the summary model, with progress, in the background.
@MainActor
final class ModelDownloader: NSObject, ObservableObject, URLSessionDownloadDelegate {
    @Published var fraction: Double?
    @Published var error: String?

    private lazy var session = URLSession(configuration: .default, delegate: self, delegateQueue: nil)

    func start() {
        error = nil
        fraction = 0
        session.downloadTask(with: ModelFiles.gemmaURL).resume()
    }

    nonisolated func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData _: Int64,
                                totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        let f = totalBytesExpectedToWrite > 0 ? Double(totalBytesWritten) / Double(totalBytesExpectedToWrite) : 0
        Task { @MainActor in self.fraction = f }
    }

    nonisolated func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        let dest = ModelFiles.supportDir.appendingPathComponent(ModelFiles.gemmaName)
        try? FileManager.default.removeItem(at: dest)
        let moved = (try? FileManager.default.moveItem(at: location, to: dest)) != nil
        Task { @MainActor in
            self.fraction = nil
            if !moved { self.error = "Couldn't save the model" }
        }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error else { return }
        Task { @MainActor in self.fraction = nil; self.error = error.localizedDescription }
    }
}
