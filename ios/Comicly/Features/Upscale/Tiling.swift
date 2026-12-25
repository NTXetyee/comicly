import Foundation

/// A picture in memory: 8 bits each of blue, green, red and alpha, rows without gaps.
final class PixelImage: @unchecked Sendable {
    let width: Int
    let height: Int
    let bytes: UnsafeMutableRawBufferPointer
    var bytesPerRow: Int { width * 4 }

    init(width: Int, height: Int) {
        self.width = width
        self.height = height
        bytes = .allocate(byteCount: max(width * height, 1) * 4, alignment: 16)
    }

    deinit { bytes.deallocate() }

    func row(_ y: Int) -> UnsafeMutableRawPointer { bytes.baseAddress! + y * bytesPerRow }
}

/// How a page is cut for a network that takes tiles of a fixed size: neighbours overlap, and only a tile's
/// core is kept, so no seams show.
struct Tiling: Equatable, Sendable {
    struct Tile: Equatable, Sendable {
        /// Where the tile is read from the page.
        let x: Int, y: Int
        /// The core it is kept for, in page pixels.
        let left: Int, top: Int, width: Int, height: Int
    }

    let tile: Int
    let rows: [[Tile]]

    init(width: Int, height: Int, tile: Int, overlap: Int) {
        self.tile = tile
        // A side that fits in one tile needs no overlap.
        let stepX = width <= tile ? tile : tile - 2 * overlap
        let stepY = height <= tile ? tile : tile - 2 * overlap
        rows = stride(from: 0, to: height, by: stepY).map { top in
            stride(from: 0, to: width, by: stepX).map { left in
                Tile(
                    // Kept inside the page; a page smaller than a tile repeats its edge pixels.
                    x: min(max(left - overlap, 0), max(0, width - tile)),
                    y: min(max(top - overlap, 0), max(0, height - tile)),
                    left: left, top: top, width: min(stepX, width - left), height: min(stepY, height - top)
                )
            }
        }
    }
}

extension PixelImage {
    /// Copies a tile's pixels out, repeating the page's edge where the tile is larger than the page.
    func read(_ tile: Tiling.Tile, side: Int, into target: UnsafeMutableRawPointer, bytesPerRow: Int) {
        let columns = min(side, width - tile.x)
        for y in 0..<side {
            let source = row(min(tile.y + y, height - 1)) + tile.x * 4
            let line = target + y * bytesPerRow
            line.copyMemory(from: source, byteCount: columns * 4)
            if columns < side {
                let last = (source + (columns - 1) * 4).loadUnaligned(as: UInt32.self)
                for x in columns..<side { (line + x * 4).storeBytes(of: last, as: UInt32.self) }
            }
        }
    }

    /// Puts an enlarged tile's core in its place on the enlarged page.
    func write(_ tile: Tiling.Tile, scale: Int, from source: UnsafeRawPointer, bytesPerRow: Int) {
        let skipX = (tile.left - tile.x) * scale * 4, skipY = (tile.top - tile.y) * scale
        for y in 0..<tile.height * scale {
            (row(tile.top * scale + y) + tile.left * scale * 4)
                .copyMemory(from: source + (skipY + y) * bytesPerRow + skipX, byteCount: tile.width * scale * 4)
        }
    }

    /// Averages a picture that is 4/3 too large in both directions down (whole blocks of 4×4 to 3×3).
    func fourToThree() -> PixelImage {
        // How much of each of the 4 pixels one of the 3 covers, in quarters of its size.
        let weights: [[UInt32]] = [[3, 1, 0, 0], [0, 2, 2, 0], [0, 0, 1, 3]]
        let small = PixelImage(width: width / 4 * 3, height: height / 4 * 3)
        DispatchQueue.concurrentPerform(iterations: small.height) { y in
            let wy = weights[y % 3], top = y / 3 * 4
            let target = small.row(y).assumingMemoryBound(to: UInt8.self)
            for x in 0..<small.width {
                let wx = weights[x % 3], left = x / 3 * 4
                var b: UInt32 = 0, g: UInt32 = 0, r: UInt32 = 0
                for j in 0..<4 where wy[j] > 0 {
                    let line = row(top + j).assumingMemoryBound(to: UInt8.self)
                    for i in 0..<4 where wx[i] > 0 {
                        let w = wx[i] * wy[j], p = (left + i) * 4
                        b += UInt32(line[p]) * w
                        g += UInt32(line[p + 1]) * w
                        r += UInt32(line[p + 2]) * w
                    }
                }
                target[x * 4] = UInt8((b + 8) >> 4)
                target[x * 4 + 1] = UInt8((g + 8) >> 4)
                target[x * 4 + 2] = UInt8((r + 8) >> 4)
                target[x * 4 + 3] = 255
            }
        }
        return small
    }
}

/// Turns a page into an enlarged one. Used by one page at a time.
protocol PageEngine: AnyObject, Sendable {
    /// `scale` is 2, 3 or 4. `check` runs between tiles and may throw to stop.
    func enlarge(_ page: PixelImage, scale: Int, check: () throws -> Void) throws -> PixelImage
}

struct UpscaleError: LocalizedError {
    let message: String
    /// The graphics chip isn't the app's to use right now (it is in the background).
    var isTemporary = false
    /// For tests and logs.
    var detail = ""
    var errorDescription: String? { message }
}
