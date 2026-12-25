import SwiftUI
import Testing
@testable import Comicly

struct ThemeTests {
    @Test func paletteFollowsSchemeAndTrueBlack() {
        #expect(Palette.resolve(scheme: .light, trueBlack: true).variant == .light)
        #expect(Palette.resolve(scheme: .dark, trueBlack: false).variant == .dark)
        #expect(Palette.resolve(scheme: .dark, trueBlack: true).variant == .trueBlack)
    }
}
