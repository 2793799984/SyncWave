import CryptoKit
import Foundation
import Network
import os
import UIKit

enum ConnectionPhase: Equatable {
    case idle
    case connecting
    case connected
    case reconnecting
    case lost(String)
}

final class UdpStatsBox: @unchecked Sendable {
    private var lock = os_unfair_lock()
    private var _lastPongMs: Double = -1e9
    private var _lastAudioMs: Double = -1e9

    var lastPongMs: Double {
        os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }
        return _lastPongMs
    }
    var lastAudioMs: Double {
        os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }
        return _lastAudioMs
    }
    func markPong(_ t: Double) {
        os_unfair_lock_lock(&lock); _lastPongMs = t; os_unfair_lock_unlock(&lock)
    }
    func markAudio(_ t: Double) {
        os_unfair_lock_lock(&lock); _lastAudioMs = t; os_unfair_lock_unlock(&lock)
    }
    func reset() {
        os_unfair_lock_lock(&lock); _lastPongMs = -1e9; _lastAudioMs = -1e9; os_unfair_lock_unlock(&lock)
    }
}

@MainActor
final class SyncClient: ObservableObject {
    @Published var phase: ConnectionPhase = .idle
    @Published var statusText = "未连接"
    @Published var connected = false
    @Published var welcome: RoomWelcome?
    @Published var roomState: RoomState?
    @Published var savedRoom: SavedRoom?
    @Published var elapsedMs = 0.0
    @Published var loadingTrackId = ""
    @Published var trackProblem = ""
    @Published var audioUnlocked = false
    @Published var uploading = false
    @Published var uploadProgress = 0.0
    @Published var uploadLabel = ""
    @Published var toastMessage: String?

    @Published var rttMs = 0.0
    @Published var driftMs = 0.0
    @Published var hwLatencyMs = 20.0
    @Published var roomDelayMs = 80.0
    @Published var skewPpm = 0.0
    @Published var clockLocked = false
    @Published var udpActive = false

    @Published var deviceName: String = {
        let saved = UserDefaults.standard.string(forKey: "sw.name")?.trimmingCharacters(in: .whitespacesAndNewlines)
        return (saved?.isEmpty == false) ? saved! : UIDevice.current.name
    }()
    @Published var acousticOffsetMs: Double = UserDefaults.standard.double(forKey: "sw.offset") {
        didSet {
            UserDefaults.standard.set(acousticOffsetMs, forKey: "sw.offset")
            audio.acousticOffsetMs = acousticOffsetMs
            sendStatusNow()
        }
    }
    @Published var localTrim: Double = {
        let v = UserDefaults.standard.object(forKey: "sw.trim") as? Double
        return v ?? 100.0
    }() {
        didSet {
            UserDefaults.standard.set(localTrim, forKey: "sw.trim")
            updateGain()
        }
    }
    @Published var jitterMs: Double = {
        let v = UserDefaults.standard.object(forKey: "sw.jitter") as? Double
        return v ?? 55.0
    }() {
        didSet {
            UserDefaults.standard.set(jitterMs, forKey: "sw.jitter")
            audio.jitterMs = jitterMs
            audio.resetLive()
        }
    }
    @Published var lowBandwidth: Bool = UserDefaults.standard.bool(forKey: "sw.lowbw") {
        didSet { UserDefaults.standard.set(lowBandwidth, forKey: "sw.lowbw") }
    }
    @Published var playbackEnabled: Bool = {
        if UserDefaults.standard.object(forKey: "sw.playback") == nil { return true }
        return UserDefaults.standard.bool(forKey: "sw.playback")
    }() {
        didSet {
            UserDefaults.standard.set(playbackEnabled, forKey: "sw.playback")
            updateGain()
        }
    }

    let clock: ClockFilter
    let audio: SyncAudioEngine
    let nowPlaying = NowPlayingController()
    let udpStats = UdpStatsBox()
    let udpQueue = DispatchQueue(label: "sw.udp", qos: .userInteractive)

    var wsTask: URLSessionWebSocketTask?
    var udpConn: NWConnection?
    var udpTimersStarted = false
    var timers: [Timer] = []
    var uiTimer: Timer?
    var reconnectTimer: Timer?
    var toastTimer: Timer?

    var host = ""
    var httpPort = 8765
    var key = ""
    var keyHash: UInt64 = 0
    var roomLevel = 58
    var muted = false
    var pingSeq: Int32 = 0
    var wsPingCounter = 0
    var wsPingTimes: [Int: Double] = [:]
    var lastWsPongMs = 0.0
    var retries = 0
    var everConnected = false
    var userDisconnected = true
    var activeProbeId: String?

    var loadedTrackId = ""
    var loadedTrackDurationMs = 0.0
    var reportedReadyId = ""
    var trackLoadTask: Task<Void, Never>?
    var pairTask: Task<Void, Never>?
    var lastVolumeSendMs = 0.0

    init() {
        let c = ClockFilter()
        self.clock = c
        self.audio = SyncAudioEngine(clock: c)
        audio.acousticOffsetMs = acousticOffsetMs
        audio.jitterMs = jitterMs
        updateGain()
        loadSavedRoom()
        setupAudioAndRemoteCallbacks()
    }
}

extension SyncClient {
    func connect(rawAddress: String, pin: String) {
        teardownConnection(stopAudio: false)
        userDisconnected = false
        everConnected = false
        retries = 0

        let parsed = Self.parseAddress(rawAddress)
        guard !parsed.host.isEmpty, (1...65535).contains(parsed.port) else {
            statusText = "请输入有效的房主局域网地址或扫码加入"
            phase = .idle
            return
        }
        let cleanPin = pin.trimmingCharacters(in: .whitespacesAndNewlines)
        if (parsed.key ?? "").isEmpty && cleanPin.count != 6 {
            statusText = "请输入六位房间码"
            phase = .idle
            return
        }
        host = parsed.host
        httpPort = parsed.port

        do {
            try audio.start()
            audioUnlocked = audio.isRunning
        } catch {
            statusText = "音频引擎启动失败：\(error.localizedDescription)"
            phase = .idle
            return
        }

        phase = .connecting
        statusText = "正在连接 \(host):\(httpPort)…"
        if let extractedKey = parsed.key, !extractedKey.isEmpty {
            startSession(key: extractedKey)
        } else {
            pair(pin: cleanPin)
        }
    }

    func reconnectSaved() {
        guard let saved = savedRoom else { return }
        connect(rawAddress: "http://\(saved.host):\(saved.port)/#\(saved.key)", pin: "")
    }

    func retryCurrentConnection() {
        guard !host.isEmpty, !key.isEmpty else { return }
        userDisconnected = false
        retries = 0
        trackProblem = ""
        reportedReadyId = ""
        do {
            try audio.start()
            audioUnlocked = audio.isRunning
        } catch {
            showToast("音频引擎启动失败：\(error.localizedDescription)")
        }
        startSession(key: key)
    }

    func disconnect(forget: Bool = false) {
        userDisconnected = true
        teardownConnection(stopAudio: true)
        welcome = nil
        roomState = nil
        loadedTrackId = ""
        reportedReadyId = ""
        loadingTrackId = ""
        trackProblem = ""
        audio.clearTrack()
        nowPlaying.clear()
        phase = .idle
        statusText = "未连接"
        if forget {
            key = ""
            savedRoom = nil
            UserDefaults.standard.removeObject(forKey: "sw.savedRoom")
        }
    }

    func handleForeground() {
        guard !userDisconnected, !host.isEmpty, !key.isEmpty else { return }
        if !audio.isRunning {
            try? audio.start()
            audioUnlocked = audio.isRunning
            if connected { sendHello() }
        }
        if !connected || (ClockFilter.monotonicMs() - lastWsPongMs) > 8000.0 {
            startSession(key: key)
        } else {
            burstWsPings()
        }
    }

    static func parseAddress(_ raw: String) -> (host: String, port: Int, key: String?) {
        var addr = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if addr.hasPrefix("http://") { addr.removeFirst(7) }
        else if addr.hasPrefix("https://") { addr.removeFirst(8) }
        var extractedKey: String?
        if let hashIdx = addr.firstIndex(of: "#") {
            let frag = String(addr[addr.index(after: hashIdx)...])
            if let amp = frag.firstIndex(of: "&") {
                let first = String(frag[..<amp])
                extractedKey = first.hasPrefix("key=") ? String(first.dropFirst(4)) : first
            } else {
                extractedKey = frag.hasPrefix("key=") ? String(frag.dropFirst(4)) : frag
            }
            addr = String(addr[..<hashIdx])
        }
        if let slash = addr.firstIndex(of: "/") { addr = String(addr[..<slash]) }
        var parsedPort = 8765
        if let colon = addr.lastIndex(of: ":"), let p = Int(addr[addr.index(after: colon)...]), (1...65535).contains(p) {
            parsedPort = p
            addr = String(addr[..<colon])
        }
        return (addr, parsedPort, extractedKey)
    }
}

extension SyncClient {
    func saveCurrentRoom() {
        guard !host.isEmpty, !key.isEmpty else { return }
        let room = SavedRoom(host: host, port: httpPort, key: key)
        savedRoom = room
        if let data = try? JSONEncoder().encode(room) {
            UserDefaults.standard.set(data, forKey: "sw.savedRoom")
        }
    }

    func loadSavedRoom() {
        guard let data = UserDefaults.standard.data(forKey: "sw.savedRoom"),
              let room = try? JSONDecoder().decode(SavedRoom.self, from: data) else { return }
        savedRoom = room
    }

    func teardownConnection(stopAudio: Bool) {
        timers.forEach { $0.invalidate() }; timers.removeAll()
        uiTimer?.invalidate(); uiTimer = nil
        reconnectTimer?.invalidate(); reconnectTimer = nil
        trackLoadTask?.cancel(); trackLoadTask = nil
        pairTask?.cancel(); pairTask = nil
        loadingTrackId = ""
        wsPingTimes.removeAll()
        udpTimersStarted = false
        if let conn = udpConn {
            udpConn = nil
            sendUnsubAndCancel(conn)
        }
        udpStats.reset()
        wsTask?.cancel(with: .normalClosure, reason: nil); wsTask = nil
        connected = false
        udpActive = false
        clockLocked = false
        if stopAudio {
            audio.stop()
            audioUnlocked = false
        } else {
            audio.resetLive()
        }
    }

    func pair(pin: String) {
        pairTask?.cancel()
        pairTask = Task { [weak self] in
            guard let self else { return }
            do {
                let pairedKey = try await RoomAPI.pair(host: host, port: httpPort, pin: pin)
                guard !Task.isCancelled, !userDisconnected else { return }
                startSession(key: pairedKey)
            } catch {
                guard !Task.isCancelled, !userDisconnected else { return }
                audio.stop()
                audioUnlocked = false
                statusText = error.localizedDescription
                phase = .idle
            }
        }
    }

    func startSession(key: String) {
        teardownConnection(stopAudio: false)
        self.key = key
        let digest = SHA256.hash(data: Data(key.utf8))
        self.keyHash = digest.withUnsafeBytes { $0.load(as: UInt64.self).littleEndian }
        guard let url = URL(string: "ws://\(host):\(httpPort)/socket") else { return }
        var req = URLRequest(url: url)
        req.timeoutInterval = 8
        req.setValue("http://\(host):\(httpPort)", forHTTPHeaderField: "Origin")
        req.setValue("sw1, key.\(key)", forHTTPHeaderField: "Sec-WebSocket-Protocol")
        let task = URLSession.shared.webSocketTask(with: req)
        wsTask = task
        phase = everConnected ? .reconnecting : .connecting
        task.resume()
        receiveWs(task)
    }

    func receiveWs(_ task: URLSessionWebSocketTask) {
        task.receive { [weak self] result in
            Task { @MainActor [weak self] in
                guard let self, self.wsTask === task else { return }
                switch result {
                case .success(.string(let text)):
                    self.handleWsText(text)
                    self.receiveWs(task)
                case .success(.data(let data)):
                    self.handleWsBinary(data)
                    self.receiveWs(task)
                case .success:
                    self.receiveWs(task)
                case .failure(let err):
                    self.handleWsDropped(error: err)
                }
            }
        }
    }

    func handleWsDropped(error: Error) {
        guard !userDisconnected else { return }
        teardownConnection(stopAudio: false)
        retries += 1
        if !everConnected && retries >= 2 {
            let msg = "无法连接房间：\(error.localizedDescription)"
            audio.stop(); audioUnlocked = false
            statusText = msg
            phase = .lost(msg)
            return
        }
        if retries >= 4 {
            let msg = "房间连接中断，请检查 Wi-Fi 或重新扫码加入。"
            audio.stop(); audioUnlocked = false
            statusText = msg
            phase = .lost(msg)
            return
        } else {
            phase = .reconnecting
            statusText = "连接中断，正在重连…"
            showToast("连接中断，正在重连…")
        }
        let delay = min(7.0, 0.45 * pow(1.8, Double(min(6, retries - 1))))
        reconnectTimer = Timer.scheduledTimer(withTimeInterval: delay, repeats: false) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, !self.userDisconnected, !self.key.isEmpty else { return }
                self.startSession(key: self.key)
            }
        }
    }
}

extension SyncClient {
    func handleWsText(_ text: String) {
        guard let data = text.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = obj["type"] as? String else { return }

        switch type {
        case "welcome":
            connected = true
            everConnected = true
            retries = 0
            phase = .connected
            lastWsPongMs = ClockFilter.monotonicMs()
            let serverNow = (obj["now"] as? NSNumber)?.doubleValue ?? 0
            clock.reset(estimate: serverNow - ClockFilter.monotonicMs())
            let w = RoomWelcome(
                id: obj["id"] as? String ?? "",
                owner: obj["owner"] as? Bool ?? false,
                android: obj["android"] as? Bool ?? false,
                urls: obj["urls"] as? [String] ?? [],
                key: obj["key"] as? String ?? key,
                pin: obj["pin"] as? String ?? "",
                installer: obj["installer"] as? String ?? "",
                udpPort: (obj["udpPort"] as? NSNumber)?.intValue ?? 0
            )
            welcome = w
            saveCurrentRoom()
            trackProblem = ""
            loadingTrackId = ""
            reportedReadyId = ""
            sendHello()
            startWsTimers()
            if let p = UInt16(exactly: w.udpPort), p > 0 { startUdp(port: p) }
            startUiTimer()
            statusText = "已连接 · 正在对时"

        case "pong":
            let id = (obj["id"] as? NSNumber)?.intValue ?? -1
            guard let t0 = wsPingTimes.removeValue(forKey: id) else { return }
            let t3 = ClockFilter.monotonicMs()
            lastWsPongMs = t3
            let s1 = (obj["s1"] as? NSNumber)?.doubleValue ?? 0
            let s2 = (obj["s2"] as? NSNumber)?.doubleValue ?? 0
            let udpFresh = (t3 - udpStats.lastPongMs) < 3000.0
            if !udpFresh {
                let before = clock.locked
                clock.observe(t0: t0, s1: s1, s2: s2, t3: t3)
                if !before && clock.locked { onClockLocked() }
            }

        case "state":
            let nextState = RoomState.parse(obj)
            applyRoomState(nextState)

        case "network":
            if let urls = obj["urls"] as? [String], var w = welcome {
                w.urls = urls
                welcome = w
            }

        case "probe":
            activeProbeId = obj["id"] as? String
            let at = (obj["at"] as? NSNumber)?.doubleValue ?? 0
            let up = obj["up"] as? Bool ?? false
            audio.triggerProbe(atRoomMs: at, up: up)
            showToast("正在声学校准 · 请保持设备静止")

        case "calibrated":
            if let id = obj["id"] as? String, id == activeProbeId {
                let delay = (obj["delay"] as? NSNumber)?.doubleValue ?? 0
                acousticOffsetMs = delay
                activeProbeId = nil
                showToast("声学校准完成：\(Int(delay.rounded())) ms")
            }

        case "error", "notice":
            if let msg = obj["message"] as? String, !msg.isEmpty {
                showToast(msg)
            }

        default:
            break
        }
    }

    func handleWsBinary(_ data: Data) {
        guard let state = roomState, state.live, audioUnlocked, playbackEnabled, clock.locked,
              data.count > 16, (data.count - 16) % 4 == 0 else { return }
        let nowMs = ClockFilter.monotonicMs()
        if (nowMs - udpStats.lastAudioMs) < 1500.0 { return }
        let rate = readLE(UInt32.self, data, 4)
        let sent = readLE(Double.self, data, 8)
        guard rate == 48000, sent.isFinite else { return }
        let frames = (data.count - 16) / 4
        audio.pushPcm16(captureMs: sent, targetDelayMs: state.liveDelay, data: data, offset: 16, frames: frames)
    }
}

extension SyncClient {
    @discardableResult
    func sendWs(_ dict: [String: Any]) -> Bool {
        guard connected, let wsTask,
              let data = try? JSONSerialization.data(withJSONObject: dict),
              let str = String(data: data, encoding: .utf8) else { return false }
        wsTask.send(.string(str)) { _ in }
        return true
    }

    func sendHello() {
        _ = sendWs(["type": "hello", "name": deviceName, "unlocked": audioUnlocked, "playback": playbackEnabled])
    }

    func sendWsPing() {
        wsPingCounter += 1
        let id = wsPingCounter
        wsPingTimes[id] = ClockFilter.monotonicMs()
        if wsPingTimes.count > 32, let oldest = wsPingTimes.keys.min() {
            wsPingTimes.removeValue(forKey: oldest)
        }
        _ = sendWs(["type": "ping", "id": id])
    }

    func burstWsPings() {
        let offsets = [0.0, 0.042, 0.086, 0.135, 0.205, 0.320, 0.510, 0.810, 1.250]
        for delay in offsets {
            let t = Timer.scheduledTimer(withTimeInterval: delay, repeats: false) { [weak self] _ in
                Task { @MainActor [weak self] in self?.sendWsPing() }
            }
            timers.append(t)
        }
    }

    func startWsTimers() {
        burstWsPings()
        timers.append(Timer.scheduledTimer(withTimeInterval: 2.3, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.connected else { return }
                if (ClockFilter.monotonicMs() - self.lastWsPongMs) > 12000.0 {
                    self.wsTask?.cancel(with: .goingAway, reason: nil)
                    return
                }
                self.sendWsPing()
                self.sendStatusNow()
            }
        })
    }

    func startUdp(port: UInt16) {
        guard let nwPort = NWEndpoint.Port(rawValue: port) else { return }
        udpConn?.cancel()
        udpTimersStarted = false
        let endpoint = NWEndpoint.hostPort(host: NWEndpoint.Host(host), port: nwPort)
        let conn = NWConnection(to: endpoint, using: .udp)
        udpConn = conn
        conn.stateUpdateHandler = { [weak self] state in
            if case .ready = state {
                Task { @MainActor [weak self] in
                    guard let self, self.udpConn === conn, !self.udpTimersStarted else { return }
                    self.receiveUdp(conn)
                    self.startUdpTimers()
                }
            }
        }
        conn.start(queue: udpQueue)
    }

    func startUdpTimers() {
        guard !udpTimersStarted else { return }
        udpTimersStarted = true
        for i in 0..<10 {
            let t = Timer.scheduledTimer(withTimeInterval: Double(i) * 0.035, repeats: false) { [weak self] _ in
                Task { @MainActor [weak self] in self?.sendUdpPing() }
            }
            timers.append(t)
        }
        timers.append(Timer.scheduledTimer(withTimeInterval: 0.45, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in self?.sendUdpPing() }
        })
        timers.append(Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in self?.sendSubAndRefresh() }
        })
    }
}

extension SyncClient {
    func sendUdpPing() {
        guard let udpConn else { return }
        pingSeq &+= 1
        var d = Data(capacity: 28)
        d.append(contentsOf: [0x53, 0x57, 2, 1])
        appendLE(&d, pingSeq)
        appendLE(&d, ClockFilter.monotonicMs())
        appendLE(&d, keyHash)
        appendLE(&d, Int32(0))
        udpConn.send(content: d, completion: .idempotent)
    }

    func sendSubAndRefresh() {
        audio.refreshLatency()
        hwLatencyMs = audio.outputLatencyMs
        rttMs = clock.rtt
        driftMs = audio.lastErrorMs
        skewPpm = clock.skewPpm
        clockLocked = clock.locked
        udpActive = (ClockFilter.monotonicMs() - udpStats.lastPongMs) < 3500.0
        guard let udpConn else { return }
        var d = Data(capacity: 32)
        d.append(contentsOf: [0x53, 0x57, 2, 3])
        appendLE(&d, keyHash)
        appendLE(&d, Int32(lowBandwidth ? 1 : 0))
        appendLE(&d, Float(hwLatencyMs))
        appendLE(&d, Float(rttMs))
        appendLE(&d, Float(acousticOffsetMs))
        appendLE(&d, Int32(1))
        udpConn.send(content: d, completion: .idempotent)
        sendStatusNow()
    }

    func sendStatusNow() {
        guard connected else { return }
        _ = sendWs([
            "type": "status",
            "rtt": clock.rtt,
            "latency": audio.outputLatencyMs,
            "drift": audio.lastErrorMs,
            "delay": acousticOffsetMs,
            "udp": udpActive,
            "unlocked": audioUnlocked
        ])
    }

    func sendUnsubAndCancel(_ conn: NWConnection) {
        var d = Data(capacity: 12)
        d.append(contentsOf: [0x53, 0x57, 2, 6])
        appendLE(&d, keyHash)
        conn.send(content: d, completion: .contentProcessed { _ in conn.cancel() })
    }

    nonisolated func receiveUdp(_ conn: NWConnection) {
        conn.receiveMessage { [weak self] data, _, _, err in
            let t3 = ClockFilter.monotonicMs()
            if let data, data.count >= 12, data[0] == 0x53, data[1] == 0x57, data[2] == 2 {
                self?.handleUdp(data, t3: t3)
            }
            if case .posix(.ECANCELED) = err { return }
            if conn.state != .cancelled { self?.receiveUdp(conn) }
        }
    }

    nonisolated func handleUdp(_ data: Data, t3: Double) {
        let type = data[3]
        if type == 2 && data.count >= 36 {
            let t0 = readLE(Double.self, data, 8)
            let s1 = readLE(Double.self, data, 16)
            let s2 = readLE(Double.self, data, 24)
            udpStats.markPong(t3)
            let before = clock.locked
            clock.observe(t0: t0, s1: s1, s2: s2, t3: t3)
            if !before && clock.locked {
                Task { @MainActor [weak self] in self?.onClockLocked() }
            }
        } else if type == 4 && data.count > 28 && clock.locked {
            let capMs = readLE(Double.self, data, 12)
            let delayMs = Double(readLE(Float.self, data, 20))
            let codec = data[24]
            let frames = Int(readLE(UInt16.self, data, 26))
            guard capMs.isFinite, delayMs.isFinite, frames > 0, frames <= 4800 else { return }
            if codec == 0 {
                guard data.count >= 28 + frames * 4 else { return }
                udpStats.markAudio(t3)
                audio.pushPcm16(captureMs: capMs, targetDelayMs: delayMs, data: data, offset: 28, frames: frames)
            } else if codec == 1 {
                guard data.count >= 28 + 8 + frames else { return }
                udpStats.markAudio(t3)
                let (l, r) = ImaAdpcm.decodeStereo(data: data, offset: 28, frames: frames)
                audio.pushFloats(captureMs: capMs, targetDelayMs: delayMs, left: l, right: r)
            }
        }
    }

    func appendLE<T>(_ d: inout Data, _ value: T) {
        var v = value
        withUnsafeBytes(of: &v) { d.append(contentsOf: $0) }
    }

    nonisolated func readLE<T>(_ type: T.Type, _ data: Data, _ offset: Int) -> T {
        data.withUnsafeBytes { $0.loadUnaligned(fromByteOffset: offset, as: T.self) }
    }
}
