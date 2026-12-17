import SwiftUI

struct SourceSheet: View {
    @ObservedObject var client: SyncClient
    let onPickFiles: () -> Void
    @Environment(\.dismiss) private var dismiss

    private var state: RoomState? { client.roomState }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    optionRow(
                        icon: "music.note",
                        title: "同步播放",
                        detail: "导入本地音乐或音频直链，各设备预先解码缓冲，按同一时间线播放。适合追求低时差。"
                    )
                    Button {
                        dismiss()
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) { onPickFiles() }
                    } label: {
                        Label("选择本机歌曲", systemImage: "plus")
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity, minHeight: 46)
                            .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                    }

                    Divider().overlay(SWTheme.line)

                    optionRow(
                        icon: "airplayaudio",
                        title: state?.cast == true ? "DLNA 投放（已开启）" : "DLNA 投放",
                        detail: state?.cast == true
                            ? "请在已加入房间的手机上，用支持 DLNA 的音乐 App 选择 SyncWave 投放。"
                            : "请先在建房设备的「音源」中开启。支持 DLNA 的 App 可选择 SyncWave 投放。"
                    )

                    Divider().overlay(SWTheme.line)

                    optionRow(
                        icon: "antenna.radiowaves.left.and.right",
                        title: state?.live == true ? "Android 实时转播（进行中）" : "Android 实时转播",
                        detail: client.welcome?.android == true
                            ? "在建房手机开启转播并播放允许采集的歌曲，本机将自动通过原生低延迟 UDP（或 WebSocket 备用通道）同步接收，支持后台与锁屏持续播放。"
                            : "实时转播需要 Android 手机建房。当前 iOS 客户端已就绪，建房端开启转播后会自动切换接收。"
                    )

                    HStack {
                        Text("当前实时通道")
                            .font(.caption)
                            .foregroundColor(SWTheme.dim)
                        Spacer()
                        Text(client.udpActive ? "原生 UDP 低延迟" : "WebSocket 通道")
                            .font(.caption.bold())
                            .foregroundColor(client.udpActive ? SWTheme.mint : SWTheme.coral)
                    }
                    .padding(12)
                    .background(.white.opacity(0.05), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .padding(20)
            }
            .background(SWTheme.bg.ignoresSafeArea())
            .navigationTitle("音源与转播")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
        .tint(SWTheme.coral)
    }

    private func optionRow(icon: String, title: String, detail: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: icon)
                .font(.system(size: 16))
                .foregroundColor(SWTheme.coral)
                .frame(width: 36, height: 36)
                .background(SWTheme.coral.opacity(0.12), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.subheadline.weight(.semibold))
                Text(detail).font(.caption).foregroundColor(SWTheme.dim)
            }
        }
    }
}

struct HelpSheet: View {
    @ObservedObject var client: SyncClient
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    helpSection(
                        "与网页端对齐，支持后台同步播放",
                        "本客户端支持同步播放房间队列歌曲（MP3/M4A/WAV/FLAC/AIFF）、上传本机音频、分享点歌、音频直链、锁屏与控制中心播控，以及 Android 实时转播的原生 UDP 低延迟接收。"
                    )
                    helpSection(
                        "从网易云、QQ 音乐或汽水音乐选歌",
                        "点「分享点歌」粘贴歌曲链接发送到房间；建房端可直接解析网易云和汽水歌单，或开启实时转播后在原 App 播放。若原 App 支持 DLNA，也可在建房端开启 DLNA 投放。"
                    )
                    helpSection(
                        "减少延迟和回声",
                        "优先使用「添加歌曲」或音频直链，使用稳定的家庭 Wi-Fi 与内置扬声器。在「调校」中点「播放校准音」，本机先响调正值，后响调负值。同步音量调节房间播放器增益，本机音量比例可平衡不同设备响度。"
                    )
                    helpSection(
                        "连接与隐私",
                        "仅在可信局域网使用，避免访客网络和 AP 隔离。请勿向公网转发端口或公开房间二维码和房间码。"
                    )

                    ReleaseNotice()

                    Button(role: .destructive) {
                        dismiss()
                        client.disconnect(forget: true)
                    } label: {
                        Text("退出房间")
                            .font(.headline)
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .background(Color.red.opacity(0.75), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                    .padding(.top, 4)
                }
                .padding(20)
            }
            .background(SWTheme.bg.ignoresSafeArea())
            .navigationTitle("使用帮助")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
        .tint(SWTheme.coral)
    }

    private func helpSection(_ title: String, _ body: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.subheadline.weight(.semibold))
            Text(body).font(.footnote).foregroundColor(SWTheme.dim).fixedSize(horizontal: false, vertical: true)
        }
    }
}

struct ReleaseNotice: View {
    private struct Release: Decodable {
        struct Asset: Decodable { let name: String }
        let tag_name: String
        let assets: [Asset]
    }
    @AppStorage("checkReleases") private var automatic = true
    @State private var checking = false
    @State private var message = ""
    @State private var available = false
    private let current = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0"

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Toggle("自动检查更新", isOn: $automatic)
            HStack {
                Text("SyncWave " + current).foregroundColor(SWTheme.dim)
                Spacer()
                Button(checking ? "正在检查…" : "检查更新") { Task { await check() } }
                    .disabled(checking)
            }
            if !message.isEmpty { Text(message).font(.footnote) }
            if available {
                Link("查看新版与安装说明", destination: URL(string: "https://github.com/2793799984/SyncWave/releases/latest")!)
            }
        }
        .swCard()
        .task(id: automatic) {
            if automatic { await check() }
        }
    }

    @MainActor private func check() async {
        guard !checking else { return }
        checking = true
        defer { checking = false }
        do {
            let url = URL(string: "https://api.github.com/repos/2793799984/SyncWave/releases/latest")!
            let (data, response) = try await URLSession.shared.data(from: url)
            guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            if http.statusCode == 404 { available = false; message = "暂无公开发布版"; return }
            guard http.statusCode == 200 else { throw URLError(.badServerResponse) }
            let release = try JSONDecoder().decode(Release.self, from: data)
            guard release.tag_name.range(of: #"^v[0-9]+\.[0-9]+\.[0-9]+$"#, options: .regularExpression) != nil,
                  release.assets.contains(where: { $0.name.lowercased().hasSuffix(".ipa") }) else {
                available = false
                message = "本次发布未提供 iOS 安装包"
                return
            }
            available = String(release.tag_name.dropFirst()).compare(current, options: .numeric) == .orderedDescending
            message = available ? "发现新版 " + release.tag_name + "，请使用签名后的安装包更新。" : "已是最新版本"
        } catch {
            if !Task.isCancelled { message = "检查失败，请稍后重试" }
        }
    }
}
