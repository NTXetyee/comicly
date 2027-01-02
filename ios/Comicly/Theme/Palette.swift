import SwiftUI

/// Semantic color tokens (design chapter 6). This file is the only place color values live;
/// views read them through `@Environment(\.palette)`.
struct Palette: Equatable, Sendable {
    enum Variant: String, Sendable { case light, dark, trueBlack }

    let variant: Variant
    /// Screen background behind grouped content.
    var background: Color
    /// Cards, grouped rows, sidebar.
    var surface: Color
    /// Raised elements on a surface (segmented thumb, chips).
    var surfaceRaised: Color
    var separator: Color
    var label: Color
    var secondaryLabel: Color
    var tertiaryLabel: Color
    /// Lime fill: same in every theme. Use for filled buttons, selected chips, toggles, badges.
    var accent: Color
    /// Text and icons in the accent color (dark lime on light backgrounds).
    var accentText: Color
    /// Text and icons on an `accent` fill.
    var onAccent: Color
    /// Subtle lime wash behind selected rows.
    var accentWash: Color
    var fill: Color
    var fillSecondary: Color
    let danger: Color
    /// Accent-colored text in the reader, whose background doesn't follow the theme.
    var accentOnDark = Color(hex: 0xB2D44A)
    var accentOnLight = Color(hex: 0x4E6B07)
    /// The accent color the grays lean toward; nil is lime.
    var tint: UInt32?

    var isDark: Bool { variant != .light }

    static func resolve(scheme: ColorScheme, trueBlack: Bool, accent: UInt32? = nil) -> Palette {
        let base: Palette = switch scheme {
        case .light: .light
        default: trueBlack ? .trueBlack : .dark
        }
        return base.with(accent: accent)
    }

    /// With another accent color. Lime's shades were chosen by hand; those of the others come from the core, which
    /// keeps them readable whatever was picked.
    func with(accent: UInt32?) -> Palette {
        guard let accent, accent != Accent.lime else { return self }
        let shades = accentPalette(color: accent)
        var palette = self
        palette.accent = Color(hex: isDark ? shades.fillDark : shades.fillLight)
        palette.onAccent = Color(hex: isDark ? shades.onFillDark : shades.onFillLight)
        palette.accentText = Color(hex: isDark ? shades.textDark : shades.textLight)
        palette.accentWash = palette.accent.opacity(isDark ? 0.18 : 0.22)
        palette.accentOnDark = Color(hex: shades.textDark)
        palette.accentOnLight = Color(hex: shades.textLight)
        return palette.tinted(toward: accent)
    }

    private func tinted(toward accent: UInt32) -> Palette {
        var palette = self
        palette.tint = accent
        for token in [\Palette.background, \.surface, \.surfaceRaised, \.separator, \.label, \.secondaryLabel, \.tertiaryLabel, \.fill, \.fillSecondary] {
            let color = palette[keyPath: token]
            palette[keyPath: token] = Color(hex: Tint.toward(accent, color.hex), opacity: Double(UIColor(color).cgColor.alpha))
        }
        return palette
    }

    static let dark = Palette(
        variant: .dark,
        background: Color(hex: 0x0B0D09),
        surface: Color(hex: 0x191C15),
        surfaceRaised: Color(hex: 0x24281F),
        separator: Color(hex: 0xEBF5DC, opacity: 0.10),
        label: Color(hex: 0xF3F6EE),
        secondaryLabel: Color(hex: 0xEBF2E1, opacity: 0.62),
        tertiaryLabel: Color(hex: 0xEBF2E1, opacity: 0.40),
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
        tertiaryLabel: Color(hex: 0xEBF2E1, opacity: 0.40),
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
        tertiaryLabel: Color(hex: 0xEBF2E1, opacity: 0.40),
        accent: Color(hex: 0x9FC131),
        accentText: Color(hex: 0xB2D44A),
        onAccent: Color(hex: 0x11170A),
        accentWash: Color(hex: 0x9FC131, opacity: 0.18),
        fill: Color(hex: 0x8C987A, opacity: 0.22),
        fillSecondary: Color(hex: 0x8C987A, opacity: 0.14),
        danger: Color(hex: 0xFF6B5E)
    )

    var raised: Palette {
        guard isDark else { return self }
        var palette = Palette.raisedDark
        (palette.accent, palette.onAccent, palette.accentText, palette.accentWash) = (accent, onAccent, accentText, accentWash)
        (palette.accentOnDark, palette.accentOnLight) = (accentOnDark, accentOnLight)
        return tint.map(palette.tinted) ?? palette
    }

    static let light = Palette(
        variant: .light,
        background: Color(hex: 0xF1F2EC),
        surface: Color(hex: 0xFFFFFF),
        surfaceRaised: Color(hex: 0xE8EAE2),
        separator: Color(hex: 0x1E280F, opacity: 0.13),
        label: Color(hex: 0x12150F),
        secondaryLabel: Color(hex: 0x191E12, opacity: 0.66),
        tertiaryLabel: Color(hex: 0x191E12, opacity: 0.48),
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
        case .black: Surround(background: .black, text: UIColor(Color(hex: 0xF3F6EE)), accent: UIColor(accentOnDark))
        case .gray: Surround(background: UIColor(Color(hex: tint.map { Tint.toward($0, 0x2B2D29) } ?? 0x2B2D29)), text: UIColor(Color(hex: 0xF3F6EE)), accent: UIColor(accentOnDark))
        case .white: Surround(background: .white, text: UIColor(Color(hex: 0x12150F)), accent: UIColor(accentOnLight))
        }
    }
}

/// The accent colors to pick from.
enum Accent {
    static let lime: UInt32 = 0x9FC131

    /// nil is lime, which the app comes with. The same eight as on Windows and Android.
    static var ready: [(color: UInt32?, name: LocalizedStringKey)] { [
        (nil, "Lime"), (0x22A699, "Teal"), (0x3E8EF7, "Blue"), (0x8B6CF0, "Violet"),
        (0xE85D9E, "Pink"), (0xE5484D, "Red"), (0xF2803A, "Orange"), (0xE8B931, "Yellow"),
    ] }

    /// True for a color that isn't among `ready`.
    static func isOwn(_ accent: UInt32?) -> Bool { accent != lime && !ready.contains { $0.color == accent } }
}

/// Fixed icon-tile colors for Settings rows (same in every theme, white glyph on top).
enum SettingsTint {
    static let appearance = Color(hex: 0x6E5CE6)
    static let library = Color(hex: 0x7DA21F)
    static let reader = Color(hex: 0xF59F0A)
    static let upscale = Color(hex: 0xB45AF2)
    static let downloads = Color(hex: 0x2FA9C4)
    static let tracking = Color(hex: 0x0A84FF)
    static let deviceSync = Color(hex: 0x1FA187)
    static let lists = Color(hex: 0xE8577E)
    static let backups = Color(hex: 0x5AA9E6)
    static let advanced = Color(hex: 0x7C8274)
    static let about = Color(hex: 0x7DA21F)
    static let donate = Color(hex: 0xF2496B)
    static let incognito = Color(hex: 0x3E4338)
    static let glyph = Color.white
}

extension Color {
    /// 0xRRGGBB, without transparency; colors outside sRGB become the nearest one inside.
    var hex: UInt32 {
        var (r, g, b): (CGFloat, CGFloat, CGFloat) = (0, 0, 0)
        UIColor(self).getRed(&r, green: &g, blue: &b, alpha: nil)
        return [r, g, b].reduce(0) { $0 << 8 | UInt32((min(max($1, 0), 1) * 255).rounded()) }
    }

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
