import AVFoundation
import Foundation
import os

final class SyncAudioEngine: @unchecked Sendable {
    static let rate: Double = 48000.0
    private static let ringSize = 65536
    private static let ringMask = ringSize - 1

    private var lock = os_unfair_lock()
    private var leftRing = [Float](repeating: 0, count: ringSize)
    private var rightRing = [Float](repeating: 0, count: ringSize)
    private var originRoomMs = 0.0
    private var playDelayMs = 80.0
    private var maxWrittenIdx: Int64 = .min
    private var readPos = 0.0
    private var integral = 0.0
    private var hasOrigin = false
    private var primed = false
    private var lastPushMs = 0.0
    private var fadeLevel: Float = 0

    private var probeAtRoomMs = -1.0
    private var probeUp = false

    private var liveMode = false
    private var trackId = ""
    private var trackLeft: [Float] = []
    private var trackRight: [Float] = []
    private var trackPlaying = false
    private var trackAtRoomMs = 0.0
    private var trackPosMs = 0.0
    private var trackStopAtRoomMs = -1.0
    private var trackReadPos = 0.0
    private var trackIntegral = 0.0
    private var trackPrimed = false
    private var trackFade: Float = 0
    private var smoothGain: Float = 0.65

    private var _lastErrorMs = 0.0
    private var _outputLatencyMs = 20.0
    private var _acousticOffsetMs = 0.0
    private var _jitterMs = 55.0
    private var _gain: Float = 0.65

    var lastErrorMs: Double {
        os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }
        return _lastErrorMs
    }
    var outputLatencyMs: Double {
        os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }
        return _outputLatencyMs
    }
    var acousticOffsetMs: Double {
        get { os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }; return _acousticOffsetMs }
        set { os_unfair_lock_lock(&lock); _acousticOffsetMs = newValue; os_unfair_lock_unlock(&lock) }
    }
    var jitterMs: Double {
        get { os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }; return _jitterMs }
        set { os_unfair_lock_lock(&lock); _jitterMs = newValue; os_unfair_lock_unlock(&lock) }
    }
    var gain: Float {
        get { os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }; return _gain }
        set { os_unfair_lock_lock(&lock); _gain = newValue; os_unfair_lock_unlock(&lock) }
    }
    var onEngineStateChanged: ((Bool) -> Void)?

    private let clock: ClockFilter
    private let engine = AVAudioEngine()
    private var sourceNode: AVAudioSourceNode?
    private var shouldRun = false
    private var observers: [NSObjectProtocol] = []

    var isRunning: Bool { engine.isRunning }

    init(clock: ClockFilter) {
        self.clock = clock
        observers.append(NotificationCenter.default.addObserver(
            forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main
        ) { [weak self] _ in
            self?.refreshLatency()
        })
        observers.append(NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification, object: nil, queue: .main
        ) { [weak self] note in
            guard let self else { return }
            let type = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            if type == AVAudioSession.InterruptionType.began.rawValue {
                self.onEngineStateChanged?(false)
            } else if type == AVAudioSession.InterruptionType.ended.rawValue, self.shouldRun {
                let opts = AVAudioSession.InterruptionOptions(
                    rawValue: (note.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt) ?? 0
                )
                if opts.contains(.shouldResume) {
                    if (try? self.start()) == nil { self.onEngineStateChanged?(false) }
                }
            }
        })
        observers.append(NotificationCenter.default.addObserver(
            forName: .AVAudioEngineConfigurationChange, object: engine, queue: .main
        ) { [weak self] _ in
            guard let self, self.shouldRun else { return }
            self.refreshLatency()
            if !self.engine.isRunning {
                if (try? self.start()) == nil { self.onEngineStateChanged?(false) }
            }
        })
    }

    deinit {
        for obs in observers { NotificationCenter.default.removeObserver(obs) }
    }

    func start() throws {
        shouldRun = true
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback, mode: .default, options: [])
        try session.setPreferredSampleRate(Self.rate)
        try session.setPreferredIOBufferDuration(0.005)
        try session.setActive(true)
        refreshLatency()
        if sourceNode == nil {
            let fmt = AVAudioFormat(standardFormatWithSampleRate: Self.rate, channels: 2)!
            let node = AVAudioSourceNode(format: fmt) { [weak self] _, _, frameCount, audioBufferList -> OSStatus in
                self?.render(frameCount: Int(frameCount), abl: UnsafeMutableAudioBufferListPointer(audioBufferList))
                return noErr
            }
            sourceNode = node
            engine.attach(node)
            engine.connect(node, to: engine.mainMixerNode, format: fmt)
        }
        if !engine.isRunning { try engine.start() }
        onEngineStateChanged?(engine.isRunning)
    }

    func stop() {
        shouldRun = false
        engine.stop()
        os_unfair_lock_lock(&lock)
        resetLocked()
        trackPlaying = false
        trackPrimed = false
        trackFade = 0
        trackStopAtRoomMs = -1
        os_unfair_lock_unlock(&lock)
        onEngineStateChanged?(false)
    }

    func setLiveMode(_ live: Bool) {
        os_unfair_lock_lock(&lock)
        if liveMode != live {
            liveMode = live
            resetLocked()
            trackPlaying = false
            trackPrimed = false
            trackFade = 0
            trackStopAtRoomMs = -1
        }
        os_unfair_lock_unlock(&lock)
    }

    func resetLive() {
        os_unfair_lock_lock(&lock)
        resetLocked()
        os_unfair_lock_unlock(&lock)
    }

    func loadTrack(id: String, audio: DecodedAudio) {
        os_unfair_lock_lock(&lock)
        trackId = id
        trackLeft = audio.left
        trackRight = audio.right
        trackPrimed = false
        trackIntegral = 0
        trackFade = 0
        os_unfair_lock_unlock(&lock)
    }

    func clearTrack() {
        os_unfair_lock_lock(&lock)
        trackId = ""
        trackLeft = []
        trackRight = []
        trackPlaying = false
        trackPrimed = false
        trackFade = 0
        trackStopAtRoomMs = -1
        os_unfair_lock_unlock(&lock)
    }

    func updateTrackSchedule(trackId: String, mode: String, atRoomMs: Double, posMs: Double) {
        os_unfair_lock_lock(&lock)
        guard !liveMode, self.trackId == trackId, !trackLeft.isEmpty else {
            trackPlaying = false
            trackStopAtRoomMs = -1
            os_unfair_lock_unlock(&lock)
            return
        }
        if mode == "playing" {
            let changed = !trackPlaying || abs(trackAtRoomMs - atRoomMs) > 1.0 || abs(trackPosMs - posMs) > 1.0
            trackPlaying = true
            trackAtRoomMs = atRoomMs
            trackPosMs = posMs
            trackStopAtRoomMs = -1
            if changed { trackPrimed = false; trackIntegral = 0 }
        } else if mode == "paused", trackPlaying, atRoomMs > 0 {
            trackStopAtRoomMs = atRoomMs
        } else {
            trackPlaying = false
            trackPrimed = false
            trackStopAtRoomMs = -1
        }
        os_unfair_lock_unlock(&lock)
    }

    func refreshLatency() {
        let s = AVAudioSession.sharedInstance()
        let lat = (s.outputLatency + s.ioBufferDuration) * 1000.0
        if lat > 2.0 && lat < 300.0 {
            os_unfair_lock_lock(&lock); _outputLatencyMs = lat; os_unfair_lock_unlock(&lock)
        }
    }

    func triggerProbe(atRoomMs: Double, up: Bool) {
        os_unfair_lock_lock(&lock)
        probeAtRoomMs = atRoomMs; probeUp = up
        os_unfair_lock_unlock(&lock)
    }

    func pushPcm16(captureMs: Double, targetDelayMs: Double, data: Data, offset: Int, frames: Int) {
        guard captureMs.isFinite, frames > 0, frames <= 4800, data.count >= offset + frames * 4 else { return }
        os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }
        guard let startIdx = prepareWriteLocked(captureMs: captureMs, targetDelayMs: targetDelayMs, frames: frames) else { return }
        data.withUnsafeBytes { raw in
            for i in 0..<frames {
                let idx = Int((startIdx + Int64(i)) & Int64(Self.ringMask))
                let l = Int16(littleEndian: raw.loadUnaligned(fromByteOffset: offset + i * 4, as: Int16.self))
                let r = Int16(littleEndian: raw.loadUnaligned(fromByteOffset: offset + i * 4 + 2, as: Int16.self))
                leftRing[idx] = Float(l) / 32768.0
                rightRing[idx] = Float(r) / 32768.0
            }
        }
    }

    func pushFloats(captureMs: Double, targetDelayMs: Double, left: [Float], right: [Float]) {
        let frames = min(left.count, right.count)
        guard captureMs.isFinite, frames > 0, frames <= 4800 else { return }
        os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }
        guard let startIdx = prepareWriteLocked(captureMs: captureMs, targetDelayMs: targetDelayMs, frames: frames) else { return }
        for i in 0..<frames {
            let idx = Int((startIdx + Int64(i)) & Int64(Self.ringMask))
            leftRing[idx] = left[i]; rightRing[idx] = right[i]
        }
    }

    private func resetLocked() {
        for i in 0..<Self.ringSize { leftRing[i] = 0; rightRing[i] = 0 }
        hasOrigin = false; primed = false; maxWrittenIdx = .min
        readPos = 0; integral = 0; _lastErrorMs = 0; fadeLevel = 0
    }

    private func prepareWriteLocked(captureMs: Double, targetDelayMs: Double, frames: Int) -> Int64? {
        guard captureMs.isFinite else { return nil }
        let nowMs = ClockFilter.monotonicMs()
        if targetDelayMs.isFinite, targetDelayMs >= 30, targetDelayMs <= 400 {
            playDelayMs = hasOrigin ? playDelayMs * 0.9 + targetDelayMs * 0.1 : targetDelayMs
        }
        if !hasOrigin || (nowMs - lastPushMs) > 600.0 {
            resetLocked(); originRoomMs = captureMs; hasOrigin = true; maxWrittenIdx = 0
        }
        lastPushMs = nowMs
        let rawIdx = ((captureMs - originRoomMs) * (Self.rate / 1000.0)).rounded()
        guard rawIdx.isFinite else { return nil }
        let halfRing = Double(Self.ringSize / 2)
        var startIdx: Int64
        if rawIdx < Double(maxWrittenIdx) - halfRing { return nil }
        if abs(rawIdx - Double(maxWrittenIdx)) > halfRing {
            resetLocked(); originRoomMs = captureMs; hasOrigin = true; startIdx = 0; maxWrittenIdx = 0
        } else {
            startIdx = Int64(rawIdx)
        }
        if startIdx > maxWrittenIdx {
            let gap = min(startIdx - maxWrittenIdx, Int64(Self.ringSize))
            for g in 0..<gap {
                let idx = Int((maxWrittenIdx + g) & Int64(Self.ringMask))
                leftRing[idx] = 0; rightRing[idx] = 0
            }
        }
        if startIdx + Int64(frames) > maxWrittenIdx { maxWrittenIdx = startIdx + Int64(frames) }
        return startIdx
    }

    private func render(frameCount: Int, abl: UnsafeMutableAudioBufferListPointer) {
        guard abl.count >= 2,
              let outL = abl[0].mData?.assumingMemoryBound(to: Float.self),
              let outR = abl[1].mData?.assumingMemoryBound(to: Float.self) else { return }
        let nowMs = ClockFilter.monotonicMs()
        let roomNow = clock.nowMs(nowMs)

        os_unfair_lock_lock(&lock)
        let hwLat = _outputLatencyMs
        let rawSpeakerMs = roomNow + hwLat
        let speakerRoomMs = rawSpeakerMs - _acousticOffsetMs
        let targetGain = _gain
        let hasAudio: Bool
        if liveMode {
            hasAudio = renderLiveLocked(
                frameCount: frameCount, outL: outL, outR: outR,
                nowMs: nowMs, speakerRoomMs: speakerRoomMs, targetGain: targetGain
            )
        } else {
            hasAudio = renderTrackLocked(
                frameCount: frameCount, outL: outL, outR: outR,
                speakerRoomMs: speakerRoomMs, targetGain: targetGain
            )
        }
        if !hasAudio {
            for i in 0..<frameCount { outL[i] = 0; outR[i] = 0 }
            smoothGain = targetGain
            if liveMode { primed = false; fadeLevel = 0; _lastErrorMs = 0 }
            else { trackPrimed = false; trackFade = 0; _lastErrorMs = 0 }
        }
        let pStart = probeAtRoomMs, pUp = probeUp
        if pStart >= 0 && rawSpeakerMs > pStart + 2100.0 { probeAtRoomMs = -1.0 }
        os_unfair_lock_unlock(&lock)

        if pStart >= 0 {
            let pg = max(0.25, targetGain)
            for i in 0..<frameCount {
                let t = rawSpeakerMs + Double(i) / (Self.rate / 1000.0)
                for k in 0..<3 {
                    let rel = (t - (pStart + Double(k) * 900.0)) / 1000.0
                    if rel >= 0 && rel < 0.045 {
                        let s = Float(Self.chirp(seconds: rel, up: pUp) * 0.56) * pg
                        outL[i] = max(-1, min(1, outL[i] + s))
                        outR[i] = max(-1, min(1, outR[i] + s))
                    }
                }
            }
        }
    }

    private func renderLiveLocked(
        frameCount: Int,
        outL: UnsafeMutablePointer<Float>,
        outR: UnsafeMutablePointer<Float>,
        nowMs: Double,
        speakerRoomMs: Double,
        targetGain: Float
    ) -> Bool {
        guard hasOrigin, (nowMs - lastPushMs) <= 350.0 else { return false }
        let effectiveDelay = max(playDelayMs, _jitterMs)
        let desiredIdx = (speakerRoomMs - originRoomMs - effectiveDelay) * (Self.rate / 1000.0)
        guard desiredIdx >= 0, desiredIdx <= Double(maxWrittenIdx - 2) else { return false }

        var errMs = primed ? (desiredIdx - readPos) / (Self.rate / 1000.0) : 0.0
        if !primed || abs(errMs) > 35.0 {
            readPos = desiredIdx; integral = 0; primed = true; fadeLevel = 0; errMs = 0
        }
        let e = abs(errMs) < 0.4 ? 0.0 : errMs
        integral = max(-40.0, min(40.0, integral + e * (Double(frameCount) / Self.rate)))
        let rate = 1.0 + max(-0.003, min(0.003, e * 0.00030 + integral * 0.00004))
        _lastErrorMs = errMs
        let stepFade: Float = 1.0 / 192.0
        for i in 0..<frameCount {
            smoothGain += (targetGain - smoothGain) * 0.015
            let i0 = Int64(floor(readPos))
            if i0 < 0 || i0 + 1 >= maxWrittenIdx {
                outL[i] = 0; outR[i] = 0
                fadeLevel = max(0, fadeLevel - stepFade * 2)
            } else {
                let frac = Float(readPos - Double(i0))
                let p0 = Int(i0 & Int64(Self.ringMask)), p1 = Int((i0 + 1) & Int64(Self.ringMask))
                fadeLevel = min(1, fadeLevel + stepFade)
                let g = smoothGain * fadeLevel
                outL[i] = (leftRing[p0] + (leftRing[p1] - leftRing[p0]) * frac) * g
                outR[i] = (rightRing[p0] + (rightRing[p1] - rightRing[p0]) * frac) * g
            }
            readPos += rate
        }
        return true
    }

    private func renderTrackLocked(
        frameCount: Int,
        outL: UnsafeMutablePointer<Float>,
        outR: UnsafeMutablePointer<Float>,
        speakerRoomMs: Double,
        targetGain: Float
    ) -> Bool {
        guard trackPlaying, !trackLeft.isEmpty else { return false }
        let total = trackLeft.count
        if trackStopAtRoomMs >= 0 && speakerRoomMs >= trackStopAtRoomMs {
            trackPlaying = false
            trackStopAtRoomMs = -1
            return false
        }
        let samplesPerMs = Self.rate / 1000.0
        let desiredIdx = (trackPosMs + (speakerRoomMs - trackAtRoomMs)) * samplesPerMs
        guard desiredIdx.isFinite else { return false }
        if desiredIdx + Double(frameCount) <= 0 || desiredIdx >= Double(total - 1) {
            return false
        }
        var errMs = trackPrimed ? (desiredIdx - trackReadPos) / samplesPerMs : 0.0
        if !trackPrimed || abs(errMs) > 45.0 {
            trackReadPos = desiredIdx
            trackIntegral = 0
            trackPrimed = true
            trackFade = 0
            errMs = 0
        }
        let e = abs(errMs) < 0.8 ? 0.0 : errMs
        trackIntegral = max(-40.0, min(40.0, trackIntegral + e * (Double(frameCount) / Self.rate)))
        let rate = 1.0 + max(-0.004, min(0.004, e * 0.00028 + trackIntegral * 0.00003))
        _lastErrorMs = errMs
        let stepFade: Float = 1.0 / 240.0
        for i in 0..<frameCount {
            smoothGain += (targetGain - smoothGain) * 0.015
            let sampleRoomMs = speakerRoomMs + Double(i) / samplesPerMs
            if trackStopAtRoomMs >= 0 && sampleRoomMs >= trackStopAtRoomMs {
                outL[i] = 0; outR[i] = 0
                trackFade = max(0, trackFade - stepFade * 4)
            } else {
                let i0 = Int(floor(trackReadPos))
                if i0 < 0 || i0 + 1 >= total {
                    outL[i] = 0; outR[i] = 0
                    trackFade = max(0, trackFade - stepFade * 2)
                } else {
                    let frac = Float(trackReadPos - Double(i0))
                    trackFade = min(1, trackFade + stepFade)
                    let g = smoothGain * trackFade
                    outL[i] = (trackLeft[i0] + (trackLeft[i0 + 1] - trackLeft[i0]) * frac) * g
                    outR[i] = (trackRight[i0] + (trackRight[i0 + 1] - trackRight[i0]) * frac) * g
                }
            }
            trackReadPos += rate
        }
        return true
    }

    private static func chirp(seconds t: Double, up: Bool) -> Double {
        let len = 0.045
        let a = up ? 900.0 : 3300.0, b = up ? 3300.0 : 900.0
        let phase = 2.0 * .pi * (a * t + (b - a) * t * t / (2.0 * len))
        let w = sin(.pi * t / len)
        return sin(phase) * w * w
    }
}
