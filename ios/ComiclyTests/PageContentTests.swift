import Foundation
import Testing
import UIKit
@testable import Comicly

@MainActor
struct PageContentTests {
    private func waits(_ view: PageContentView) -> Bool { view.subviews.contains { $0 is UIActivityIndicatorView } }

    /// The file is there, but a large page isn't drawn at once: without this the reader was black until then.
    @Test func aPageWaitsUntilItsPictureIsThere() async throws {
        let size = CGSize(width: 1200, height: 1800)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let folder = temporaryFolder()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let file = folder.appendingPathComponent("page.png")
        try UIGraphicsImageRenderer(size: size, format: format).pngData { context in
            UIColor.red.setFill()
            context.fill(CGRect(origin: .zero, size: size))
        }.write(to: file)
        let view = PageContentView(frame: CGRect(x: 0, y: 0, width: 400, height: 600))
        let image = PageImageFile(file: file, size: size)
        view.show(page: 0, load: .ready(image), image: image, part: PagePart.whole, width: 800)
        #expect(waits(view))
        for _ in 0..<200 where waits(view) { try await Task.sleep(for: .milliseconds(50)) }
        #expect(!waits(view))
        #expect(view.layer.sublayers?.contains { $0.contents != nil } == true)
    }
}
