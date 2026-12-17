import SwiftUI
import UIKit

struct InviteSheet: View {
    @ObservedObject var client: SyncClient
    @Environment(\.dismiss) private var dismiss
    @State private var selectedURL = ""

    private var urls: [String] { client.welcome?.urls ?? [] }
    private var currentURL: String {
        if !selectedURL.isEmpty, urls.contains(selectedURL) { return selectedURL }
        return urls.first ?? ""
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    Text("两台设备连同一个 Wi-Fi，用系统相机或 SyncWave 扫码加入。")
                        .font(.subheadline)
                        .foregroundColor(SWTheme.dim)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    if !currentURL.isEmpty {
                        let invite = client.inviteURL(baseAddress: currentURL)
                        QRCodeView(text: invite)
                            .frame(maxWidth: 250)

                        if urls.count > 1 {
                            Picker("局域网地址", selection: $selectedURL) {
                                ForEach(urls, id: \.self) { url in
                                    Text(url).tag(url)
                                }
                            }
                            .pickerStyle(.menu)
                            .frame(maxWidth: .infinity)
                            .swField()
                        } else {
                            Text(currentURL)
                                .font(.footnote.monospaced())
                                .foregroundColor(.white.opacity(0.9))
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .swField()
                        }

                        if let pin = client.welcome?.pin, !pin.isEmpty {
                            HStack {
                                Text("房间码").foregroundColor(SWTheme.dim)
                                Spacer()
                                Text(pin)
                                    .font(.title3.bold().monospacedDigit())
                                    .tracking(3)
                                    .foregroundColor(SWTheme.coral)
                            }
                            .padding(.horizontal, 14)
                            .frame(minHeight: 48)
                            .background(.white.opacity(0.05), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }

                        Button {
                            UIPasteboard.general.string = invite
                            client.showToast("邀请链接已复制")
                        } label: {
                            Label("复制邀请链接", systemImage: "doc.on.doc")
                                .font(.headline)
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity, minHeight: 48)
                                .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                    } else {
                        Text("暂未获取到房主局域网地址，请确认设备已连接同一 Wi-Fi。")
                            .font(.subheadline)
                            .foregroundColor(SWTheme.coral)
                            .padding()
                            .frame(maxWidth: .infinity)
                            .background(SWTheme.coral.opacity(0.1), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }

                    Text("也可在另一台设备打开上面的地址，输入六位房间码。请只把链接和房间码交给信任的人。")
                        .font(.footnote)
                        .foregroundColor(SWTheme.dim)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(20)
            }
            .background(SWTheme.bg.ignoresSafeArea())
            .navigationTitle("邀请设备")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
            .onAppear {
                if selectedURL.isEmpty, let first = urls.first { selectedURL = first }
            }
        }
        .tint(SWTheme.coral)
    }
}

struct AdjustSheet: View {
    @ObservedObject var client: SyncClient
    @Environment(\.dismiss) private var dismiss
    @State private var nameDraft = ""

    private var isLive: Bool { client.roomState?.live == true }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("设备名称").font(.caption).foregroundColor(SWTheme.dim)
                        TextField("设备名称", text: $nameDraft)
                            .onSubmit { client.setDeviceName(nameDraft) }
                            .swField()
                    }

                    HStack(spacing: 10) {
                        statTile("网络往返", client.clockLocked ? "\(Int(client.rttMs.rounded())) ms" : "—")
                        statTile("硬件延迟", client.audioUnlocked ? "\(Int(client.hwLatencyMs.rounded())) ms" : "—")
                        statTile("同步偏差", String(format: "%.1f ms", client.driftMs))
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text("出声时间微调").font(.subheadline.weight(.semibold))
                            Spacer()
                            Text(String(format: "%+.0f ms", client.acousticOffsetMs))
                                .font(.subheadline.bold().monospacedDigit())
                                .foregroundColor(SWTheme.coral)
                        }
                        HStack(spacing: 8) {
                            Button {
                                client.acousticOffsetMs = max(-250, client.acousticOffsetMs - 1)
                            } label: {
                                Text("−1")
                                    .font(.subheadline.bold().monospacedDigit())
                                    .frame(width: 44, height: 38)
                                    .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                            }
                            Slider(value: $client.acousticOffsetMs, in: -250...250, step: 1)
                            Button {
                                client.acousticOffsetMs = min(250, client.acousticOffsetMs + 1)
                            } label: {
                                Text("+1")
                                    .font(.subheadline.bold().monospacedDigit())
                                    .frame(width: 44, height: 38)
                                    .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                            }
                        }
                        .foregroundColor(.white)
                        Text("本机比另一台先响就调正值，后响就调负值。进度偏差是播放器估算，不含扬声器的实际声学时差。")
                            .font(.caption)
                            .foregroundColor(SWTheme.dim)
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("本机音量比例").font(.subheadline.weight(.semibold))
                            Spacer()
                            Text("\(Int(client.localTrim.rounded()))%")
                                .font(.subheadline.bold().monospacedDigit())
                                .foregroundColor(SWTheme.coral)
                        }
                        Slider(value: $client.localTrim, in: 0...100, step: 1)
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("转播缓冲").font(.subheadline.weight(.semibold))
                            Spacer()
                            Text("\(Int(client.jitterMs.rounded())) ms")
                                .font(.subheadline.bold().monospacedDigit())
                                .foregroundColor(SWTheme.coral)
                        }
                        Slider(value: $client.jitterMs, in: 20...260, step: 5)
                        Text("仅用于实时转播。减小缓冲可降低延迟，卡顿时请增大。")
                            .font(.caption)
                            .foregroundColor(SWTheme.dim)
                    }

                    Toggle("弱网省流模式（UDP ADPCM）", isOn: $client.lowBandwidth)
                        .font(.subheadline)

                    HStack(spacing: 10) {
                        Text("时钟频偏").font(.caption).foregroundColor(SWTheme.dim)
                        Spacer()
                        Text(String(format: "%.1f ppm · 目标延迟 %.0f ms", client.skewPpm, client.roomDelayMs))
                            .font(.caption.monospacedDigit())
                            .foregroundColor(SWTheme.dim)
                    }

                    HStack(spacing: 10) {
                        Button {
                            client.resetLocalTuning()
                        } label: {
                            Text("恢复默认")
                                .font(.subheadline.weight(.semibold))
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity, minHeight: 46)
                                .background(SWTheme.soft, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                        }

                        Button {
                            dismiss()
                            client.selectTrack(id: "tick", play: true)
                        } label: {
                            Label("播放校准音", systemImage: "waveform.path.ecg")
                                .font(.subheadline.weight(.semibold))
                                .foregroundColor(.black)
                                .frame(maxWidth: .infinity, minHeight: 46)
                                .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                        }
                        .disabled(isLive)
                        .opacity(isLive ? 0.45 : 1)
                    }
                }
                .padding(20)
            }
            .background(SWTheme.bg.ignoresSafeArea())
            .navigationTitle("调校本机")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("完成") {
                        client.setDeviceName(nameDraft)
                        dismiss()
                    }
                }
            }
            .onAppear { nameDraft = client.deviceName }
            .onDisappear { client.setDeviceName(nameDraft) }
        }
        .tint(SWTheme.coral)
    }

    private func statTile(_ title: String, _ value: String) -> some View {
        VStack(spacing: 4) {
            Text(title).font(.caption2).foregroundColor(SWTheme.dim)
            Text(value).font(.subheadline.bold().monospacedDigit()).lineLimit(1).minimumScaleFactor(0.7)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .background(.white.opacity(0.05), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

struct ShareSheet: View {
    @ObservedObject var client: SyncClient
    let onOpenSource: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var directMode = false
    @State private var inputText = ""
    @State private var busy = false
    @State private var errorText = ""

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Picker("方式", selection: $directMode) {
                        Text("音乐 App").tag(false)
                        Text("音频直链").tag(true)
                    }
                    .pickerStyle(.segmented)

                    Text(directMode
                         ? "粘贴你有权播放的公开 MP3、M4A、WAV 或 FLAC 地址。"
                         : "在网易云音乐、QQ 音乐或汽水音乐里点「分享 → 复制链接」，粘贴到这里。")
                        .font(.subheadline)
                        .foregroundColor(.white.opacity(0.9))

                    ZStack(alignment: .topLeading) {
                        TextEditor(text: $inputText)
                            .scrollContentBackground(.hidden)
                            .frame(minHeight: 110)
                            .padding(10)
                            .background(Color.black.opacity(0.28), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SWTheme.line))
                        if inputText.isEmpty {
                            Text(directMode ? "https://example.com/song.mp3" : "粘贴分享文案或链接")
                                .font(.subheadline)
                                .foregroundColor(SWTheme.dim.opacity(0.65))
                                .padding(.horizontal, 15)
                                .padding(.vertical, 18)
                                .allowsHitTesting(false)
                        }
                    }

                    HStack {
                        Button {
                            if let str = UIPasteboard.general.string {
                                inputText = str
                                errorText = ""
                            }
                        } label: {
                            Label("从剪贴板粘贴", systemImage: "doc.on.clipboard")
                                .font(.caption.weight(.medium))
                                .foregroundColor(SWTheme.coral)
                        }
                        Spacer()
                        if !inputText.isEmpty {
                            Button("清空") { inputText = ""; errorText = "" }
                                .font(.caption)
                                .foregroundColor(SWTheme.dim)
                        }
                    }

                    Text(directMode
                         ? "由建房设备获取文件，最大 64 MB。登录页面、歌单和加密流不支持。"
                         : "点歌请求会发到房间。建房端可解析网易云和汽水链接，也可用原 App 转播。")
                        .font(.caption)
                        .foregroundColor(SWTheme.dim)

                    if !errorText.isEmpty {
                        Text(errorText).font(.footnote).foregroundColor(SWTheme.coral)
                    }

                    Button {
                        submit()
                    } label: {
                        Text(busy ? "正在获取音频…" : (directMode ? "加入播放队列" : "发送到房间"))
                            .font(.headline)
                            .foregroundColor(.black)
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .background(SWTheme.coral, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                    .disabled(busy)
                    .opacity(busy ? 0.6 : 1)

                    Button {
                        dismiss()
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) { onOpenSource() }
                    } label: {
                        Label("使用 DLNA 投放", systemImage: "airplayaudio")
                            .font(.subheadline.weight(.medium))
                            .foregroundColor(SWTheme.dim)
                            .frame(maxWidth: .infinity, minHeight: 42)
                    }
                }
                .padding(20)
            }
            .background(SWTheme.bg.ignoresSafeArea())
            .navigationTitle("分享点歌")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
        .tint(SWTheme.coral)
    }

    private func submit() {
        errorText = ""
        if directMode {
            busy = true
            Task {
                defer { busy = false }
                do {
                    try await client.addDirectURL(inputText)
                    dismiss()
                } catch {
                    errorText = error.localizedDescription
                }
            }
        } else {
            do {
                try client.sendShareText(inputText)
                dismiss()
            } catch {
                errorText = error.localizedDescription
            }
        }
    }
}
