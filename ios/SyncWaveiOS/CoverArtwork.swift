import SwiftUI
import UIKit

@MainActor
enum CoverArtRenderer {
    private static var cache: [String: UIImage] = [:]

    private struct Palette {
        let top, bottom, sun, mid, ink, lines: UIColor
    }

    private static let palettes: [Palette] = [
        Palette(top: hex(0xac414b), bottom: hex(0xff9461), sun: hex(0xfff0bd), mid: hex(0xb43a3e), ink: hex(0x251c32), lines: hex(0xff9970)),
        Palette(top: hex(0x3d407b), bottom: hex(0xa4bafd), sun: hex(0xf8dca6), mid: hex(0x795f9b), ink: hex(0x181d3d), lines: hex(0xb4bef8)),
        Palette(top: hex(0x206263), bottom: hex(0x93c5b2), sun: hex(0xffe5a8), mid: hex(0x36757a), ink: hex(0x0f2337), lines: hex(0x8befe2)),
        Palette(top: hex(0x953763), bottom: hex(0xed96b0), sun: hex(0xffdbbf), mid: hex(0xaf4b7b), ink: hex(0x311b43), lines: hex(0xed93ca)),
        Palette(top: hex(0x9c663e), bottom: hex(0xf4cf86), sun: hex(0xfff9ed), mid: hex(0xc7704c), ink: hex(0x282235), lines: hex(0xffbe76))
    ]

    private static func hex(_ rgb: UInt32) -> UIColor {
        UIColor(
            red: CGFloat((rgb >> 16) & 0xFF) / 255.0,
            green: CGFloat((rgb >> 8) & 0xFF) / 255.0,
            blue: CGFloat(rgb & 0xFF) / 255.0,
            alpha: 1.0
        )
    }

    private static func seed(for id: String) -> UInt32 {
        if id == "demo" { return 0 }
        var s: UInt32 = 0
        for scalar in id.utf16 {
            s = s &* 31 &+ UInt32(scalar)
        }
        return s
    }

    static func glowColor(for id: String) -> Color {
        let p = palettes[Int(seed(for: id) % 5)]
        return Color(uiColor: p.top)
    }

    static func image(for id: String, size: CGFloat = 360) -> UIImage {
        let key = "\(id)-\(Int(size))"
        if let hit = cache[key] { return hit }
        let s = seed(for: id)
        let p = palettes[Int(s % 5)]
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: size, height: size), format: format)
        let img = renderer.image { ctx in
            let cg = ctx.cgContext
            let scale = size / 720.0
            cg.scaleBy(x: scale, y: scale)
            let space = CGColorSpaceCreateDeviceRGB()
            if let bg = CGGradient(colorsSpace: space, colors: [p.top.cgColor, p.bottom.cgColor, p.mid.cgColor] as CFArray, locations: [0, 0.5, 1]) {
                cg.drawLinearGradient(bg, start: CGPoint(x: 0, y: 0), end: CGPoint(x: 0, y: 710), options: [.drawsAfterEndLocation])
            }
            let sunX = CGFloat(421 - Int(s % 160))
            let sunY: CGFloat = 306
            if let glow = CGGradient(colorsSpace: space, colors: [p.sun.withAlphaComponent(0.39).cgColor, p.bottom.withAlphaComponent(0).cgColor] as CFArray, locations: [0, 1]) {
                cg.drawRadialGradient(glow, startCenter: CGPoint(x: sunX, y: sunY), startRadius: 102, endCenter: CGPoint(x: sunX, y: sunY), endRadius: 430, options: [])
            }
            cg.setFillColor(p.sun.cgColor)
            cg.fillEllipse(in: CGRect(x: sunX - 133, y: sunY - 133, width: 266, height: 266))

            let phase = Double(s % 32) / 9.0
            for row in 0..<72 {
                let u = Double(row) / 72.0
                let path = CGMutablePath()
                path.move(to: CGPoint(x: -2, y: 740))
                var x: Double = -2
                while x <= 724 {
                    let y = 341.0 + Double(row) * 7.0 + sin(x * 0.008 + u * 5.3 + phase) * 64.0
                        + sin(x * 0.016 - u * 6.2 - 1.7) * 22.0 + 24.0 * sin(x * 0.003 - u * 4.0)
                    path.addLine(to: CGPoint(x: x, y: y))
                    x += 6
                }
                path.addLine(to: CGPoint(x: 724, y: 740))
                path.closeSubpath()
                cg.addPath(path)
                cg.setFillColor((row < 5 ? p.mid : p.ink).withAlphaComponent(row < 5 ? 0.24 : (row < 20 ? 0.22 : 0.90)).cgColor)
                cg.fillPath()
                cg.addPath(path)
                cg.setStrokeColor(p.lines.withAlphaComponent((row < 6 ? 0.21 : 0.72) * (1.0 - u * 0.72)).cgColor)
                cg.setLineWidth(1.8)
                cg.strokePath()
            }
        }
        if cache.count > 24 { cache.removeAll() }
        cache[key] = img
        return img
    }
}

struct VinylArtView: View {
    let artId: String
    let badgeText: String
    let isPlaying: Bool
    var size: CGFloat = 200

    @State private var angle: Double = 0
    @State private var lastTick: Date?

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: !isPlaying)) { timeline in
            ZStack(alignment: .leading) {
                vinylDisc
                    .frame(width: size * 0.94, height: size * 0.94)
                    .rotationEffect(.degrees(currentAngle(at: timeline.date)))
                    .offset(x: size * 0.31)
                sleeve
                    .frame(width: size, height: size)
            }
            .frame(width: size * 1.25, height: size, alignment: .leading)
            .onChange(of: timeline.date) { now in
                if isPlaying {
                    if let prev = lastTick {
                        let dt = min(0.2, now.timeIntervalSince(prev))
                        angle = (angle + dt * (360.0 / 22.0)).truncatingRemainder(dividingBy: 360.0)
                    }
                    lastTick = now
                } else {
                    lastTick = nil
                }
            }
            .onChange(of: isPlaying) { playing in
                lastTick = playing ? Date() : nil
            }
        }
        .accessibilityHidden(true)
    }

    private func currentAngle(at date: Date) -> Double {
        guard isPlaying, let prev = lastTick else { return angle }
        let dt = min(0.2, date.timeIntervalSince(prev))
        return angle + dt * (360.0 / 22.0)
    }

    private var vinylDisc: some View {
        ZStack {
            Circle()
                .fill(
                    AngularGradient(
                        colors: [
                            Color(white: 0.09), Color(white: 0.24), Color(white: 0.09),
                            Color(white: 0.05), Color(white: 0.27), Color(white: 0.08),
                            Color(white: 0.21), Color(white: 0.04), Color(white: 0.30), Color(white: 0.09)
                        ],
                        center: .center
                    )
                )
            Circle().stroke(.white.opacity(0.14), lineWidth: 1)
            Circle().stroke(.black.opacity(0.5), lineWidth: 3)
            Circle().fill(Color(red: 0.88, green: 0.56, blue: 0.42)).scaleEffect(0.34)
            Circle().fill(Color(red: 0.09, green: 0.08, blue: 0.10)).scaleEffect(0.08)
        }
        .shadow(color: .black.opacity(0.45), radius: 14, y: 8)
    }

    private var sleeve: some View {
        ZStack {
            Image(uiImage: CoverArtRenderer.image(for: artId, size: 360))
                .resizable()
                .scaledToFill()
            VStack {
                HStack(spacing: 4) {
                    Image(systemName: "waveform")
                        .font(.system(size: size * 0.055, weight: .bold))
                    Text("SYNCWAVE")
                        .font(.system(size: size * 0.042, weight: .bold))
                        .tracking(1.6)
                    Spacer()
                }
                Spacer()
                HStack {
                    Spacer()
                    Text(badgeText)
                        .font(.system(size: size * 0.062, weight: .semibold, design: .monospaced))
                }
            }
            .foregroundColor(Color(red: 1.0, green: 0.95, blue: 0.87))
            .padding(size * 0.075)
        }
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .shadow(color: .black.opacity(0.45), radius: 16, y: 10)
    }
}
