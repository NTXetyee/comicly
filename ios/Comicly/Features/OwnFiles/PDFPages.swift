import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

/// The system's own PDF drawing, for the core and for pages.
final class PDFPages: PdfReader {
    /// Enough for an iPad's width; upscaling and zoom do the rest.
    static let width: CGFloat = 1600
    private static let mostPixels: CGFloat = 12_000_000

    /// 0 when it can't be opened (damaged, or it needs a password).
    func pageCount(path: String) -> UInt32 { UInt32(clamping: Self.open(path)?.numberOfPages ?? 0) }

    private static func open(_ path: String) -> CGPDFDocument? {
        guard let document = CGPDFDocument(URL(fileURLWithPath: path) as CFURL) else { return nil }
        return document.isUnlocked || document.unlockWithPassword("") ? document : nil
    }

    /// A page (from 0), `width` pixels wide.
    static func draw(_ path: String, page: Int, width: CGFloat = PDFPages.width) -> CGImage? {
        guard let page = open(path)?.page(at: page + 1) else { return nil }
        let box = page.getBoxRect(.cropBox)
        let isTurned = page.rotationAngle % 180 != 0
        let size = isTurned ? CGSize(width: box.height, height: box.width) : box.size
        guard size.width > 0, size.height > 0 else { return nil }
        let scale = min(width / size.width, (mostPixels / (size.width * size.height)).squareRoot())
        let pixels = CGSize(width: max(1, (size.width * scale).rounded()), height: max(1, (size.height * scale).rounded()))
        guard let context = CGContext(
            data: nil, width: Int(pixels.width), height: Int(pixels.height), bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
        ) else { return nil }
        // Paper: PDFs leave it out.
        context.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
        context.fill(CGRect(origin: .zero, size: pixels))
        context.interpolationQuality = .high
        // The transform below only ever makes a page smaller, so the enlarging comes first.
        context.scaleBy(x: pixels.width / size.width, y: pixels.height / size.height)
        context.concatenate(page.getDrawingTransform(.cropBox, rect: CGRect(origin: .zero, size: size), rotate: 0, preserveAspectRatio: true))
        context.clip(to: box)
        context.drawPDFPage(page)
        return context.makeImage()
    }

    static func jpeg(_ path: String, page: Int) -> Data? {
        guard let image = draw(path, page: page) else { return nil }
        let data = NSMutableData()
        guard let target = CGImageDestinationCreateWithData(data, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(target, image, [kCGImageDestinationLossyCompressionQuality: 0.94] as CFDictionary)
        return CGImageDestinationFinalize(target) ? data as Data : nil
    }
}
