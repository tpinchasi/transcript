import Foundation

/// "Who spoke when", via sherpa-onnx — same models and settings as the
/// desktop app's diarize.py and the Android app.
enum Diarizer {
    /// See AUTO_THRESHOLD in diarize.py: sherpa's default over-splits phone audio.
    static let autoThreshold: Float = 1.15

    static func run(_ samples: [Float], numSpeakers: Int, segmentationModel: String, embeddingModel: String,
                    threads: Int) throws -> [Turn] {
        try segmentationModel.withCString { seg in
            try embeddingModel.withCString { emb in
                try "cpu".withCString { cpu in
                    var config = SherpaOnnxOfflineSpeakerDiarizationConfig()
                    config.segmentation.pyannote.model = seg
                    config.segmentation.pyannote.window_shift_ratio = 0.25  // 2.4x faster than 0.1, 96% same labels
                    config.segmentation.num_threads = Int32(threads)
                    config.segmentation.provider = cpu
                    config.embedding.model = emb
                    config.embedding.num_threads = Int32(threads)
                    config.embedding.provider = cpu
                    config.clustering.num_clusters = Int32(numSpeakers > 0 ? numSpeakers : -1)
                    config.clustering.threshold = autoThreshold
                    config.min_duration_on = 0.3
                    config.min_duration_off = 0.5
                    guard let sd = SherpaOnnxCreateOfflineSpeakerDiarization(&config) else {
                        throw EngineError("Couldn't load the speaker models")
                    }
                    defer { SherpaOnnxDestroyOfflineSpeakerDiarization(sd) }
                    guard let result = samples.withUnsafeBufferPointer({
                        SherpaOnnxOfflineSpeakerDiarizationProcess(sd, $0.baseAddress, Int32($0.count))
                    }) else { throw EngineError("Speaker identification failed") }
                    defer { SherpaOnnxOfflineSpeakerDiarizationDestroyResult(result) }
                    let n = Int(SherpaOnnxOfflineSpeakerDiarizationResultGetNumSegments(result))
                    guard n > 0, let segs = SherpaOnnxOfflineSpeakerDiarizationResultSortByStartTime(result) else { return [] }
                    defer { SherpaOnnxOfflineSpeakerDiarizationDestroySegment(segs) }
                    return (0..<n).map { Turn(start: Double(segs[$0].start), end: Double(segs[$0].end), speaker: Int(segs[$0].speaker)) }
                }
            }
        }
    }
}
