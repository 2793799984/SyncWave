import SwiftUI

struct DevicesCardView: View {
    @ObservedObject var client: SyncClient
    let onAdjust: () -> Void
    let onInvite: () -> Void

    private var state: RoomState? { client.roomState }
    private var devices: [DeviceInfo] { state?.devices ?? [] }
    private var selfId: String { client.welcome?.id ?? "" }
    private var isLive: Bool { state?.live == true }
    private var isPlaying: Bool { state?.mode == "playing" }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                HStack(spacing: 8) {
                    Text("播放设备")
                        .font(.headline)
                    Text("\(devices.count)")
                        .font(.caption.bold().monospacedDigit())
                        .foregroundColor(SWTheme.dim)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 2)
                        .background(.white.opacity(0.06), in: Capsule())
                }
                Spacer()
                Button(action: onAdjust) {
                    Label("调校", systemImage: "slider.horizontal.3")
                        .font(.subheadline.weight(.medium))
                        .foregroundColor(SWTheme.coral)
                }
            }

            VStack(spacing: 10) {
                ForEach(devices) { device in
                    deviceRow(device)
                }
            }

            if devices.count <= 1 {
                Button(action: onInvite) {
                    HStack(spacing: 10) {
                        Image(systemName: "qrcode")
                            .foregroundColor(SWTheme.coral)
                        Text("扫码添加另一台设备")
                            .font(.subheadline.weight(.medium))
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption)
                            .foregroundColor(SWTheme.dim)
                    }
                    .foregroundColor(.white)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 44)
                    .background(.white.opacity(0.05), in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                }
            }
        }
        .swCard()
    }

    private func deviceRow(_ device: DeviceInfo) -> some View {
        let isLocal = device.id == selfId
        let canToggle = !(isLive && device.owner)
        let active = device.playback && device.unlocked && (isLive || device.ready)
        let tagText: String = {
            if !device.playback { return "不播放" }
            if !device.unlocked { return "未启用" }
            if isLive { return device.owner ? "音源" : (device.udp ? "UDP同步" : "接收中") }
            if !device.error.isEmpty { return "解码失败" }
            if !device.ready { return "缓冲中" }
            return isPlaying ? "播放中" : "已就绪"
        }()
        let meta = [
            isLocal ? "本机" : nil,
            device.owner ? "房主" : nil,
            device.udp ? "UDP 原生" : nil,
            device.rtt > 0 ? "\(Int(device.rtt.rounded())) ms 往返" : nil
        ].compactMap { $0 }.joined(separator: " · ")

        return HStack(spacing: 12) {
            Image(systemName: device.isDesktop ? "desktopcomputer" : "iphone")
                .font(.system(size: 16))
                .foregroundColor(isLocal ? SWTheme.coral : .white.opacity(0.8))
                .frame(width: 36, height: 36)
                .background((isLocal ? SWTheme.coral : Color.white).opacity(0.09), in: RoundedRectangle(cornerRadius: 11, style: .continuous))

            VStack(alignment: .leading, spacing: 2) {
                Text(device.name)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                Text(meta.isEmpty ? "局域网设备" : meta)
                    .font(.caption)
                    .foregroundColor(SWTheme.dim)
                    .lineLimit(1)
            }
            Spacer(minLength: 8)
            Text(tagText)
                .font(.caption2.weight(.semibold))
                .foregroundColor(!device.playback ? SWTheme.dim : (active ? SWTheme.mint : SWTheme.coral))
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .background((!device.playback ? Color.white : (active ? SWTheme.mint : SWTheme.coral)).opacity(0.13), in: Capsule())
            if canToggle {
                Button {
                    client.setDevicePlayback(id: device.id, enabled: !device.playback)
                } label: {
                    Image(systemName: device.playback ? "speaker.wave.2.fill" : "speaker.slash.fill")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(device.playback ? .white.opacity(0.8) : SWTheme.dim)
                        .frame(width: 32, height: 32)
                        .background(.white.opacity(device.playback ? 0.06 : 0.1), in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel((device.playback ? "关闭 " : "开启 ") + device.name + " 播放")
            }
        }
        .opacity(device.playback ? 1.0 : 0.72)
        .padding(.vertical, 4)
    }
}

struct QueueCardView: View {
    @ObservedObject var client: SyncClient
    let onShare: () -> Void
    let onPickFiles: () -> Void
    let onOpenSource: () -> Void
    let onAdjust: () -> Void
    let onScrollTop: () -> Void

    @Environment(\.openURL) private var openURL
    @State private var pendingRemove: TrackInfo?

    private var state: RoomState? { client.roomState }
    private var queue: [TrackInfo] { state?.queue ?? [] }
    private var isLive: Bool { state?.live == true }
    private var suggestion: SuggestionInfo? { state?.suggestion }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                HStack(spacing: 8) {
                    Text("播放队列")
                        .font(.headline)
                    Text("\(queue.count)")
                        .font(.caption.bold().monospacedDigit())
                        .foregroundColor(SWTheme.dim)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 2)
                        .background(.white.opacity(0.06), in: Capsule())
                }
                Spacer()
                if !queue.isEmpty || suggestion != nil {
                    Button {
                        client.selectTrack(id: "demo", play: true)
                        onScrollTop()
                    } label: {
                        Label("试听", systemImage: "headphones")
                            .font(.subheadline.weight(.medium))
                            .foregroundColor(.white.opacity(0.85))
                    }
                    .disabled(isLive)
                } else {
                    Text("从这里开始")
                        .font(.caption)
                        .foregroundColor(SWTheme.dim)
                }
            }

            HStack(spacing: 10) {
                Button(action: onShare) {
                    Label("分享点歌", systemImage: "link")
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(.black)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                }
                Button(action: onPickFiles) {
                    Label("添加歌曲", systemImage: "plus")
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                }
                .disabled(client.uploading)
            }

            if client.uploading {
                VStack(alignment: .leading, spacing: 6) {
                    ProgressView(value: client.uploadProgress)
                        .tint(SWTheme.coral)
                    Text(client.uploadLabel)
                        .font(.caption)
                        .foregroundColor(SWTheme.dim)
                        .lineLimit(1)
                }
                .padding(12)
                .background(.black.opacity(0.24), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }

            if let suggestion {
                suggestionCard(suggestion)
            }

            if !queue.isEmpty {
                queueList
            } else if suggestion == nil {
                emptyShortcuts
            }
        }
        .swCard()
        .alert("移除歌曲", isPresented: Binding(
            get: { pendingRemove != nil },
            set: { if !$0 { pendingRemove = nil } }
        )) {
            Button("取消", role: .cancel) { pendingRemove = nil }
            Button("移除", role: .destructive) {
                if let t = pendingRemove { client.removeTrack(id: t.id) }
                pendingRemove = nil
            }
        } message: {
            Text("从本次房间移除「\(pendingRemove?.displayName ?? "")」？原文件会保留。")
        }
    }
}

private extension QueueCardView {
    func suggestionCard(_ item: SuggestionInfo) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("\(item.provider) · 点歌请求")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(SWTheme.coral)
                Spacer()
                Button {
                    client.dismissSuggestion()
                } label: {
                    Image(systemName: "xmark")
                        .font(.caption.bold())
                        .foregroundColor(SWTheme.dim)
                        .frame(width: 28, height: 28)
                }
                .accessibilityLabel("收起点歌请求")
            }
            Text(item.label)
                .font(.subheadline.weight(.semibold))
                .fixedSize(horizontal: false, vertical: true)
            Text(client.welcome?.android == true
                 ? "请在建房手机开启转播并打开原 App，或解析点歌。分享页面本身不含音频。"
                 : "请在建房端处理点歌请求，也可以使用 DLNA 投放。")
                .font(.caption)
                .foregroundColor(SWTheme.dim)
            if let url = URL(string: item.url) {
                Button {
                    openURL(url)
                } label: {
                    Label("打开原 App", systemImage: "arrow.up.right.square")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(.black)
                        .padding(.horizontal, 14)
                        .frame(height: 34)
                        .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
            }
        }
        .padding(14)
        .background(.white.opacity(0.05), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 15, style: .continuous).stroke(SWTheme.coral.opacity(0.28)))
    }

    var queueList: some View {
        VStack(spacing: 4) {
            ForEach(Array(queue.enumerated()), id: \.element.id) { index, track in
                let selected = track.id == state?.track.id && !isLive
                HStack(spacing: 10) {
                    Button {
                        client.selectTrack(id: track.id, play: true)
                    } label: {
                        HStack(spacing: 12) {
                            Group {
                                if selected {
                                    Image(systemName: "waveform")
                                        .foregroundColor(SWTheme.coral)
                                } else {
                                    Text(String(format: "%02d", index + 1))
                                        .font(.caption.monospacedDigit())
                                        .foregroundColor(SWTheme.dim)
                                }
                            }
                            .frame(width: 26)

                            VStack(alignment: .leading, spacing: 2) {
                                Text(track.displayName)
                                    .font(.subheadline.weight(selected ? .semibold : .medium))
                                    .foregroundColor(selected ? SWTheme.coral : .white)
                                    .lineLimit(1)
                                Text(track.detailText)
                                    .font(.caption)
                                    .foregroundColor(SWTheme.dim)
                                    .lineLimit(1)
                            }
                            Spacer(minLength: 4)
                        }
                        .contentShape(Rectangle())
                    }
                    .disabled(isLive)

                    Button {
                        pendingRemove = track
                    } label: {
                        Image(systemName: "xmark")
                            .font(.caption)
                            .foregroundColor(SWTheme.dim)
                            .frame(width: 34, height: 34)
                    }
                    .accessibilityLabel("移除 \(track.displayName)")
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .background(selected ? SWTheme.coral.opacity(0.10) : Color.clear,
                            in: RoundedRectangle(cornerRadius: 13, style: .continuous))
            }
        }
    }

    var emptyShortcuts: some View {
        VStack(spacing: 10) {
            if !isLive {
                Button {
                    client.selectTrack(id: "demo", play: true)
                    onScrollTop()
                } label: {
                    HStack(spacing: 12) {
                        Image(uiImage: CoverArtRenderer.image(for: "demo", size: 120))
                            .resizable()
                            .frame(width: 44, height: 44)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        VStack(alignment: .leading, spacing: 2) {
                            Text("潮汐序曲").font(.subheadline.weight(.semibold))
                            Text("原创试听 · 32 秒").font(.caption).foregroundColor(SWTheme.dim)
                        }
                        Spacer()
                        Image(systemName: "play.fill").font(.caption).foregroundColor(SWTheme.coral)
                    }
                    .foregroundColor(.white)
                    .padding(10)
                    .background(.white.opacity(0.04), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            }

            shortcutRow(icon: "airplayaudio", title: "从音乐 App 投放", subtitle: "查看 DLNA 与实时转播", action: onOpenSource)
            shortcutRow(icon: "waveform.path.ecg", title: "检查设备同步", subtitle: "播放校准音，微调本机出声时间", action: onAdjust)
        }
    }

    func shortcutRow(icon: String, title: String, subtitle: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.system(size: 16))
                    .foregroundColor(SWTheme.coral)
                    .frame(width: 44, height: 44)
                    .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.subheadline.weight(.semibold))
                    Text(subtitle).font(.caption).foregroundColor(SWTheme.dim)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption).foregroundColor(SWTheme.dim)
            }
            .foregroundColor(.white)
            .padding(10)
            .background(.white.opacity(0.04), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
    }
}
