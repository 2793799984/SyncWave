import AVFoundation
import Foundation

enum AudioDecodeError: LocalizedError {
    case unsupported
    case badDuration
    case empty

    var errorDescription: String? {
        switch self {
        case .unsupported:
            return "当前设备无法解码，请换用 MP3、M4A 或 WAV"
        case .badDuration:
            return "时长需在 0.1 秒至 30 分钟内"
        case .empty:
            return "未完整收到音频，请检查连接后重试"
        }
    }
}

enum AudioDecoder {
    static func decode(data: Data, nameHint: String) throws -> DecodedAudio {
        guard data.count >= 32 else { throw AudioDecodeError.empty }
        let ext = detectExtension(data: data, nameHint: nameHint)
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("sw-dec-\(UUID().uuidString).\(ext)")
        try data.write(to: url, options: .atomic)
        defer { try? FileManager.default.removeItem(at: url) }

        let file: AVAudioFile
        do {
            file = try AVAudioFile(forReading: url)
        } catch {
            throw AudioDecodeError.unsupported
        }

        let inFormat = file.processingFormat
        guard inFormat.sampleRate > 0, inFormat.channelCount > 0 else {
            throw AudioDecodeError.unsupported
        }
        let estSeconds = Double(file.length) / inFormat.sampleRate
        if estSeconds > 1805.0 { throw AudioDecodeError.badDuration }

        return try convertTo48kStereo(file: file, inFormat: inFormat)
    }

    private static func detectExtension(data: Data, nameHint: String) -> String {
        let head = Array(data.prefix(16))
        let ascii = String(bytes: head, encoding: .isoLatin1) ?? ""
        if ascii.hasPrefix("RIFF"), ascii.dropFirst(8).hasPrefix("WAVE") { return "wav" }
        if ascii.hasPrefix("FORM"), ascii.dropFirst(8).hasPrefix("AIF") { return "aiff" }
        if ascii.hasPrefix("fLaC") { return "flac" }
        if ascii.hasPrefix("OggS") { return "ogg" }
        if ascii.dropFirst(4).hasPrefix("ftyp") { return "m4a" }
        if ascii.hasPrefix("ID3") || (head[0] == 0xFF && (head[1] & 0xE0) == 0xE0) { return "mp3" }
        let ext = (nameHint as NSString).pathExtension.lowercased()
        let allowed = Set(["mp3", "m4a", "mp4", "aac", "wav", "flac", "aiff", "aif", "caf", "ogg"])
        return allowed.contains(ext) ? ext : "mp3"
    }
}

private extension AudioDecoder {
    static func convertTo48kStereo(file: AVAudioFile, inFormat: AVAudioFormat) throws -> DecodedAudio {
        guard let outFormat = AVAudioFormat(standardFormatWithSampleRate: SyncAudioEngine.rate, channels: 2),
              let converter = AVAudioConverter(from: inFormat, to: outFormat) else {
            throw AudioDecodeError.unsupported
        }
        if inFormat.channelCount == 1 {
            converter.channelMap = [0, 0]
        }

        let ratio = SyncAudioEngine.rate / inFormat.sampleRate
        let expectedFrames = max(0, Int(ceil(Double(file.length) * ratio)) + 4096)
        var left: [Float] = []
        var right: [Float] = []
        left.reserveCapacity(min(expectedFrames, 48000 * 600))
        right.reserveCapacity(min(expectedFrames, 48000 * 600))

        let inCap: AVAudioFrameCount = 8192
        let outCap: AVAudioFrameCount = 8192
        guard let inBuf = AVAudioPCMBuffer(pcmFormat: inFormat, frameCapacity: inCap),
              let outBuf = AVAudioPCMBuffer(pcmFormat: outFormat, frameCapacity: outCap) else {
            throw AudioDecodeError.unsupported
        }

        var reachedEOF = false
        var readError: Error?

        while true {
            outBuf.frameLength = 0
            var convError: NSError?
            let status = converter.convert(to: outBuf, error: &convError) { _, outStatus in
                if reachedEOF {
                    outStatus.pointee = .endOfStream
                    return nil
                }
                do {
                    inBuf.frameLength = 0
                    try file.read(into: inBuf)
                    if inBuf.frameLength == 0 {
                        reachedEOF = true
                        outStatus.pointee = .endOfStream
                        return nil
                    }
                    outStatus.pointee = .haveData
                    return inBuf
                } catch {
                    reachedEOF = true
                    readError = error
                    outStatus.pointee = .endOfStream
                    return nil
                }
            }

            if let channels = outBuf.floatChannelData, outBuf.frameLength > 0 {
                let count = Int(outBuf.frameLength)
                left.append(contentsOf: UnsafeBufferPointer(start: channels[0], count: count))
                right.append(contentsOf: UnsafeBufferPointer(start: channels[1], count: count))
                if left.count > 48000 * 1800 { throw AudioDecodeError.badDuration }
            }

            if status == .error || convError != nil {
                if left.isEmpty { throw AudioDecodeError.unsupported }
                break
            }
            if status == .endOfStream || (reachedEOF && outBuf.frameLength == 0) {
                break
            }
        }

        if left.isEmpty, readError != nil { throw AudioDecodeError.unsupported }
        let durationMs = Double(left.count) / (SyncAudioEngine.rate / 1000.0)
        guard durationMs >= 100.0, durationMs <= 1_800_000.0 else {
            throw AudioDecodeError.badDuration
        }
        return DecodedAudio(left: left, right: right, durationMs: durationMs)
    }
}
