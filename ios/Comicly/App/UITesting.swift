import UIKit

/// UI tests and screenshots (`-ui-testing`): pages and covers drawn on the device, so they need no network and always look
/// the same.
enum UITesting {
    static let isOn = ProcessInfo.processInfo.arguments.contains("-ui-testing")

    /// Pictures of the small server on the Mac that runs the tests (scripts/fake-komga.py) are really loaded.
    static func loads(_ url: String) -> Bool { !isOn || url.hasPrefix("http://127.0.0.1:") }

    static func value(_ name: String) -> String? {
        let arguments = ProcessInfo.processInfo.arguments
        return arguments.firstIndex(of: name).flatMap { arguments.indices.contains($0 + 1) ? arguments[$0 + 1] : nil }
    }

    /// What an iPad could be capable of. The real test is heavy work for a simulator, which draws on the processor, and has
    /// tests of its own.
    static let probe = UpscaleProbe(video: [.neuralEngine: ProbeResult(ms: 6), .gpu: ProbeResult(ms: 9)], anime4k: ProbeResult(ms: 14), overheadMs: 90)

    /// The same picture for the same words.
    static func seed(_ text: String) -> Int { Int(text.utf8.reduce(UInt64(5381)) { ($0 << 5) &+ $0 &+ UInt64($1) } % 10_000) }

    private static func image(_ size: CGSize, _ draw: @escaping (CGContext) -> Void) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { draw($0.cgContext) }
    }

    /// Every fourth is white with a little drawing, the hardest cover to read a title on.
    static func cover(_ seed: Int) -> UIImage {
        let size = CGSize(width: 300, height: 450)
        if seed % 4 == 0 {
            return image(size) { context in
                UIColor.white.setFill()
                context.fill(CGRect(origin: .zero, size: size))
                context.setStrokeColor(UIColor(white: 0.75, alpha: 1).cgColor)
                context.setLineWidth(4)
                context.strokeEllipse(in: CGRect(x: CGFloat(40 + seed % 80), y: 110, width: 150, height: 150))
            }
        }
        return image(size) { context in
            let hue = CGFloat(seed % 360) / 360
            let colors = [UIColor(hue: hue, saturation: 0.55, brightness: 0.75, alpha: 1).cgColor, UIColor(hue: hue + 0.08 > 1 ? 0 : hue + 0.08, saturation: 0.7, brightness: 0.25, alpha: 1).cgColor]
            context.drawLinearGradient(CGGradient(colorsSpace: nil, colors: colors as CFArray, locations: nil)!, start: .zero, end: CGPoint(x: 0, y: size.height), options: [])
            context.setFillColor(UIColor(white: 1, alpha: 0.18).cgColor)
            context.fillEllipse(in: CGRect(x: CGFloat(seed % 160), y: CGFloat(60 + seed % 120), width: 170, height: 170))
            context.setFillColor(UIColor(white: 0, alpha: 0.35).cgColor)
            context.move(to: CGPoint(x: 0, y: 450))
            for x in stride(from: 0, through: 300, by: 50) { context.addLine(to: CGPoint(x: CGFloat(x), y: CGFloat(300 + (seed / (x + 7)) % 90))) }
            context.addLine(to: CGPoint(x: 300, y: 450))
            context.fillPath()
        }
    }

    static func page(_ number: Int, _ size: CGSize, _ seed: Int) -> UIImage {
        image(size) { context in
            UIColor(red: 0.96, green: 0.95, blue: 0.91, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            var top: CGFloat = 30, row = 0
            // Rows of panels, whatever the height: tall pages show whether their pieces line up.
            while top < size.height - 80 {
                let height: CGFloat = min(top + 380, size.height - 30) - top
                let share: CGFloat = (row + number) % 2 == 0 ? 0.42 : 0.6
                let split: CGFloat = size.width * share
                let left = CGRect(x: 30, y: top, width: split - 38, height: height)
                let right = CGRect(x: split + 8, y: top, width: size.width - split - 38, height: height)
                for (index, panel) in [left, right].enumerated() {
                    let hue: Int = (number * 47 + row * 23 + index * 90 + seed) % 360
                    UIColor(hue: CGFloat(hue) / 360, saturation: 0.18, brightness: 0.86, alpha: 1).setFill()
                    context.fill(panel)
                    context.setStrokeColor(UIColor.black.cgColor)
                    context.setLineWidth(5)
                    context.stroke(panel)
                    context.strokeEllipse(in: CGRect(x: panel.midX - 70, y: panel.midY - 70, width: 140, height: 140))
                    context.setLineWidth(2)
                    for line in stride(from: CGFloat(0), to: 60, by: 9) {
                        context.move(to: CGPoint(x: panel.minX, y: panel.minY + line))
                        context.addLine(to: CGPoint(x: panel.minX + line * 2, y: panel.minY))
                    }
                    context.strokePath()
                }
                top += 400
                row += 1
            }
            let text = NSAttributedString(string: "\(number)", attributes: [.font: UIFont.systemFont(ofSize: 130, weight: .heavy), .foregroundColor: UIColor.black])
            let place = CGRect(x: size.width / 2 - 110, y: size.height / 2 - 90, width: 220, height: 180)
            UIColor.white.setFill()
            context.fillEllipse(in: place)
            context.strokeEllipse(in: place)
            text.draw(at: CGPoint(x: place.midX - text.size().width / 2, y: place.midY - text.size().height / 2))
        }
    }
}

extension UITesting {
    /// `-ui-open comic|backup`: a file as another app would hand it over, since a test can't use the system's file picker.
    @MainActor
    static func fileToOpen(_ client: CoreClient) async -> URL? {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("ui-open", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        switch value("-ui-open") {
        case "comic":
            let file = folder.appendingPathComponent("Harbor Lights v01.pdf")
            let size = CGSize(width: 600, height: 900)
            let pdf = UIGraphicsPDFRenderer(bounds: CGRect(origin: .zero, size: size)).pdfData { context in
                for number in 1...6 {
                    context.beginPage()
                    page(number, CGSize(width: 800, height: 1200), 40).draw(in: CGRect(origin: .zero, size: size))
                }
            }
            return (try? pdf.write(to: file)).map { file }
        case "backup":
            // Of another library, so that there is something to bring in.
            let file = folder.appendingPathComponent("Library.comicly")
            guard let other = try? CoreClient.inMemory(), let source = try? await other.installedSources().first,
                  let found = try? await other.browse(sourceID: source.id, listingID: nil, query: "", filters: [], page: 1) else { return nil }
            for item in found.items.prefix(4) {
                _ = try? await other.title(sourceID: source.id, key: item.key)
                _ = try? await other.addToLibrary(sourceID: source.id, key: item.key, folderIDs: [])
            }
            return (try? await other.run { try $0.createBackup(path: file.path) }).map { file }
        default: return nil
        }
    }
}

/// Reader pages for UI tests. Page 4 is a double spread in one image; long strip titles get tall pages.
struct DrawnPages: PageFetcher {
    let web: any PageFetcher

    func fetch(url: String, headers: [String: String], into file: URL) async throws {
        if UITesting.loads(url) { return try await web.fetch(url: url, headers: headers, into: file) }
        let numbers = url.split { !$0.isNumber }.compactMap { Int($0) }
        let number = numbers.last ?? 1
        if UITesting.value("-ui-fail-page") == "\(number)" { throw PageError(message: "Refused") }
        let tall = UITesting.value("-ui-pages") == "tall"
        let size = tall ? CGSize(width: 800, height: number % 3 == 0 ? 5200 : 2400) : number == 4 ? CGSize(width: 1600, height: 1200) : CGSize(width: 800, height: 1200)
        guard let png = UITesting.page(number, size, UITesting.seed(url.replacingOccurrences(of: "\(number)", with: ""))).pngData() else { throw PageError(message: "Not drawn") }
        try png.write(to: file)
    }
}
