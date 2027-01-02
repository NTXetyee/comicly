import Testing
@testable import Comicly

struct TintTests {
    static let accents: [UInt32] = [0x22A699, 0x3E8EF7, 0x8B6CF0, 0xE85D9E, 0xE5484D, 0xF2803A, 0xE8B931]
    static let grays: [UInt32] = [0x0B0D09, 0x191C15, 0x24281F, 0xF1F2EC, 0xE8EAE2, 0x12150F]

    private func channels(_ color: UInt32) -> [Int] { [16, 8, 0].map { Int(color >> $0 & 0xFF) } }

    @Test func violetTurnsTheGreenGraysViolet() {
        for gray in Self.grays {
            let before = channels(gray), after = channels(Tint.toward(0x8B6CF0, gray))
            #expect(before[1] >= before[0] && before[1] > before[2])
            #expect(after[2] > after[1] && after[0] >= after[1])
        }
    }

    @Test(arguments: accents) func lightnessStays(accent: UInt32) {
        for gray in Self.grays {
            let light: (UInt32) -> Int = { let c = channels($0); return (c[0] * 2126 + c[1] * 7152 + c[2] * 722) / 10000 }
            #expect(abs(light(Tint.toward(accent, gray)) - light(gray)) <= 2)
        }
    }

    @Test func whiteAndBlackStay() {
        #expect(Tint.toward(0x8B6CF0, 0xFFFFFF) == 0xFFFFFF)
        #expect(Tint.toward(0x8B6CF0, 0) == 0)
    }

    @Test func aGrayAccentGivesPlainGrays() {
        let after = channels(Tint.toward(0x808080, 0x24281F))
        #expect((after.max() ?? 0) - (after.min() ?? 0) <= 1)
    }
}
