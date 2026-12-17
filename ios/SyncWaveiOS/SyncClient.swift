import CryptoKit
import Foundation
import Network
import UIKit

@MainActor
final class SyncClient: ObservableObject {
    @Published var statusText = "未连接"
    @Published var connected = false
    @Published var rttMs = 0.0
    @Published var driftMs = 0.0
    @Published var hwLatencyMs = 20.0
    @Published var roomDelayMs = 80.0
    @Published var skewPpm = 0.0
    @Published var acousticOffsetMs: Double = UserDefaults.standard.double(forKey: "sw.offset") {
        didSet {
            UserDefaults.standard.set(acousticOffsetMs, forKey: "sw.offset")
            audio.acousticOffsetMs = acousticOffsetMs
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
    @Published var lowBandwidth = false

    private let clock: ClockFilter
    private let audio: SyncAudioEngine
    private let udpQueue = DispatchQueue(label: "sw.udp", qos: .userInteractive)
    private var wsTask: URLSessionWebSocketTask?
    private var udpConn: NWConnection?
    private var timers: [Timer] = []
    private var host = ""
    private var httpPort = 8765
    private var key = ""
    private var keyHash: UInt64 = 0
    private var roomLevel = 65
    private var muted = false
    private var pingSeq: Int32 = 0
    private var activeProbeId: String?

    init() {
        let c = ClockFilter()
        self.clock = c
        self.audio = SyncAudioEngine(clock: c)
        audio.acousticOffsetMs = acousticOffsetMs
        updateGain()
    }

    private func updateGain() {
        audio.gain = muted ? 0 : Float((Double(roomLevel) / 100.0) * (localTrim / 100.0))
    }

    func connect(rawAddress: String, pin: String) {
        disconnect()
        var addr = rawAddress.trimmingCharacters(in: .whitespacesAndNewlines)
        if addr.hasPrefix("http://") { addr.removeFirst(7) }
        else if addr.hasPrefix("https://") { addr.removeFirst(8) }
        var extractedKey: String?
        if let hashIdx = addr.firstIndex(of: "#") {
            let frag = String(addr[addr.index(after: hashIdx)...])
            extractedKey = frag.hasPrefix("key=") ? String(frag.dropFirst(4)) : frag
            addr = String(addr[..<hashIdx])
        }
        if let slash = addr.firstIndex(of: "/") { addr = String(addr[..<slash]) }
        var parsedPort = 8765
        if let colon = addr.lastIndex(of: ":"), let p = Int(addr[addr.index(after: colon)...]) {
            parsedPort = p; addr = String(addr[..<colon])
        }
        guard !addr.isEmpty else { statusText = "请输入房主局域网地址"; return }
        host = addr; httpPort = parsedPort
        do { try audio.start() } catch { statusText = "音频引擎启动失败：\(error.localizedDescription)"; return }
        statusText = "正在连接 \(host):\(httpPort)…"
        if let k = extractedKey, !k.isEmpty {
            startSession(key: k)
        } else {
            pair(pin: pin.trimmingCharacters(in: .whitespacesAndNewlines))
        }
    }

    func disconnect() {
        timers.forEach { $0.invalidate() }; timers.removeAll()
        sendUnsub()
        udpConn?.cancel(); udpConn = nil
        wsTask?.cancel(with: .normalClosure, reason: nil); wsTask = nil
        audio.stop()
        connected = false
        statusText = "已断开"
    }

    private func pair(pin: String) {
        guard let url = URL(string: "http://\(host):\(httpPort)/pair") else { return }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = Data(pin.utf8)
        Task {
            do {
                let (data, resp) = try await URLSession.shared.data(for: req)
                guard let http = resp as? HTTPURLResponse, http.statusCode == 200 else {
                    statusText = String(data: data, encoding: .utf8) ?? "配对码错误"
                    return
                }
                if let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let k = obj["key"] as? String {
                    startSession(key: k)
                }
            } catch {
                statusText = "连接失败：\(error.localizedDescription)"
            }
        }
    }

    private func startSession(key: String) {
        self.key = key
        let digest = SHA256.hash(data: Data(key.utf8))
        self.keyHash = digest.withUnsafeBytes { $0.load(as: UInt64.self).littleEndian }
        guard let url = URL(string: "ws://\(host):\(httpPort)/socket") else { return }
        var req = URLRequest(url: url)
        req.setValue("http://\(host):\(httpPort)", forHTTPHeaderField: "Origin")
        req.setValue("sw1, key.\(key)", forHTTPHeaderField: "Sec-WebSocket-Protocol")
        let task = URLSession.shared.webSocketTask(with: req)
        wsTask = task
        task.resume()
        receiveWs(task)
    }

    private func receiveWs(_ task: URLSessionWebSocketTask) {
        task.receive { [weak self] result in
            Task { @MainActor [weak self] in
                guard let self, self.wsTask === task else { return }
                switch result {
                case .success(.string(let text)):
                    self.handleWs(text)
                    self.receiveWs(task)
                case .success:
                    self.receiveWs(task)
                case .failure(let err):
                    self.connected = false
                    self.statusText = "房间连接中断：\(err.localizedDescription)"
                }
            }
        }
    }

    private func handleWs(_ text: String) {
        guard let data = text.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = obj["type"] as? String else { return }
        if type == "welcome" {
            connected = true
            let serverNow = obj["now"] as? Double ?? 0
            clock.reset(estimate: serverNow - ClockFilter.monotonicMs())
            let name = "\(UIDevice.current.name) (iOS UDP)"
            sendWs(["type": "hello", "name": name, "unlocked": true])
            if let port = obj["udpPort"] as? Int, port > 0 { startUdp(port: UInt16(port)) }
            statusText = "已加入 · 正在 UDP 对时"
        } else if type == "state" {
            roomLevel = obj["level"] as? Int ?? roomLevel
            muted = obj["muted"] as? Bool ?? muted
            updateGain()
            let live = obj["live"] as? Bool ?? false
            roomDelayMs = obj["liveDelay"] as? Double ?? roomDelayMs
            statusText = live ? (clock.locked ? "UDP 原生低延迟同步中" : "正在锁定房间时钟…") : "等待建房端开启实时转播"
        } else if type == "probe" {
            activeProbeId = obj["id"] as? String
            audio.triggerProbe(atRoomMs: obj["at"] as? Double ?? 0, up: obj["up"] as? Bool ?? false)
            statusText = "正在声学校准 · 请保持安静"
        } else if type == "calibrated", (obj["id"] as? String) == activeProbeId {
            let delay = obj["delay"] as? Double ?? 0
            acousticOffsetMs = delay
            activeProbeId = nil
            statusText = "声学校准完成：\(Int(delay)) ms"
        } else if type == "error" || type == "notice" {
            if let m = obj["message"] as? String { statusText = m }
        }
    }

    private func sendWs(_ dict: [String: Any]) {
        guard let wsTask, let data = try? JSONSerialization.data(withJSONObject: dict),
              let str = String(data: data, encoding: .utf8) else { return }
        wsTask.send(.string(str)) { _ in }
    }

    private func startUdp(port: UInt16) {
        let endpoint = NWEndpoint.hostPort(host: NWEndpoint.Host(host), port: NWEndpoint.Port(rawValue: port)!)
        let conn = NWConnection(to: endpoint, using: .udp)
        udpConn = conn
        conn.stateUpdateHandler = { [weak self] state in
            if case .ready = state {
                self?.receiveUdp(conn)
                Task { @MainActor [weak self] in self?.startUdpTimers() }
            }
        }
        conn.start(queue: udpQueue)
    }

    private func startUdpTimers() {
        timers.forEach { $0.invalidate() }; timers.removeAll()
        for i in 0..<10 {
            let t = Timer.scheduledTimer(withTimeInterval: Double(i) * 0.035, repeats: false) { [weak self] _ in
                Task { @MainActor [weak self] in self?.sendPing() }
            }
            timers.append(t)
        }
        timers.append(Timer.scheduledTimer(withTimeInterval: 0.45, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in self?.sendPing() }
        })
        timers.append(Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in self?.sendSubAndRefresh() }
        })
    }

    private func sendPing() {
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

    private func sendSubAndRefresh() {
        audio.refreshLatency()
        hwLatencyMs = audio.outputLatencyMs
        rttMs = clock.rtt
        driftMs = audio.lastErrorMs
        skewPpm = clock.skewPpm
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
        if connected {
            sendWs(["type": "status", "rtt": rttMs, "latency": hwLatencyMs,
                    "drift": driftMs, "delay": acousticOffsetMs, "udp": true, "unlocked": true])
        }
    }

    private func sendUnsub() {
        guard let udpConn else { return }
        var d = Data(capacity: 12)
        d.append(contentsOf: [0x53, 0x57, 2, 6])
        appendLE(&d, keyHash)
        udpConn.send(content: d, completion: .idempotent)
    }

    private nonisolated func receiveUdp(_ conn: NWConnection) {
        conn.receiveMessage { [weak self] data, _, _, err in
            let t3 = ClockFilter.monotonicMs()
            if let data, data.count >= 12, data[0] == 0x53, data[1] == 0x57, data[2] == 2 {
                self?.handleUdp(data, t3: t3)
            }
            if err == nil { self?.receiveUdp(conn) }
        }
    }

    private nonisolated func handleUdp(_ data: Data, t3: Double) {
        let type = data[3]
        if type == 2 && data.count >= 36 {
            let t0 = readLE(Double.self, data, 8)
            let s1 = readLE(Double.self, data, 16)
            let s2 = readLE(Double.self, data, 24)
            clock.observe(t0: t0, s1: s1, s2: s2, t3: t3)
        } else if type == 4 && data.count > 28 && clock.locked {
            let capMs = readLE(Double.self, data, 12)
            let delayMs = Double(readLE(Float.self, data, 20))
            let codec = data[24]
            let frames = Int(readLE(UInt16.self, data, 26))
            if codec == 0 {
                audio.pushPcm16(captureMs: capMs, targetDelayMs: delayMs, data: data, offset: 28, frames: frames)
            } else if codec == 1 {
                let (l, r) = ImaAdpcm.decodeStereo(data: data, offset: 28, frames: frames)
                audio.pushFloats(captureMs: capMs, targetDelayMs: delayMs, left: l, right: r)
            }
        }
    }

    private func appendLE<T>(_ d: inout Data, _ value: T) {
        var v = value
        withUnsafeBytes(of: &v) { d.append(contentsOf: $0) }
    }

    private nonisolated func readLE<T>(_ type: T.Type, _ data: Data, _ offset: Int) -> T {
        data.withUnsafeBytes { $0.loadUnaligned(fromByteOffset: offset, as: T.self) }
    }
}
