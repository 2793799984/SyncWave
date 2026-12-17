import SwiftUI

struct ContentView: View {
    @StateObject private var client = SyncClient()
    @State private var address = ""
    @State private var pin = ""
    @State private var showDetails = false
    @FocusState private var field: Field?
    private enum Field { case address, pin }
    private let coral = Color(red: 1, green: 0.57, blue: 0.44)
    private let mint = Color(red: 0.46, green: 0.88, blue: 0.72)
    private var raw: String { address.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var invited: Bool {
        guard let i = raw.firstIndex(of: "#") else { return false }
        return !["", "key="].contains(String(raw[raw.index(after: i)...]))
    }
    private var canJoin: Bool { !raw.isEmpty && (invited || pin.count == 6) }

    var body: some View {
        NavigationStack {
            ZStack {
                Color(red: 0.065, green: 0.072, blue: 0.092).ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 16) {
                        HStack(spacing: 10) {
                            Image(systemName: "waveform").bold().foregroundColor(.black)
                                .frame(width: 36, height: 36).background(coral, in: RoundedRectangle(cornerRadius: 11))
                            Text("SyncWave").font(.title2.bold())
                            Spacer()
                            Label(client.connected ? "已连接" : "未连接", systemImage: "circle.fill")
                                .font(.caption).foregroundColor(client.connected ? mint : .secondary)
                        }.padding(.vertical, 6)
                        receiver
                        mixer
                        diagnostics
                        ReleaseNotice()
                    }
                    .frame(maxWidth: 560)
                    .padding(18)
                    .frame(maxWidth: .infinity)
                }.scrollDismissesKeyboard(.interactively)
            }
            .toolbar {
                ToolbarItemGroup(placement: .keyboard) {
                    Spacer()
                    Button("完成") { field = nil }
                }
            }
        }.tint(coral)
    }

    private var receiver: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                Label(client.connected ? "房间音频" : "加入房间", systemImage: "hifispeaker.2.fill")
                    .font(.title2.bold())
                Spacer()
                Text("UDP").font(.caption.bold()).foregroundColor(coral)
                    .padding(.horizontal, 10).padding(.vertical, 5).background(coral.opacity(0.12), in: Capsule())
            }
            if client.connected {
                Image(systemName: "waveform.circle.fill")
                    .font(.system(size: 76)).foregroundColor(coral)
                    .padding(12).background(coral.opacity(0.08), in: Circle())
                    .frame(maxWidth: .infinity).accessibilityHidden(true)
                Text(client.statusText).font(.headline).frame(maxWidth: .infinity)
                    .multilineTextAlignment(.center)
                HStack {
                    metric("网络往返", client.rttMs)
                    metric("同步偏差", client.driftMs)
                    metric("目标延迟", client.roomDelayMs)
                }
                Button("断开连接") { client.disconnect() }
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 14))
            } else {
                Text("连接同一个 Wi-Fi，在建房手机点「邀请设备」。粘贴完整邀请链接，或输入地址和房间码。")
                    .font(.subheadline).foregroundColor(.secondary).fixedSize(horizontal: false, vertical: true)
                TextField("邀请链接或 IP 地址与端口", text: $address)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .keyboardType(.URL).focused($field, equals: .address)
                    .onSubmit { if invited { join() } else { field = .pin } }
                    .receiverField().privacySensitive()
                if !invited {
                    TextField("六位房间码", text: $pin).textContentType(.oneTimeCode)
                        .keyboardType(.numberPad).monospacedDigit().focused($field, equals: .pin)
                        .onChange(of: pin) { value in
                            pin = String(value.filter { $0.isASCII && $0.isNumber }.prefix(6))
                        }.receiverField().privacySensitive()
                }
                if client.statusText != "未连接" {
                    Text(client.statusText).font(.footnote).foregroundColor(coral)
                }
                Button(action: join) {
                    Label("加入并接收声音", systemImage: "headphones")
                        .font(.headline).foregroundColor(.black).frame(maxWidth: .infinity, minHeight: 52)
                        .background(coral, in: RoundedRectangle(cornerRadius: 15))
                }.disabled(!canJoin).opacity(canJoin ? 1 : 0.55)
                Text("本页用于实时转播。点歌或播放本地文件，请用相机扫描房间二维码，在 Safari 打开。")
                    .font(.footnote).foregroundColor(.secondary)
            }
        }.receiverCard(accent: coral)
    }

    private func join() {
        guard canJoin else { return }
        field = nil
        client.connect(rawAddress: raw, pin: pin)
    }

    private func metric(_ label: String, _ value: Double) -> some View {
        VStack(spacing: 6) {
            Text(label).font(.caption).foregroundColor(.secondary)
            Text(String(format: "%.1f ms", value)).monospacedDigit().font(.subheadline.bold())
                .lineLimit(1).minimumScaleFactor(0.65)
        }.frame(maxWidth: .infinity).padding(.vertical, 10)
    }

    private var mixer: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label("本机音量", systemImage: "speaker.wave.2.fill").font(.headline)
                Spacer()
                Text("\(Int(client.localTrim))%").monospacedDigit().foregroundColor(coral)
            }
            Slider(value: $client.localTrim, in: 0...100, step: 1).accessibilityLabel("本机音量比例")
            Divider()
            HStack {
                Text("出声时间微调").font(.headline)
                Spacer()
                Text(String(format: "%+.0f ms", client.acousticOffsetMs)).monospacedDigit().foregroundColor(coral)
            }
            HStack {
                Button { client.acousticOffsetMs = max(-250, client.acousticOffsetMs - 1) } label: {
                    Image(systemName: "minus").frame(width: 44, height: 44)
                }.accessibilityLabel("提前一毫秒")
                Slider(value: $client.acousticOffsetMs, in: -250...250, step: 1).accessibilityLabel("出声时间微调")
                Button { client.acousticOffsetMs = min(250, client.acousticOffsetMs + 1) } label: {
                    Image(systemName: "plus").frame(width: 44, height: 44)
                }.accessibilityLabel("推迟一毫秒")
            }
            HStack {
                Text("本机先响就调正值，后响就调负值。").foregroundColor(.secondary)
                Spacer()
                Button("归零") { client.acousticOffsetMs = 0 }.frame(minHeight: 44)
            }.font(.footnote)
        }.receiverCard()
    }

    private var diagnostics: some View {
        VStack(spacing: 16) {
            Toggle("弱网省流模式", isOn: $client.lowBandwidth)
            if client.connected {
                Divider()
                DisclosureGroup("更多同步数据", isExpanded: $showDetails) {
                    VStack(spacing: 10) {
                        LabeledContent("硬件延迟", value: String(format: "%.1f ms", client.hwLatencyMs))
                        LabeledContent("时钟频偏", value: String(format: "%.1f ppm", client.skewPpm))
                    }.font(.subheadline).monospacedDigit().padding(.top, 12)
                }
            }
        }.receiverCard()
    }
}

private struct ReleaseNotice: View {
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
                Text("SyncWave " + current).foregroundColor(.secondary)
                Spacer()
                Button(checking ? "正在检查…" : "检查更新") { Task { await check() } }
                    .disabled(checking)
            }
            if !message.isEmpty { Text(message).font(.footnote) }
            if available {
                Link("查看新版与安装说明", destination: URL(string: "https://github.com/2793799984/SyncWave/releases/latest")!)
            }
        }.receiverCard().task(id: automatic) {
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

private extension View {
    func receiverField() -> some View {
        padding(.horizontal, 14).frame(minHeight: 50)
            .background(.black.opacity(0.25), in: RoundedRectangle(cornerRadius: 14))
    }
    func receiverCard(accent: Color = .clear) -> some View {
        padding(20).frame(maxWidth: .infinity)
            .background(LinearGradient(colors: [accent.opacity(0.15), .clear], startPoint: .topLeading, endPoint: .bottom))
            .background(Color(red: 0.11, green: 0.12, blue: 0.15))
            .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).stroke(.white.opacity(0.07)))
    }
}
