import CoreGraphics
import Foundation
import ImageIO

extension PixelImage {
    /// Decodes an image. See-through parts become white, like paper.
    convenience init(source: CGImageSource) throws {
        guard let image = CGImageSourceCreateImageAtIndex(source, 0, [kCGImageSourceShouldCache: false] as CFDictionary) else {
            throw UpscaleError(message: "Not an image")
        }
        self.init(width: image.width, height: image.height)
        guard let context = CGContext(
            data: bytes.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: bytesPerRow,
            space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: Self.bitmapInfo
        ) else { throw UpscaleError(message: "No room for the page") }
        let all = CGRect(x: 0, y: 0, width: width, height: height)
        context.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
        context.fill(all)
        context.interpolationQuality = .none
        context.draw(image, in: all)
    }

    static let bitmapInfo = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue

    /// The picture as a PNG. Rows are packed in bands on all cores: a page of 8 million pixels has to be done
    /// between two page turns, which the system's own writer isn't.
    func png() throws -> Data {
        let bands = max(1, min(height, ProcessInfo.processInfo.activeProcessorCount * 2))
        let rowBytes = width * 3 + 1
        let packed = Packed(count: bands)
        DispatchQueue.concurrentPerform(iterations: bands) { index in
            let first = height * index / bands, last = height * (index + 1) / bands
            var raw = [UInt8](repeating: 0, count: (last - first) * rowBytes)
            raw.withUnsafeMutableBufferPointer { raw in
                for y in first..<last {
                    let line = row(y).assumingMemoryBound(to: UInt8.self)
                    let target = raw.baseAddress! + (y - first) * rowBytes
                    // Filter "up": the difference to the row above, which is mostly nothing on a comic page.
                    target[0] = 2
                    if y == 0 {
                        for x in 0..<width { (target[x * 3 + 1], target[x * 3 + 2], target[x * 3 + 3]) = (line[x * 4 + 2], line[x * 4 + 1], line[x * 4]) }
                    } else {
                        let above = row(y - 1).assumingMemoryBound(to: UInt8.self)
                        for x in 0..<width {
                            target[x * 3 + 1] = line[x * 4 + 2] &- above[x * 4 + 2]
                            target[x * 3 + 2] = line[x * 4 + 1] &- above[x * 4 + 1]
                            target[x * 3 + 3] = line[x * 4] &- above[x * 4]
                        }
                    }
                }
            }
            packed.set(index, deflated: Self.pack(raw, isLast: index == bands - 1), adler: UInt(adler32(1, raw, uInt(raw.count))), length: raw.count)
        }
        guard let body = packed.joined() else { throw UpscaleError(message: "The page couldn’t be packed") }

        var png = Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A])
        func bigEndian(_ value: UInt32) -> Data { withUnsafeBytes(of: value.bigEndian) { Data($0) } }
        func chunk(_ name: String, _ data: Data) {
            let content = Data(name.utf8) + data
            png += bigEndian(UInt32(data.count)) + content
            png += bigEndian(UInt32(content.withUnsafeBytes { crc32(0, $0.bindMemory(to: UInt8.self).baseAddress, uInt($0.count)) }))
        }
        chunk("IHDR", bigEndian(UInt32(width)) + bigEndian(UInt32(height)) + Data([8, 2, 0, 0, 0]))
        chunk("sRGB", Data([0]))
        chunk("IDAT", Data([0x78, 0x01]) + body.data + bigEndian(UInt32(body.adler)))
        chunk("IEND", Data())
        return png
    }

    /// One band as raw deflate data that the next band can follow.
    private static func pack(_ raw: [UInt8], isLast: Bool) -> Data? {
        var stream = z_stream()
        guard deflateInit2_(&stream, 1, Z_DEFLATED, -15, 8, Z_DEFAULT_STRATEGY, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size)) == Z_OK else { return nil }
        defer { deflateEnd(&stream) }
        var out = Data(count: Int(deflateBound(&stream, uLong(raw.count))) + 64)
        let capacity = out.count
        let status = raw.withUnsafeBufferPointer { input in
            out.withUnsafeMutableBytes { output in
                stream.next_in = UnsafeMutablePointer(mutating: input.baseAddress)
                stream.avail_in = uInt(input.count)
                stream.next_out = output.bindMemory(to: UInt8.self).baseAddress
                stream.avail_out = uInt(capacity)
                return deflate(&stream, isLast ? Z_FINISH : Z_FULL_FLUSH)
            }
        }
        guard status == (isLast ? Z_STREAM_END : Z_OK), stream.avail_in == 0 else { return nil }
        out.removeSubrange((capacity - Int(stream.avail_out))...)
        return out
    }

    /// The bands' results, filled from several threads.
    private final class Packed: @unchecked Sendable {
        private let lock = NSLock()
        private var parts: [(deflated: Data?, adler: UInt, length: Int)]

        init(count: Int) { parts = Array(repeating: (nil, 1, 0), count: count) }

        func set(_ index: Int, deflated: Data?, adler: UInt, length: Int) { lock.withLock { parts[index] = (deflated, adler, length) } }

        func joined() -> (data: Data, adler: UInt)? {
            var data = Data(), adler: UInt = 1
            for part in parts {
                guard let deflated = part.deflated else { return nil }
                data += deflated
                adler = UInt(adler32_combine(uLong(adler), uLong(part.adler), part.length))
            }
            return (data, adler)
        }
    }
}

/// An image's size from its header, as it is shown (a photo's turn is counted in).
@Sendable
func imageSize(of file: URL) -> CGSize? {
    guard let source = CGImageSourceCreateWithURL(file as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary),
          let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
          let width = properties[kCGImagePropertyPixelWidth] as? Int, let height = properties[kCGImagePropertyPixelHeight] as? Int
    else { return nil }
    let turned = (properties[kCGImagePropertyOrientation] as? UInt32 ?? 1) > 4
    return turned ? CGSize(width: height, height: width) : CGSize(width: width, height: height)
}

/// The page without its empty margins, as fractions of it, where the core says they end; nil when there is nothing to cut.
func pagePart(of file: URL) -> CGRect? {
    // More pixels than this aren't needed to find the margins, and take longer.
    let most = 3_000_000.0
    guard let size = imageSize(of: file), size.width > 0, size.height > 0,
          let source = CGImageSourceCreateWithURL(file as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary)
    else { return nil }
    let scale = min(1, (most / (size.width * size.height)).squareRoot())
    guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
        kCGImageSourceCreateThumbnailFromImageAlways: true,
        kCGImageSourceCreateThumbnailWithTransform: true,
        kCGImageSourceThumbnailMaxPixelSize: Int((max(size.width, size.height) * scale).rounded(.up)),
    ] as CFDictionary) else { return nil }
    let (width, height) = (image.width, image.height)
    var gray = Data(count: width * height)
    let drawn = gray.withUnsafeMutableBytes { bytes -> Bool in
        guard let context = CGContext(
            data: bytes.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width,
            space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue
        ) else { return false }
        let all = CGRect(x: 0, y: 0, width: width, height: height)
        context.setFillColor(gray: 1, alpha: 1)
        context.fill(all)
        context.draw(image, in: all)
        return true
    }
    guard drawn, let cut = pageCrop(gray: gray, width: UInt32(width), height: UInt32(height)), cut.right > cut.left, cut.bottom > cut.top else { return nil }
    let (w, h) = (CGFloat(width), CGFloat(height))
    return CGRect(x: CGFloat(cut.left) / w, y: CGFloat(cut.top) / h, width: CGFloat(cut.right - cut.left) / w, height: CGFloat(cut.bottom - cut.top) / h)
}
