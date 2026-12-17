import SwiftUI

enum SWTheme {
    static let bg = Color(red: 0.067, green: 0.075, blue: 0.094)
    static let card = Color(red: 0.110, green: 0.122, blue: 0.153)
    static let soft = Color(red: 0.188, green: 0.200, blue: 0.243)
    static let coral = Color(red: 1.0, green: 0.565, blue: 0.443)
    static let mint = Color(red: 0.467, green: 0.875, blue: 0.718)
    static let dim = Color(red: 0.608, green: 0.627, blue: 0.686)
    static let line = Color.white.opacity(0.07)
}

extension View {
    func swField() -> some View {
        padding(.horizontal, 14)
            .frame(minHeight: 48)
            .background(Color.black.opacity(0.28), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SWTheme.line))
    }

    func swCard(accent: Color = .clear) -> some View {
        padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                LinearGradient(
                    colors: [accent.opacity(0.16), .clear],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            )
            .background(SWTheme.card)
            .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).stroke(SWTheme.line))
    }
}
