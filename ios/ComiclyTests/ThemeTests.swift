import SwiftUI
import Testing
@testable import Comicly

struct ThemeTests {
    @Test func paletteFollowsSchemeAndTrueBlack() {
        #expect(Palette.resolve(scheme: .light, trueBlack: true).variant == .light)
        #expect(Palette.resolve(scheme: .dark, trueBlack: false).variant == .dark)
        #expect(Palette.resolve(scheme: .dark, trueBlack: true).variant == .trueBlack)
    }

    @Test func anotherAccentReachesEveryShadeAndSheets() {
        #expect(Palette.resolve(scheme: .dark, trueBlack: false, accent: Accent.lime) == .dark)
        let violet = Palette.resolve(scheme: .dark, trueBlack: false, accent: 0x8B6CF0)
        #expect(violet.accent != Palette.dark.accent && violet.accentText != Palette.dark.accentText && violet.accentWash != Palette.dark.accentWash)
        #expect(violet.raised.accent == violet.accent && violet.raised.surface == Palette.raisedDark.surface)
        #expect(Accent.isOwn(0x123456) && !Accent.isOwn(0x8B6CF0) && !Accent.isOwn(nil))
        #expect(Color(hex: 0x8B6CF0).hex == 0x8B6CF0)
    }
}
