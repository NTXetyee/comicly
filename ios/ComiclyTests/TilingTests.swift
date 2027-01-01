import Foundation
import Testing
@testable import Comicly

struct TilingTests {
    /// Every pixel different, as far as three bytes go.
    func picture(_ width: Int, _ height: Int) -> PixelImage {
        let image = PixelImage(width: width, height: height)
        for y in 0..<height {
            for x in 0..<width {
                (image.row(y) + x * 4).storeBytes(of: UInt32(255) << 24 | UInt32(y & 255) << 16 | UInt32(x & 255) << 8 | UInt32((x + y) >> 8), as: UInt32.self)
            }
        }
        return image
    }

    func pixel(_ image: PixelImage, _ x: Int, _ y: Int) -> UInt32 { (image.row(y) + x * 4).loadUnaligned(as: UInt32.self) }

    /// A network that only repeats pixels must give back the page, enlarged, whatever the page's size.
    @Test(arguments: [(560, 280), (100, 300), (256, 256), (257, 90), (1200, 1700), (1, 1)])
    func tilesJoinWithoutSeams(width: Int, height: Int) {
        let page = picture(width, height), scale = 2, side = 256
        let big = PixelImage(width: width * scale, height: height * scale)
        let tiling = Tiling(width: width, height: height, tile: side, overlap: 16)
        let small = PixelImage(width: side, height: side), large = PixelImage(width: side * scale, height: side * scale)
        for tile in tiling.rows.joined() {
            page.read(tile, side: side, into: small.row(0), bytesPerRow: small.bytesPerRow)
            for y in 0..<side * scale { for x in 0..<side * scale { (large.row(y) + x * 4).storeBytes(of: pixel(small, x / scale, y / scale), as: UInt32.self) } }
            big.write(tile, scale: scale, from: large.row(0), bytesPerRow: large.bytesPerRow)
        }
        var wrong = 0
        for y in 0..<big.height { for x in 0..<big.width where pixel(big, x, y) != pixel(page, x / scale, y / scale) { wrong += 1 } }
        #expect(wrong == 0)
    }

    @Test func theReferencePageTakesTheTilesTheEstimateCounts() {
        let page = UpscaleChoice.referencePage
        let tiling = Tiling(width: Int(page.width), height: Int(page.height), tile: UpscaleStatus.videoTile, overlap: UpscaleStatus.videoOverlap)
        #expect(tiling.rows.joined().count == UpscaleChoice.referenceTiles(step: UpscaleStatus.videoTile - 2 * UpscaleStatus.videoOverlap, overlap: UpscaleStatus.videoOverlap))
    }

    @Test func averagesFourToThree() {
        let image = PixelImage(width: 8, height: 4)
        for y in 0..<4 { for x in 0..<8 { (image.row(y) + x * 4).storeBytes(of: x < 4 ? 0xFF000000 : 0xFFFFFFFF, as: UInt32.self) } }
        let small = image.fourToThree()
        #expect(small.width == 6 && small.height == 3)
        #expect((0..<6).map { pixel(small, $0, 1) & 255 } == [0, 0, 0, 255, 255, 255])
    }
}

struct ScreenMotionTests {
    @Test func aTileWaitsForTheScreenButNotForever() {
        let motion = ScreenMotion(rest: 0.1, longest: 0.4)
        var start = Date()
        motion.waitUntilStill {}
        #expect(Date().timeIntervalSince(start) < 0.08, "nothing moved")
        motion.moved()
        #expect(motion.isMoving)
        motion.waitUntilStill {}
        #expect(!motion.isMoving)
        // Somebody who never stops.
        start = Date()
        motion.moved()
        motion.waitUntilStill { motion.moved() }
        #expect(Date().timeIntervalSince(start) >= 0.4)
        motion.moved()
        #expect(throws: CancellationError.self) { try motion.waitUntilStill { throw CancellationError() } }
    }
}
