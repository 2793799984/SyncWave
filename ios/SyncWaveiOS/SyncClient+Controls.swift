import Foundation
import UIKit

extension SyncClient {
    func setupAudioAndRemoteCallbacks() {
        audio.onEngineStateChanged = { [weak self] running in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.audioUnlocked = running
                if self.connected {
                    self.sendHello()
                    self.sendStatusNow()
                    if running { self.prepareTrackIfNeeded() }
                }
            }
        }
        nowPlaying.onPlay = { [weak self] in self?.handleRemotePlayPause(wantPlay: true) }
        nowPlaying.onPause = { [weak self] in self?.handleRemotePlayPause(wantPlay: false) }
        nowPlaying.onToggle = { [weak self] in self?.togglePlay() }
        nowPlaying.onNext = { [weak self] in
            guard let self else { return }
            if self.roomState?.live == true { self.sendMediaAction("next") }
            else { self.nextTrack() }
        }
        nowPlaying.onPrevious = { [weak self] in
            guard let self else { return }
            if self.roomState?.live == true { self.sendMediaAction("prev") }
            else { self.prevTrack() }
        }
        nowPlaying.onSeek = { [weak self] ms in
            guard let self, self.roomState?.live != true else { return }
            self.seek(ms: ms)
        }
    }

    private func handleRemotePlayPause(wantPlay: Bool) {
        if roomState?.live == true {
            if roomState?.canControl == true { sendMediaAction("toggle") }
            return
        }
        if wantPlay { play() } else { pause() }
    }

    func updateGain() {
        audio.gain = (muted || !playbackEnabled) ? 0 : Float((Double(roomLevel) / 100.0) * (localTrim / 100.0))
    }

    func onClockLocked() {
        clockLocked = true
        sendStatusNow()
        prepareTrackIfNeeded()
        if let state = roomState {
            applyTrackSchedule(state)
        }
    }

    func applyRoomState(_ state: RoomState) {
        let old = roomState
        roomState = state
        roomLevel = state.level
        muted = state.muted
        roomDelayMs = state.liveDelay
        if let selfId = welcome?.id,
           let me = state.devices.first(where: { $0.id == selfId }),
           me.playback != playbackEnabled {
            playbackEnabled = me.playback
            if !me.playback {
                trackLoadTask?.cancel()
                trackLoadTask = nil
                loadingTrackId = ""
                trackProblem = ""
                reportedReadyId = ""
                audio.clearTrack()
                audio.resetLive()
            } else {
                reportedReadyId = ""
            }
        }
        updateGain()
        audio.setLiveMode(state.live)

        if old?.track.id != state.track.id || old?.live != state.live {
            trackLoadTask?.cancel()
            trackLoadTask = nil
            loadingTrackId = ""
            trackProblem = ""
            reportedReadyId = ""
            if loadedTrackId != state.track.id {
                loadedTrackId = ""
                loadedTrackDurationMs = 0
                audio.clearTrack()
            }
        }

        if !playbackEnabled {
            statusText = playerStatusLabel
        } else if state.live {
            statusText = clock.locked ? (udpActive ? "UDP 原生低延迟同步中" : "实时转播同步中") : "正在锁定房间时钟…"
        } else {
            prepareTrackIfNeeded()
            applyTrackSchedule(state)
            statusText = playerStatusLabel
        }

        elapsedMs = state.position(atRoomMs: clock.nowMs())
        nowPlaying.update(state: state, elapsedMs: elapsedMs)
    }

    func applyTrackSchedule(_ state: RoomState) {
        guard connected, audioUnlocked, playbackEnabled, clock.locked, !state.live,
              loadedTrackId == state.track.id else { return }
        audio.updateTrackSchedule(
            trackId: state.track.id,
            mode: state.mode,
            atRoomMs: state.at,
            posMs: state.pos
        )
    }
}

extension SyncClient {
    func prepareTrackIfNeeded() {
        guard connected, audioUnlocked, playbackEnabled, let state = roomState, !state.live else { return }
        let track = state.track
        if loadedTrackId == track.id {
            if reportedReadyId != track.id, clock.locked {
                reportedReadyId = track.id
                _ = sendWs(["type": "ready", "id": track.id, "ms": loadedTrackDurationMs])
            }
            applyTrackSchedule(state)
            return
        }
        guard loadingTrackId != track.id, trackProblem.isEmpty else { return }
        loadingTrackId = track.id
        let hostCopy = host
        let portCopy = httpPort
        let keyCopy = key
        let expectedSize = track.size
        let trackId = track.id
        let trackName = track.name

        trackLoadTask?.cancel()
        trackLoadTask = Task { [weak self] in
            do {
                let decoded: DecodedAudio
                if trackId == "demo" || trackId == "tick" {
                    decoded = await Task.detached(priority: .userInitiated) {
                        SynthAudio.generate(id: trackId)
                    }.value
                } else {
                    let bytes = try await RoomAPI.fetchTrack(host: hostCopy, port: portCopy, key: keyCopy, id: trackId)
                    try Task.checkCancellation()
                    if expectedSize > 0 && Int64(bytes.count) != expectedSize {
                        throw AudioDecodeError.empty
                    }
                    decoded = try await Task.detached(priority: .userInitiated) {
                        try AudioDecoder.decode(data: bytes, nameHint: trackName)
                    }.value
                }
                try Task.checkCancellation()
                guard let self, self.roomState?.track.id == trackId, self.roomState?.live == false else { return }
                self.audio.loadTrack(id: trackId, audio: decoded)
                self.loadedTrackId = trackId
                self.loadedTrackDurationMs = decoded.durationMs
                self.loadingTrackId = ""
                self.reportedReadyId = ""
                self.prepareTrackIfNeeded()
            } catch is CancellationError {
                if let self, self.loadingTrackId == trackId { self.loadingTrackId = "" }
                return
            } catch {
                guard let self, !Task.isCancelled, (error as? URLError)?.code != .cancelled else {
                    if let self, self.loadingTrackId == trackId { self.loadingTrackId = "" }
                    return
                }
                guard self.roomState?.track.id == trackId else { return }
                let msg = error.localizedDescription.isEmpty ? "音频加载失败" : error.localizedDescription
                self.loadingTrackId = ""
                self.trackProblem = msg
                _ = self.sendWs(["type": "ready", "id": trackId, "ms": 0, "error": msg])
                self.showToast(msg)
            }
        }
    }

    func retryTrack() {
        trackProblem = ""
        reportedReadyId = ""
        prepareTrackIfNeeded()
    }

    func startUiTimer() {
        uiTimer?.invalidate()
        var ticks = 0
        uiTimer = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, let state = self.roomState else { return }
                self.elapsedMs = state.position(atRoomMs: self.clock.nowMs())
                ticks += 1
                if ticks % 5 == 0 {
                    self.rttMs = self.clock.rtt
                    self.hwLatencyMs = self.audio.outputLatencyMs
                    self.driftMs = self.audio.lastErrorMs
                    self.skewPpm = self.clock.skewPpm
                    self.clockLocked = self.clock.locked
                    self.udpActive = (ClockFilter.monotonicMs() - self.udpStats.lastPongMs) < 3500.0
                }
                if ticks % 10 == 0 {
                    self.nowPlaying.update(state: state, elapsedMs: self.elapsedMs)
                }
            }
        }
    }

    var playerStatusLabel: String {
        guard connected else { return "正在重连" }
        guard let state = roomState else { return "连接中" }
        if !playbackEnabled { return state.mode == "playing" ? "本机不播放 · 同步中" : "本机不播放" }
        if state.live { return udpActive ? "UDP 实时转播" : "实时转播" }
        if !trackProblem.isEmpty { return "加载失败" }
        if !loadingTrackId.isEmpty || state.mode == "loading" { return "正在缓冲" }
        if !audioUnlocked { return "等待声音" }
        if !clockLocked { return "正在对时" }
        if state.mode == "playing" { return "同步播放中" }
        return state.pos > 0 ? "已暂停" : "准备就绪"
    }
}

extension SyncClient {
    func command(_ type: String, extra: [String: Any] = [:]) {
        var payload = extra
        payload["type"] = type
        if !sendWs(payload) {
            showToast("正在重连，请稍后再试")
        }
    }

    func togglePlay() {
        if playbackEnabled && !audioUnlocked {
            recoverAudio()
            if !audioUnlocked { return }
        }
        guard let state = roomState else { return }
        if state.live {
            if state.canControl { sendMediaAction("toggle") }
            return
        }
        command(state.mode == "paused" ? "play" : "pause")
    }

    func play() { command("play") }
    func pause() { command("pause") }
    func nextTrack() { command("next") }
    func prevTrack() { command("prev") }
    func seek(ms: Double) { command("seek", extra: ["ms": ms]) }

    func cycleRepeat() {
        guard let state = roomState else { return }
        let next = state.repeatMode.next
        command("repeat", extra: ["value": next.rawValue])
        showToast(next.title)
    }

    func selectTrack(id: String, play: Bool = true) {
        command("select", extra: ["id": id, "play": play])
    }

    func removeTrack(id: String) {
        command("remove", extra: ["id": id])
    }

    func setRoomVolume(_ level: Int, muted: Bool? = nil, throttle: Bool = false) {
        let now = ClockFilter.monotonicMs()
        if throttle && (now - lastVolumeSendMs) < 40.0 { return }
        lastVolumeSendMs = now
        let clamped = max(0, min(100, level))
        let muteVal = muted ?? false
        command("volume", extra: ["value": clamped, "mute": muteVal])
    }

    func toggleMute() {
        let level = roomState?.level ?? roomLevel
        let nextMute = !(roomState?.muted ?? muted)
        command("volume", extra: ["value": level, "mute": nextMute])
    }

    func setDevicePlayback(id: String, enabled: Bool) {
        if enabled && id == welcome?.id && !audioUnlocked {
            recoverAudio()
        }
        command("playback", extra: ["id": id, "enabled": enabled])
    }

    func sendMediaAction(_ action: String) {
        command("media", extra: ["action": action])
        showToast("已发送媒体按键，响应取决于音源 App")
    }

    func dismissSuggestion() {
        command("dismiss")
    }

    func sendShareText(_ text: String) throws {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw RoomAPIError.message("请先粘贴链接") }
        guard trimmed.count <= 4096 else { throw RoomAPIError.message("分享内容过长，请只粘贴链接") }
        let hasURL = trimmed.range(of: #"https?://\S+"#, options: [.regularExpression, .caseInsensitive]) != nil
        guard hasURL else { throw RoomAPIError.message("请粘贴带链接的音乐分享文案") }
        guard sendWs(["type": "share", "text": trimmed]) else {
            throw RoomAPIError.message("连接已断开，请稍后重试")
        }
        showToast("点歌请求已发送")
    }
}

extension SyncClient {
    func addDirectURL(_ rawURL: String) async throws {
        let trimmed = rawURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw RoomAPIError.message("请先粘贴音频直链") }
        guard trimmed.count <= 4096 else { throw RoomAPIError.message("链接内容过长") }
        try await RoomAPI.addDirectURL(host: host, port: httpPort, key: key, directURL: trimmed)
        showToast("已加入播放队列")
    }

    func uploadFiles(_ urls: [URL]) async {
        guard !urls.isEmpty, connected, !uploading else { return }
        uploading = true
        uploadProgress = 0
        var errors: [String] = []
        let total = urls.count
        for (idx, url) in urls.enumerated() {
            uploadLabel = "\(idx + 1)/\(total) · \(url.lastPathComponent)"
            uploadProgress = 0
            do {
                try await RoomAPI.uploadFile(
                    host: host, port: httpPort, key: key, fileURL: url
                ) { [weak self] ratio in
                    Task { @MainActor [weak self] in
                        self?.uploadProgress = ratio
                    }
                }
            } catch {
                errors.append(error.localizedDescription)
            }
        }
        uploading = false
        uploadLabel = ""
        uploadProgress = 0
        if let first = errors.first {
            showToast("\(errors.count) 首未加入 · \(first)")
        } else {
            showToast("已添加 \(total) 首歌曲")
        }
    }

    func setDeviceName(_ newName: String) {
        let trimmed = String(newName.trimmingCharacters(in: .whitespacesAndNewlines).prefix(28))
        deviceName = trimmed.isEmpty ? UIDevice.current.name : trimmed
        UserDefaults.standard.set(deviceName, forKey: "sw.name")
        if connected { sendHello() }
    }

    func resetLocalTuning() {
        acousticOffsetMs = 0
        localTrim = 100
        jitterMs = 55
        showToast("已恢复本机默认调校")
    }

    func recoverAudio() {
        do {
            try audio.start()
            audioUnlocked = audio.isRunning
            if connected {
                sendHello()
                sendStatusNow()
                prepareTrackIfNeeded()
            }
        } catch {
            showToast("恢复声音失败：\(error.localizedDescription)")
        }
    }

    func showToast(_ message: String) {
        guard !message.isEmpty else { return }
        toastTimer?.invalidate()
        toastMessage = message
        toastTimer = Timer.scheduledTimer(withTimeInterval: 4.0, repeats: false) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.toastMessage = nil
            }
        }
    }

    func inviteURL(baseAddress: String) -> String {
        let k = welcome?.key ?? key
        return baseAddress + "#" + k
    }
}
