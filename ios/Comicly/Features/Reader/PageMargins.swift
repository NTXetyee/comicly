import CoreGraphics
import Foundation
import ImageIO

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
