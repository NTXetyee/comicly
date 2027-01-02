import ImageIO
import UIKit

/// Decoded pages, as sharp as they are drawn and no larger.
final class PageDecoder: @unchecked Sendable {
    static let shared = PageDecoder()

    private let cache = NSCache<NSString, CGImage>()
    private let queue: OperationQueue = {
        let queue = OperationQueue()
        queue.maxConcurrentOperationCount = 3
        queue.qualityOfService = .userInitiated
        return queue
    }()

    init() {
        // A thirty-second of the memory: about 120 MB on an iPad mini 6, a dozen pages of its screen.
        cache.totalCostLimit = Int(min(max(ProcessInfo.processInfo.physicalMemory / 32, 48 << 20), 384 << 20))
    }

    /// How much smaller than its file a page may be decoded to be drawn `width` pixels wide.
    static func scale(_ size: CGSize, width: CGFloat) -> CGFloat {
        guard size.width > width * 1.15, width > 0 else { return 1 }
        return width / size.width
    }

    private func key(_ image: PageImageFile, _ scale: CGFloat) -> String {
        "\(image.file.path)|\(Int(image.size.width))|\(Int((image.size.width * scale).rounded()))"
    }

    func cached(_ image: PageImageFile, width: CGFloat) -> CGImage? {
        cache.object(forKey: key(image, Self.scale(image.size, width: width)) as NSString)
    }

    /// Decodes a page off the main thread; nil when the file can't be read.
    func decode(_ image: PageImageFile, width: CGFloat) async -> CGImage? {
        let scale = Self.scale(image.size, width: width), key = key(image, scale)
        if let found = cache.object(forKey: key as NSString) { return found }
        return await withCheckedContinuation { continuation in
            queue.addOperation { [self] in
                let decoded = Self.read(image, scale: scale)
                if let decoded { cache.setObject(decoded, forKey: key as NSString, cost: decoded.bytesPerRow * decoded.height) }
                continuation.resume(returning: decoded)
            }
        }
    }

    /// Forgets a page that was loaded again from its source.
    func forget() { cache.removeAllObjects() }

    private static func read(_ image: PageImageFile, scale: CGFloat) -> CGImage? {
        guard let source = CGImageSourceCreateWithURL(image.file as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary) else { return nil }
        let longest = max(image.size.width, image.size.height) * scale
        return CGImageSourceCreateThumbnailAtIndex(source, 0, [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: Int(longest.rounded(.up)),
        ] as CFDictionary)
    }
}

/// One page: its image in strips (a long strip page can be taller than one texture), or a spinner, or that it failed.
final class PageContentView: UIView {
    /// The page this shows, for the page menu.
    private(set) var page = -1
    private var shown: PageImageFile?
    private var shownWidth: CGFloat = 0
    private var part = PagePart.whole
    private var rows: [CALayer] = []
    private var decoding: Task<Void, Never>?
    private var spinner: UIActivityIndicatorView?
    private var failure: UIStackView?
    private static let rowHeight = 4096

    var ink = UIColor.white { didSet { spinner?.color = ink } }
    var accent = UIColor.white
    var onRetry: (Int) -> Void = { _ in }
    /// The file can't be decoded.
    var onBroken: (Int, PageImageFile) -> Void = { _, _ in }

    func clear() {
        decoding?.cancel()
        (page, shown, shownWidth) = (-1, nil, 0)
        set(nil)
        waiting(false)
        failed(false)
    }

    /// `part`: what of the image this view shows. `width`: how wide that is drawn, in pixels. The picture on screen stays until the next one is decoded.
    func show(page: Int, load: PageLoad?, image: PageImageFile?, part: CGRect, width: CGFloat) {
        if self.page != page {
            clear()
            self.page = page
        }
        isAccessibilityElement = true
        accessibilityLabel = String(localized: "Page \(page + 1)")
        accessibilityTraits = .image
        failed(load == .failed)
        // Until the picture is there: a large page takes a moment to decode after its file has come.
        waiting(load == nil || load == .loading || (load != .failed && image != nil && rows.isEmpty))
        guard let image else { return }
        if self.part != part {
            self.part = part
            clipsToBounds = part != PagePart.whole
            setNeedsLayout()
        }
        let width = width / part.width
        let sharper = PageDecoder.scale(image.size, width: width) > PageDecoder.scale(image.size, width: shownWidth) * 1.2
        guard shown != image || sharper else { return }
        shown = image
        shownWidth = width
        decoding?.cancel()
        if let ready = PageDecoder.shared.cached(image, width: width) {
            set(ready)
            return waiting(false)
        }
        decoding = Task { [weak self] in
            let decoded = await PageDecoder.shared.decode(image, width: width)
            guard let self, !Task.isCancelled, shown == image else { return }
            if let decoded {
                set(decoded)
                waiting(false)
            } else {
                onBroken(page, image)
            }
        }
    }

    private func set(_ image: CGImage?) {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        defer { CATransaction.commit() }
        for row in rows { row.removeFromSuperlayer() }
        rows = []
        guard let image else { return }
        for top in stride(from: 0, to: image.height, by: Self.rowHeight) {
            let height = min(Self.rowHeight, image.height - top)
            let row = CALayer()
            row.contents = height == image.height ? image : image.cropping(to: CGRect(x: 0, y: top, width: image.width, height: height))
            row.contentsGravity = .resize
            row.minificationFilter = .trilinear
            row.setValue([CGFloat(top) / CGFloat(image.height), CGFloat(height) / CGFloat(image.height)], forKey: "part")
            layer.insertSublayer(row, at: UInt32(rows.count))
            rows.append(row)
        }
        place()
    }

    private func place() {
        let whole = PagePart.frame(part, in: bounds.size)
        for row in rows {
            guard let strip = row.value(forKey: "part") as? [CGFloat] else { continue }
            row.frame = CGRect(x: whole.minX, y: whole.minY + whole.height * strip[0], width: whole.width, height: whole.height * strip[1])
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        place()
        CATransaction.commit()
        // A strip page can be taller than the screen: what it says goes half a screen below its top.
        let center = CGPoint(x: bounds.midX, y: min(bounds.midY, window?.bounds.midY ?? 300))
        spinner?.center = center
        if let failure {
            failure.bounds.size = failure.systemLayoutSizeFitting(CGSize(width: min(bounds.width - 32, 320), height: 200))
            failure.center = center
        }
    }

    /// The spinner waits a moment, so quick pages don't flicker.
    private func waiting(_ on: Bool) {
        if !on {
            spinner?.removeFromSuperview()
            spinner = nil
        } else if spinner == nil {
            let spinner = UIActivityIndicatorView(style: .large)
            spinner.color = ink
            spinner.alpha = 0
            spinner.startAnimating()
            addSubview(spinner)
            self.spinner = spinner
            UIView.animate(withDuration: 0.15, delay: 0.3) { spinner.alpha = 1 }
            setNeedsLayout()
        }
    }

    private func failed(_ on: Bool) {
        isAccessibilityElement = !on
        if !on {
            failure?.removeFromSuperview()
            failure = nil
        } else if failure == nil {
            let label = UILabel()
            label.text = String(localized: "This page couldn’t be loaded.")
            label.font = .preferredFont(forTextStyle: .body)
            label.adjustsFontForContentSizeCategory = true
            label.textColor = ink
            label.numberOfLines = 0
            label.textAlignment = .center
            var configuration = UIButton.Configuration.bordered()
            configuration.title = String(localized: "Try again")
            configuration.baseForegroundColor = accent
            configuration.cornerStyle = .capsule
            let button = UIButton(configuration: configuration, primaryAction: UIAction { [weak self] _ in
                guard let self else { return }
                onRetry(page)
            })
            button.accessibilityIdentifier = "reader.retryPage"
            let stack = UIStackView(arrangedSubviews: [label, button])
            stack.axis = .vertical
            stack.alignment = .center
            stack.spacing = 16
            addSubview(stack)
            failure = stack
            setNeedsLayout()
        }
    }
}
