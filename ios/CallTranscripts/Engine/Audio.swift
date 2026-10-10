import AVFoundation

/// Any audio file iOS can read (the call recordings from Notes are .m4a)
/// → 16kHz mono float PCM, the input whisper and the diarizer expect.
enum Audio {
    static let sampleRate = 16000

    static func load(_ url: URL) throws -> [Float] {
        let file = try AVAudioFile(forReading: url)
        let target = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: Double(sampleRate), channels: 1, interleaved: false)!
        guard let converter = AVAudioConverter(from: file.processingFormat, to: target) else {
            throw NSError(domain: "Audio", code: 1, userInfo: [NSLocalizedDescriptionKey: "unsupported audio format"])
        }
        var out: [Float] = []
        out.reserveCapacity(Int(Double(file.length) * Double(sampleRate) / file.processingFormat.sampleRate) + 1024)
        let inChunk = AVAudioFrameCount(1 << 16)
        let outChunk = AVAudioFrameCount(Double(inChunk) * Double(sampleRate) / file.processingFormat.sampleRate) + 1024
        var finished = false
        while !finished {
            let buffer = AVAudioPCMBuffer(pcmFormat: target, frameCapacity: outChunk)!
            var error: NSError?
            let status = converter.convert(to: buffer, error: &error) { _, inputStatus in
                let input = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: inChunk)!
                do { try file.read(into: input) } catch { inputStatus.pointee = .endOfStream; return nil }
                if input.frameLength == 0 { inputStatus.pointee = .endOfStream; return nil }
                inputStatus.pointee = .haveData
                return input
            }
            if let error { throw error }
            if let data = buffer.floatChannelData?[0], buffer.frameLength > 0 {
                out.append(contentsOf: UnsafeBufferPointer(start: data, count: Int(buffer.frameLength)))
            }
            if status == .endOfStream || status == .error { finished = true }
        }
        return out
    }
}
