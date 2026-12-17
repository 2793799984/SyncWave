import SwiftUI

struct PlayerCardView: View {
    @ObservedObject var client: SyncClient
    let onOpenSource: () -> Void
    let onScrollQueue: () -> Void

    @State private var isSeeking = false
    @State private var seekDraft = 0.0
    @State private var isDraggingVolume = false
    @State private var volumeDraft = 58.0

    private var state: RoomState? { client.roomState }
    private var isLive: Bool { state?.live == true }
    private var isPlaying: Bool { state?.mode == "playing" }
    private var isPending: Bool { state?.mode == "loading" || !client.loadingTrackId.isEmpty }
    private var artId: String { isLive ? "live" : (state?.track.id ?? "demo") }
    private var artBadge: String {
        if isLive { return "LIVE" }
        guard let state else { return "01" }
        let idx = state.queue.firstIndex(where: { $0.id == state.track.id }) ?? 0
        return String(format: "%02d", idx + 1)
    }

    var body: some View {
        VStack(spacing: 18) {
            topRow
            ZStack {
                RadialGradient(
                    colors: [CoverArtRenderer.glowColor(for: artId).opacity(0.45), .clear],
                    center: .center,
                    startRadius: 20,
                    endRadius: 155
                )
                .frame(height: 215)
                VinylArtView(
                    artId: artId,
                    badgeText: artBadge,
                    isPlaying: client.connected && client.audioUnlocked && (isLive || isPlaying),
                    size: 184
                )
            }
            .padding(.top, 2)

            VStack(spacing: 4) {
                Text(isLive ? "Android 实时转播" : (state?.track.displayName ?? "潮汐序曲"))
                    .font(.title2.bold())
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
                Text(isLive ? (client.welcome?.owner == true ? "本机播放 · 媒体采集" : "来自建房手机") : (state?.track.detailText ?? "SyncWave 原创试听"))
                    .font(.subheadline)
                    .foregroundColor(SWTheme.dim)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)

            if isLive {
                liveControls
            } else {
                timelineView
                transportControls
            }

            volumeRow

            if client.connected && !client.audioUnlocked {
                Button {
                    client.recoverAudio()
                } label: {
                    Label("点按恢复声音", systemImage: "speaker.wave.2.fill")
                        .font(.headline)
                        .foregroundColor(.black)
                        .frame(maxWidth: .infinity, minHeight: 46)
                        .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            }

            if !client.trackProblem.isEmpty {
                Button {
                    client.retryTrack()
                } label: {
                    Label("重新加载歌曲", systemImage: "arrow.clockwise")
                        .font(.headline)
                        .foregroundColor(.black)
                        .frame(maxWidth: .infinity, minHeight: 46)
                        .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            }
        }
        .swCard(accent: CoverArtRenderer.glowColor(for: artId))
        .onChange(of: state?.level ?? 58) { lvl in
            if !isDraggingVolume { volumeDraft = Double(lvl) }
        }
        .onAppear {
            volumeDraft = Double(state?.level ?? 58)
        }
    }
}

private extension PlayerCardView {
    var topRow: some View {
        HStack {
            HStack(spacing: 7) {
                Image(systemName: "waveform")
                    .font(.subheadline.weight(.semibold))
                Text(client.playerStatusLabel)
                    .font(.footnote.weight(.medium))
            }
            .foregroundColor(Color(red: 1.0, green: 0.75, blue: 0.67))

            Spacer()

            Button(action: onOpenSource) {
                HStack(spacing: 5) {
                    Image(systemName: "dot.radiowaves.left.and.right")
                        .font(.caption)
                    Text(isLive ? "转播中" : (state?.cast == true ? "投放已开" : "音源"))
                        .font(.footnote.weight(.medium))
                    Image(systemName: "chevron.down")
                        .font(.caption2)
                }
                .foregroundColor(.white.opacity(0.9))
                .padding(.horizontal, 12)
                .frame(height: 32)
                .background(.white.opacity(0.06), in: Capsule())
                .overlay(Capsule().stroke(.white.opacity(0.08)))
            }
        }
    }

    var liveControls: some View {
        VStack(spacing: 14) {
            HStack(spacing: 8) {
                Image(systemName: "antenna.radiowaves.left.and.right")
                    .foregroundColor(SWTheme.coral)
                Text(state?.liveStatus.isEmpty == false ? state!.liveStatus : "等待音源")
                    .font(.subheadline.weight(.medium))
                Spacer()
                Text(client.udpActive ? "UDP" : "WS")
                    .font(.caption2.bold())
                    .foregroundColor(client.udpActive ? SWTheme.mint : SWTheme.coral)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background((client.udpActive ? SWTheme.mint : SWTheme.coral).opacity(0.14), in: Capsule())
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .background(.black.opacity(0.24), in: RoundedRectangle(cornerRadius: 14, style: .continuous))

            if state?.canControl == true {
                HStack(spacing: 14) {
                    Button { client.sendMediaAction("prev") } label: {
                        Image(systemName: "backward.end.fill")
                            .frame(width: 44, height: 44)
                            .background(SWTheme.soft, in: Circle())
                    }
                    .accessibilityLabel("音源上一首")

                    Button { client.sendMediaAction("toggle") } label: {
                        Text("播放 / 暂停")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                    }

                    Button { client.sendMediaAction("next") } label: {
                        Image(systemName: "forward.end.fill")
                            .frame(width: 44, height: 44)
                            .background(SWTheme.soft, in: Circle())
                    }
                    .accessibilityLabel("音源下一首")
                }
                .foregroundColor(.white)
            }
        }
    }
}

private extension PlayerCardView {
    var timelineView: some View {
        let total = max(1.0, state?.track.ms ?? 32000.0)
        let shown = isSeeking ? seekDraft : min(total, client.elapsedMs)
        return VStack(spacing: 4) {
            Slider(
                value: Binding(
                    get: { shown },
                    set: { seekDraft = $0 }
                ),
                in: 0...total,
                onEditingChanged: { editing in
                    isSeeking = editing
                    if editing {
                        seekDraft = client.elapsedMs
                    } else {
                        client.seek(ms: seekDraft)
                    }
                }
            )
            .disabled((state?.track.ms ?? 0) <= 0 || !client.trackProblem.isEmpty)

            HStack {
                Text(formatClockText(shown))
                Spacer()
                Text((state?.track.ms ?? 0) > 0 ? formatClockText(total) : "–:––")
            }
            .font(.caption.monospacedDigit())
            .foregroundColor(SWTheme.dim)
        }
    }

    var transportControls: some View {
        let hasQueue = !(state?.queue.isEmpty ?? true)
        let repeatMode = state?.repeatMode ?? .list
        return HStack(spacing: 0) {
            Button { client.cycleRepeat() } label: {
                Image(systemName: repeatMode.systemImage)
                    .font(.system(size: 18, weight: .medium))
                    .foregroundColor(repeatMode == .stop ? SWTheme.dim : .white.opacity(0.85))
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(repeatMode.title)

            Spacer()

            Button { client.prevTrack() } label: {
                Image(systemName: "backward.end.fill")
                    .font(.system(size: 20))
                    .frame(width: 46, height: 46)
            }
            .disabled(!hasQueue)
            .opacity(hasQueue ? 1 : 0.35)
            .accessibilityLabel("上一首")

            Spacer()

            Button { client.togglePlay() } label: {
                Group {
                    if isPending {
                        ProgressView().tint(.black)
                    } else {
                        Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 24, weight: .bold))
                            .offset(x: isPlaying ? 0 : 1.5)
                    }
                }
                .foregroundColor(.black)
                .frame(width: 62, height: 62)
                .background(SWTheme.coral, in: Circle())
                .shadow(color: SWTheme.coral.opacity(0.32), radius: 12, y: 5)
            }
            .disabled(!client.connected || !client.trackProblem.isEmpty)
            .accessibilityLabel(isPlaying || isPending ? "暂停" : "播放")

            Spacer()

            Button { client.nextTrack() } label: {
                Image(systemName: "forward.end.fill")
                    .font(.system(size: 20))
                    .frame(width: 46, height: 46)
            }
            .disabled(!hasQueue)
            .opacity(hasQueue ? 1 : 0.35)
            .accessibilityLabel("下一首")

            Spacer()

            Button(action: onScrollQueue) {
                Image(systemName: "list.bullet")
                    .font(.system(size: 18, weight: .medium))
                    .foregroundColor(.white.opacity(0.85))
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel("播放队列")
        }
        .foregroundColor(.white)
        .padding(.vertical, 2)
    }

    var volumeRow: some View {
        let isMuted = state?.muted == true
        let shownLevel = isDraggingVolume ? Int(volumeDraft.rounded()) : (state?.level ?? 58)
        let labelText = (isLive && state?.linkVolume != true) ? "接收端音量" : "同步音量"
        return HStack(spacing: 10) {
            Button { client.toggleMute() } label: {
                Image(systemName: (isMuted || shownLevel == 0) ? "speaker.slash.fill" : "speaker.wave.2.fill")
                    .font(.system(size: 16))
                    .foregroundColor(isMuted ? SWTheme.coral : .white.opacity(0.85))
                    .frame(width: 34, height: 34)
            }
            .accessibilityLabel(isMuted ? "取消静音" : "静音")

            Text(labelText)
                .font(.caption)
                .foregroundColor(SWTheme.dim)
                .lineLimit(1)

            Slider(
                value: Binding(
                    get: { isDraggingVolume ? volumeDraft : Double(state?.level ?? 58) },
                    set: { val in
                        volumeDraft = val
                        if isDraggingVolume {
                            client.setRoomVolume(Int(val.rounded()), throttle: true)
                        }
                    }
                ),
                in: 0...100,
                step: 1,
                onEditingChanged: { editing in
                    isDraggingVolume = editing
                    if editing {
                        volumeDraft = Double(state?.level ?? 58)
                    } else {
                        client.setRoomVolume(Int(volumeDraft.rounded()), throttle: false)
                    }
                }
            )

            Text(isMuted ? "静音" : "\(shownLevel)%")
                .font(.caption.monospacedDigit())
                .foregroundColor(.white.opacity(0.88))
                .frame(width: 38, alignment: .trailing)
        }
        .padding(.top, 2)
    }
}
