import SwiftUI

/// Semantic color tokens (design chapter 6). This file is the only place color values live;
/// views read them through `@Environment(\.palette)`.
struct Palette: Equatable, Sendable {
    enum Variant: String, Sendable { case light, dark, trueBlack }

    let variant: Variant
    /// Screen background behind grouped content.
    let background: Color
    /// Cards, grouped rows, sidebar.
    let surface: Color
    /// Raised elements on a surface (segmented thumb, chips).
    let surfaceRaised: Color
    let separator: Color
    let label: Color
    let secondaryLabel: Color
    let tertiaryLabel: Color
    /// Lime fill: same in every theme. Use for filled buttons, selected chips, toggles, badges.
    let accent: Color
    /// Text and icons in the accent color (dark lime on light backgrounds).
    let accentText: Color
    /// Text and icons on an `accent` fill.
    let onAccent: Color
    /// Subtle lime wash behind selected rows.
    let accentWash: Color
    let fill: Color
    let fillSecondary: Color
    let danger: Color

    var isDark: Bool { variant != .light }

    static func resolve(scheme: ColorScheme, trueBlack: Bool) -> Palette {
        switch scheme {
        case .light: .light
        default: trueBlack ? .trueBlack : .dark
        }
    }

    static let dark = Palette(
        variant: .dark,
        background: Color(hex: 0x0B0D09),
        surface: Color(hex: 0x191C15),
        surfaceRaised: Color(hex: 0x24281F),
        separator: Color(hex: 0xEBF5DC, opacity: 0.10),
        label: Color(hex: 0xF3F6EE),
        secondaryLabel: Color(hex: 0xEBF2E1, opacity: 0.62),
        tertiaryLabel: Color(hex: 0xEBF2E1, opacity: 0.34),
        accent: Color(hex: 0x9FC131),
        accentText: Color(hex: 0xB2D44A),
        onAccent: Color(hex: 0x11170A),
        accentWash: Color(hex: 0x9FC131, opacity: 0.18),
        fill: Color(hex: 0x8C987A, opacity: 0.22),
        fillSecondary: Color(hex: 0x8C987A, opacity: 0.14),
        danger: Color(hex: 0xFF6B5E)
    )

    static let trueBlack = Palette(
        variant: .trueBlack,
        background: Color(hex: 0x000000),
        surface: Color(hex: 0x121410),
        surfaceRaised: Color(hex: 0x1C1F18),
        separator: Color(hex: 0xEBF5DC, opacity: 0.10),
        label: Color(hex: 0xF3F6EE),
        secondaryLabel: Color(hex: 0xEBF2E1, opacity: 0.62),
        tertiaryLabel: Color(hex: 0xEBF2E1, opacity: 0.34),
        accent: Color(hex: 0x9FC131),
        accentText: Color(hex: 0xB2D44A),
        onAccent: Color(hex: 0x11170A),
        accentWash: Color(hex: 0x9FC131, opacity: 0.18),
        fill: Color(hex: 0x8C987A, opacity: 0.22),
        fillSecondary: Color(hex: 0x8C987A, opacity: 0.14),
        danger: Color(hex: 0xFF6B5E)
    )

    /// Sheets and popovers over a dark or black page: a step lighter, so that their edges show.
    static let raisedDark = Palette(
        variant: .dark,
        background: Color(hex: 0x171A13),
        surface: Color(hex: 0x23271E),
        surfaceRaised: Color(hex: 0x2F3429),
        separator: Color(hex: 0xEBF5DC, opacity: 0.10),
        label: Color(hex: 0xF3F6EE),
        secondaryLabel: Color(hex: 0xEBF2E1, opacity: 0.62),
        tertiaryLabel: Color(hex: 0xEBF2E1, opacity: 0.34),
        accent: Color(hex: 0x9FC131),
        accentText: Color(hex: 0xB2D44A),
        onAccent: Color(hex: 0x11170A),
        accentWash: Color(hex: 0x9FC131, opacity: 0.18),
        fill: Color(hex: 0x8C987A, opacity: 0.22),
        fillSecondary: Color(hex: 0x8C987A, opacity: 0.14),
        danger: Color(hex: 0xFF6B5E)
    )

    var raised: Palette { isDark ? .raisedDark : self }

    static let light = Palette(
        variant: .light,
        background: Color(hex: 0xF1F2EC),
        surface: Color(hex: 0xFFFFFF),
        surfaceRaised: Color(hex: 0xE8EAE2),
        separator: Color(hex: 0x1E280F, opacity: 0.13),
        label: Color(hex: 0x12150F),
        secondaryLabel: Color(hex: 0x191E12, opacity: 0.60),
        tertiaryLabel: Color(hex: 0x191E12, opacity: 0.32),
        accent: Color(hex: 0x9FC131),
        accentText: Color(hex: 0x4E6B07),
        onAccent: Color(hex: 0x11170A),
        accentWash: Color(hex: 0x9FC131, opacity: 0.22),
        fill: Color(hex: 0x6E7A5C, opacity: 0.15),
        fillSecondary: Color(hex: 0x6E7A5C, opacity: 0.10),
        danger: Color(hex: 0xE5372B)
    )
}

extension Palette {
    /// Colors around the reader's pages: Settings › Reader › Background, whatever the app's theme.
    func surround(_ background: ReaderBackground) -> Surround {
        switch background {
        case .black: Surround(background: .black, text: UIColor(Color(hex: 0xF3F6EE)), accent: UIColor(Color(hex: 0xB2D44A)))
        case .gray: Surround(background: UIColor(Color(hex: 0x2B2D29)), text: UIColor(Color(hex: 0xF3F6EE)), accent: UIColor(Color(hex: 0xB2D44A)))
        case .white: Surround(background: .white, text: UIColor(Color(hex: 0x12150F)), accent: UIColor(Color(hex: 0x4E6B07)))
        }
    }
}

/// Fixed icon-tile colors for Settings rows (same in every theme, white glyph on top).
enum SettingsTint {
    static let appearance = Color(hex: 0x6E5CE6)
    static let library = Color(hex: 0x7DA21F)
    static let reader = Color(hex: 0xF59F0A)
    static let upscale = Color(hex: 0xB45AF2)
    static let downloads = Color(hex: 0x2FA9C4)
    static let tracking = Color(hex: 0x0A84FF)
    static let lists = Color(hex: 0xE8577E)
    static let backups = Color(hex: 0x5AA9E6)
    static let advanced = Color(hex: 0x7C8274)
    static let about = Color(hex: 0x7DA21F)
    static let donate = Color(hex: 0xF2496B)
    static let incognito = Color(hex: 0x3E4338)
    static let glyph = Color.white
}

extension Color {
    init(hex: UInt32, opacity: Double = 1) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255,
            opacity: opacity
        )
    }
}

private struct PaletteKey: EnvironmentKey {
    static let defaultValue: Palette = .dark
}

extension EnvironmentValues {
    var palette: Palette {
        get { self[PaletteKey.self] }
        set { self[PaletteKey.self] = newValue }
    }
}
