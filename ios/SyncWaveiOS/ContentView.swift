import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct ContentView: View {
    @StateObject private var client = SyncClient()
    @Environment(\.scenePhase) private var scenePhase

    @State private var address = ""
    @State private var pin = ""
    @State private var activeSheet: ActiveSheet?
    @State private var showFilePicker = false
    @State private var showMiniBar = false
    @FocusState private var field: Field?

    private enum Field { case address, pin }

    private var raw: String { address.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var invited: Bool {
        guard let i = raw.firstIndex(of: "#") else { return false }
        let frag = String(raw[raw.index(after: i)...])
        return !frag.isEmpty && frag != "key="
    }
    private var canJoin: Bool { !raw.isEmpty && (invited || pin.count == 6) }
    private var inRoom: Bool {
        if case .lost = client.phase { return false }
        return client.connected || client.roomState != nil
    }

    private var allowedAudioTypes: [UTType] {
        var types: [UTType] = [.audio, .mp3, .wav, .mpeg4Audio, .aiff]
        if let flac = UTType(filenameExtension: "flac") { types.append(flac) }
        if let ogg = UTType(filenameExtension: "ogg") { types.append(ogg) }
        return types
    }

    var body: some View {
        ZStack {
            SWTheme.bg.ignoresSafeArea()
            if inRoom {
                roomView
            } else {
                gateView
            }

            if let toast = client.toastMessage {
                VStack {
                    Spacer()
                    Text(toast)
                        .font(.footnote.weight(.medium))
                        .foregroundColor(.white)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(Color(red: 0.16, green: 0.17, blue: 0.21), in: Capsule())
                        .overlay(Capsule().stroke(.white.opacity(0.12)))
                        .shadow(color: .black.opacity(0.4), radius: 12, y: 6)
                        .padding(.horizontal, 24)
                        .padding(.bottom, showMiniBar && inRoom ? 82 : 24)
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .allowsHitTesting(false)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: client.toastMessage)
        .tint(SWTheme.coral)
        .onChange(of: scenePhase) { newPhase in
            if newPhase == .active { client.handleForeground() }
        }
        .sheet(item: $activeSheet) { sheet in
            sheetContent(sheet)
        }
        .fileImporter(
            isPresented: $showFilePicker,
            allowedContentTypes: allowedAudioTypes,
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                Task { await client.uploadFiles(urls) }
            case .failure(let err):
                client.showToast("选择文件失败：\(err.localizedDescription)")
            }
        }
    }
}

private extension ContentView {
    @ViewBuilder
    func sheetContent(_ sheet: ActiveSheet) -> some View {
        switch sheet {
        case .invite:
            InviteSheet(client: client)
        case .adjust:
            AdjustSheet(client: client)
        case .share:
            ShareSheet(client: client) { activeSheet = .source }
        case .source:
            SourceSheet(client: client) { showFilePicker = true }
        case .help:
            HelpSheet(client: client)
        case .scanner:
            QRScannerSheet { scanned in
                address = scanned
                pin = ""
                client.connect(rawAddress: scanned, pin: "")
            }
        }
    }

    var gateView: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    HStack(spacing: 10) {
                        Image(systemName: "waveform").bold().foregroundColor(.black)
                            .frame(width: 36, height: 36)
                            .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                        Text("SyncWave").font(.title2.bold())
                        Spacer()
                        Label("未连接", systemImage: "circle.fill")
                            .font(.caption)
                            .foregroundColor(SWTheme.dim)
                    }
                    .padding(.vertical, 6)

                    if case .lost(let msg) = client.phase {
                        lostCard(msg)
                    } else {
                        joinCard
                    }

                    ReleaseNotice()
                }
                .frame(maxWidth: 540)
                .padding(18)
                .frame(maxWidth: .infinity)
            }
            .background(SWTheme.bg.ignoresSafeArea())
            .scrollDismissesKeyboard(.interactively)
            .toolbar(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItemGroup(placement: .keyboard) {
                    Spacer()
                    Button("完成") { field = nil }
                }
            }
        }
    }

    func lostCard(_ message: String) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Label("房间连接中断", systemImage: "wifi.exclamationmark")
                .font(.title3.bold())
            Text(message)
                .font(.subheadline)
                .foregroundColor(SWTheme.dim)
            Button {
                client.retryCurrentConnection()
            } label: {
                Text("重新连接")
                    .font(.headline)
                    .foregroundColor(.black)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            Button {
                client.disconnect(forget: true)
            } label: {
                Text("使用房间码或扫码重新加入")
                    .font(.subheadline.weight(.medium))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
        }
        .swCard(accent: SWTheme.coral)
    }
}

private extension ContentView {
    var joinCard: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Label("加入房间", systemImage: "hifispeaker.2.fill")
                    .font(.title2.bold())
                Spacer()
                Text("局域网同步")
                    .font(.caption.bold())
                    .foregroundColor(SWTheme.coral)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(SWTheme.coral.opacity(0.12), in: Capsule())
            }

            Text("连接同一个 Wi-Fi，在建房设备点「邀请设备」，扫码或输入地址与房间码加入。支持队列播放、点歌传歌、锁屏播控及 UDP 实时转播。")
                .font(.subheadline)
                .foregroundColor(SWTheme.dim)
                .fixedSize(horizontal: false, vertical: true)

            Button {
                field = nil
                activeSheet = .scanner
            } label: {
                Label("扫码加入房间", systemImage: "qrcode.viewfinder")
                    .font(.headline)
                    .foregroundColor(.black)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
            }

            if let saved = client.savedRoom {
                Button {
                    field = nil
                    client.reconnectSaved()
                } label: {
                    HStack {
                        Image(systemName: "arrow.clockwise.circle.fill")
                            .foregroundColor(SWTheme.mint)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("重连上次房间").font(.subheadline.weight(.semibold))
                            Text(saved.displayAddress).font(.caption).foregroundColor(SWTheme.dim)
                        }
                        Spacer()
                        Image(systemName: "chevron.right").font(.caption).foregroundColor(SWTheme.dim)
                    }
                    .foregroundColor(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            }

            Divider().overlay(SWTheme.line)

            HStack(spacing: 8) {
                TextField("邀请链接或 IP 地址与端口", text: $address)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                    .focused($field, equals: .address)
                    .onSubmit { if invited { join() } else { field = .pin } }
                    .privacySensitive()
                Button {
                    if let pasted = UIPasteboard.general.string {
                        address = pasted.trimmingCharacters(in: .whitespacesAndNewlines)
                    }
                } label: {
                    Text("粘贴").font(.caption.weight(.semibold)).foregroundColor(SWTheme.coral)
                }
            }
            .swField()

            if !invited {
                TextField("六位房间码", text: $pin)
                    .textContentType(.oneTimeCode)
                    .keyboardType(.numberPad)
                    .monospacedDigit()
                    .focused($field, equals: .pin)
                    .onChange(of: pin) { value in
                        pin = String(value.filter { $0.isASCII && $0.isNumber }.prefix(6))
                    }
                    .swField()
                    .privacySensitive()
            }

            if client.phase == .connecting {
                HStack(spacing: 8) {
                    ProgressView().tint(SWTheme.coral)
                    Text(client.statusText).font(.footnote).foregroundColor(SWTheme.coral)
                }
            } else if client.statusText != "未连接" {
                Text(client.statusText).font(.footnote).foregroundColor(SWTheme.coral)
            }

            Button(action: join) {
                Label("加入并开启声音", systemImage: "headphones")
                    .font(.headline)
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            .disabled(!canJoin || client.phase == .connecting)
            .opacity(canJoin ? 1 : 0.45)
        }
        .swCard(accent: SWTheme.coral)
    }

    func join() {
        guard canJoin else { return }
        field = nil
        client.connect(rawAddress: raw, pin: pin)
    }
}

private struct PlayerBottomKey: PreferenceKey {
    static var defaultValue: CGFloat = 400
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = nextValue()
    }
}

private extension ContentView {
    var roomView: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(spacing: 16) {
                    roomTopBar {
                        withAnimation { proxy.scrollTo("devices", anchor: .top) }
                    }
                    .id("top")

                    PlayerCardView(
                        client: client,
                        onOpenSource: { activeSheet = .source },
                        onScrollQueue: { withAnimation { proxy.scrollTo("queue", anchor: .top) } }
                    )
                    .background(
                        GeometryReader { geo in
                            Color.clear.preference(key: PlayerBottomKey.self, value: geo.frame(in: .named("roomScroll")).maxY)
                        }
                    )

                    DevicesCardView(
                        client: client,
                        onAdjust: { activeSheet = .adjust },
                        onInvite: { activeSheet = .invite }
                    )
                    .id("devices")

                    QueueCardView(
                        client: client,
                        onShare: { activeSheet = .share },
                        onPickFiles: { showFilePicker = true },
                        onOpenSource: { activeSheet = .source },
                        onAdjust: { activeSheet = .adjust },
                        onScrollTop: { withAnimation { proxy.scrollTo("top", anchor: .top) } }
                    )
                    .id("queue")

                    HStack {
                        Text("同一 Wi-Fi · 原生后台同步")
                            .font(.caption)
                            .foregroundColor(SWTheme.dim)
                        Spacer()
                        Button {
                            activeSheet = .help
                        } label: {
                            Label("使用帮助", systemImage: "info.circle")
                                .font(.caption.weight(.medium))
                                .foregroundColor(SWTheme.dim)
                        }
                    }
                    .padding(.horizontal, 6)
                    .padding(.vertical, 6)
                }
                .frame(maxWidth: 620)
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 24)
                .frame(maxWidth: .infinity)
            }
            .coordinateSpace(name: "roomScroll")
            .onPreferenceChange(PlayerBottomKey.self) { maxY in
                let shouldShow = maxY < 100
                if shouldShow != showMiniBar {
                    withAnimation(.easeInOut(duration: 0.2)) { showMiniBar = shouldShow }
                }
            }
            .safeAreaInset(edge: .bottom) {
                if showMiniBar {
                    miniPlayerBar {
                        withAnimation { proxy.scrollTo("top", anchor: .top) }
                    }
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
            }
        }
    }

    func roomTopBar(onDevicesTap: @escaping () -> Void) -> some View {
        let count = client.roomState?.devices.count ?? 0
        return HStack(spacing: 10) {
            Image(systemName: "waveform").bold().foregroundColor(.black)
                .frame(width: 34, height: 34)
                .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            Text("SyncWave").font(.title3.bold())
            Spacer()
            Button(action: onDevicesTap) {
                HStack(spacing: 6) {
                    Circle()
                        .fill(client.connected ? SWTheme.mint : SWTheme.coral)
                        .frame(width: 7, height: 7)
                    Text(client.connected ? "\(count) 台在线" : "重连中")
                        .font(.caption.weight(.medium))
                        .foregroundColor(.white.opacity(0.88))
                }
                .padding(.horizontal, 10)
                .frame(height: 34)
                .background(.white.opacity(0.06), in: Capsule())
            }
            Button {
                activeSheet = .invite
            } label: {
                Label("邀请", systemImage: "qrcode")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(Color(red: 0.1, green: 0.11, blue: 0.13))
                    .padding(.horizontal, 12)
                    .frame(height: 34)
                    .background(Color(red: 0.96, green: 0.96, blue: 0.95), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
            }
        }
        .padding(.vertical, 4)
    }

    func miniPlayerBar(onTop: @escaping () -> Void) -> some View {
        let state = client.roomState
        let isLive = state?.live == true
        let isPlaying = state?.mode == "playing"
        let artId = isLive ? "live" : (state?.track.id ?? "demo")
        let title = isLive ? "Android 实时转播" : (state?.track.displayName ?? "潮汐序曲")

        return HStack(spacing: 10) {
            Button(action: onTop) {
                HStack(spacing: 10) {
                    Image(uiImage: CoverArtRenderer.image(for: artId, size: 120))
                        .resizable()
                        .frame(width: 40, height: 40)
                        .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title).font(.subheadline.weight(.semibold)).lineLimit(1)
                        Text(client.playerStatusLabel).font(.caption2).foregroundColor(SWTheme.dim).lineLimit(1)
                    }
                    Spacer(minLength: 4)
                }
                .foregroundColor(.white)
            }

            if !isLive || state?.canControl == true {
                Button { client.togglePlay() } label: {
                    Image(systemName: isLive ? "headphones" : (isPlaying ? "pause.fill" : "play.fill"))
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(.black)
                        .frame(width: 36, height: 36)
                        .background(SWTheme.coral, in: Circle())
                }
            }

            Button { activeSheet = .share } label: {
                Image(systemName: "link")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(.white)
                    .frame(width: 36, height: 36)
                    .background(SWTheme.soft, in: Circle())
            }

            Button { activeSheet = .adjust } label: {
                Image(systemName: "slider.horizontal.3")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(.white)
                    .frame(width: 36, height: 36)
                    .background(SWTheme.soft, in: Circle())
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
        .background(Color(red: 0.13, green: 0.14, blue: 0.18).opacity(0.96), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(.white.opacity(0.10)))
        .shadow(color: .black.opacity(0.45), radius: 14, y: 6)
        .padding(.horizontal, 14)
        .padding(.bottom, 6)
    }
}
