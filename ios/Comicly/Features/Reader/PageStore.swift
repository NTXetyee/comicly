import Foundation
import Observation

/// A page's image file and its size in pixels.
struct PageImageFile: Hashable, Sendable {
    let file: URL
    let size: CGSize
}

/// Where an image is drawn when only a part of it is shown.
enum PagePart {
    /// Parts are fractions of the image, so they fit its upscaled version too.
    static let whole = CGRect(x: 0, y: 0, width: 1, height: 1)

    /// The size of the part of an image of `size`.
    static func size(_ part: CGRect, of size: CGSize) -> CGSize { CGSize(width: size.width * part.width, height: size.height * part.height) }

    /// The whole image's frame in a view of `bounds` that shows only the part.
    static func frame(_ part: CGRect, in bounds: CGSize) -> CGRect {
        let width = bounds.width / part.width, height = bounds.height / part.height
        return CGRect(x: -part.minX * width, y: -part.minY * height, width: width, height: height)
    }
}

/// How far a page of the open chapter is.
enum PageLoad: Equatable, Sendable {
    case loading
    case ready(PageImageFile)
    case failed
}

/// The open chapter's pages: their files and sizes (`load`, observable) and their upscaled versions
/// where there are some (`image`). A page keeps the size of its own file, so nothing moves when the
/// upscaled one takes its place. Decoding is the views' part.
@MainActor
@Observable
final class PageStore {
    private(set) var loads: [Int: PageLoad] = [:]
    private(set) var upscaled: [Int: PageImageFile] = [:]
    /// "Crop borders": what of a page is shown, without its empty margins. Pages that aren't here are shown whole.
    private(set) var parts: [Int: CGRect] = [:]

    /// The files stay whole; switching only changes what is shown of them.
    @ObservationIgnored private var crop = false
    @ObservationIgnored private var measuring: Task<Void, Never>?
    @ObservationIgnored private var tasks: [Int: Task<Void, Never>] = [:]
    @ObservationIgnored private var pages: [Page] = []
    /// Counts chapters, so an answer for the last one is told apart.
    @ObservationIgnored private var generation = 0
    @ObservationIgnored let files: PageFiles
    /// Reads an image's size from its header.
    @ObservationIgnored private let sizeOf: @Sendable (URL) -> CGSize?
    /// Finds a page without its margins; nil when there is nothing to cut.
    @ObservationIgnored private let margins: Margins

    /// A page's size became known.
    @ObservationIgnored var onSize: (_ page: Int, _ size: CGSize) -> Void = { _, _ in }
    /// A page is loaded again from its source.
    @ObservationIgnored var onReload: (_ page: Int) -> Void = { _ in }

    init(files: PageFiles, sizeOf: @escaping @Sendable (URL) -> CGSize?, partOf: @escaping @Sendable (URL) -> CGRect? = { _ in nil }) {
        self.files = files
        self.sizeOf = sizeOf
        margins = Margins(measure: partOf)
    }

    /// Starts a chapter: forgets the last one's pages. Pages already on the device get their size right away.
    func open(_ chapterPages: [Page]) {
        for task in tasks.values { task.cancel() }
        tasks = [:]
        loads = [:]
        upscaled = [:]
        parts = [:]
        measuring?.cancel()
        pages = chapterPages
        generation += 1
        files.prefetch([])
        guard !chapterPages.isEmpty else { return }
        let (files, sizeOf, margins, generation) = (files, sizeOf, margins, generation)
        tasks[-1] = Task { [weak self] in
            for (index, page) in chapterPages.enumerated() {
                let cut = self?.crop == true
                let ready = await Task.detached { files.existing(page).flatMap { Self.loaded($0, sizeOf, cut ? margins : nil) } }.value
                guard let self, self.generation == generation, !Task.isCancelled else { return }
                if let ready, loads[index] == nil { set(index, ready, cut: cut) }
            }
        }
    }

    /// nil until the page was asked for with `want`.
    func load(_ index: Int) -> PageLoad? { loads[index] }

    func size(_ index: Int) -> CGSize? {
        if case .ready(let image) = loads[index] { return image.size }
        return nil
    }

    var sizes: [CGSize] { loads.values.compactMap { if case .ready(let image) = $0 { image.size } else { nil } } }

    /// What is drawn for a loaded page: its upscaled version, or its own file.
    func image(_ index: Int) -> PageImageFile? {
        guard case .ready(let own) = loads[index] else { return nil }
        return upscaled[index] ?? own
    }

    /// The page as the source has it.
    func original(_ index: Int) -> PageImageFile? {
        if case .ready(let own) = loads[index] { return own }
        return nil
    }

    func isUpscaled(_ index: Int) -> Bool { upscaled[index] != nil }

    /// Shows `file`, page `index` enlarged, in the page's place.
    func setUpscaled(_ index: Int, file: URL) async {
        let (sizeOf, generation) = (sizeOf, generation)
        let ready = await Task.detached { Self.ready(file, sizeOf) }.value
        if let ready, self.generation == generation, pages.indices.contains(index) { upscaled[index] = ready }
    }

    /// Back to the pages' own files.
    func clearUpscaled() { if !upscaled.isEmpty { upscaled = [:] } }

    /// The upscaled file is gone or broken (the cache has a limit). False when `image` is the page's own file.
    @discardableResult
    func dropUpscaled(_ index: Int, image: PageImageFile) -> Bool {
        if original(index) == image { return false }
        if upscaled[index] == image { upscaled[index] = nil }
        return true
    }

    /// The page can't be shown (its file is broken).
    func fail(_ index: Int) { loads[index] = .failed }

    /// The page is on screen: load it before anything else.
    func want(_ index: Int) {
        guard pages.indices.contains(index), pages[index].url != nil, tasks[index] == nil else { return }
        if case .ready = loads[index] { return }
        loads[index] = .loading
        let page = pages[index]
        let (files, sizeOf, margins, generation, cut) = (files, sizeOf, margins, generation, crop)
        tasks[index] = Task { [weak self] in
            let ready = await Task.detached { () -> Loaded? in
                guard let file = try? await files.get(page) else { return nil }
                return Self.loaded(file, sizeOf, cut ? margins : nil)
            }.value
            guard let self, self.generation == generation, !Task.isCancelled else { return }
            tasks[index] = nil
            if let ready { set(index, ready, cut: cut) } else { loads[index] = .failed }
        }
    }

    /// Loads pages ahead of the reader.
    func prefetch(_ indices: some Sequence<Int>) {
        files.prefetch(indices.filter(pages.indices.contains).map { pages[$0] })
    }

    /// Loads the page again from its source.
    func reload(_ index: Int) {
        guard pages.indices.contains(index) else { return }
        tasks.removeValue(forKey: index)?.cancel()
        files.evict(pages[index])
        if let old = original(index) { margins.forget(old.file) }
        loads[index] = nil
        parts[index] = nil
        upscaled[index] = nil
        want(index)
        onReload(index)
    }

    /// `cut`: whether its margins were looked for.
    private func set(_ index: Int, _ page: Loaded, cut: Bool) {
        onSize(index, page.image.size)
        parts[index] = crop ? page.part : nil
        loads[index] = .ready(page.image)
        // Switched on while the page was loading.
        if crop, !cut { measure() }
    }

    /// Shows pages with or without their margins, the ones on screen too.
    func setCrop(_ on: Bool) {
        guard crop != on else { return }
        crop = on
        measuring?.cancel()
        if on { measure() } else if !parts.isEmpty { parts = [:] }
    }

    private func measure() {
        measuring?.cancel()
        let (margins, generation) = (margins, generation)
        measuring = Task { [weak self] in
            for index in self?.loads.keys.sorted() ?? [] {
                guard let image = self?.original(index) else { continue }
                let part = await Task.detached { margins.part(image.file) }.value
                guard let self, !Task.isCancelled, self.generation == generation, crop else { return }
                if original(index) == image, parts[index] != part { parts[index] = part }
            }
        }
    }

    private struct Loaded: Sendable {
        let image: PageImageFile
        var part: CGRect?
    }

    private nonisolated static func loaded(_ file: URL, _ sizeOf: (URL) -> CGSize?, _ margins: Margins?) -> Loaded? {
        ready(file, sizeOf).map { Loaded(image: $0, part: margins?.part(file)) }
    }

    private nonisolated static func ready(_ file: URL, _ sizeOf: (URL) -> CGSize?) -> PageImageFile? {
        guard let size = sizeOf(file), size.width > 0, size.height > 0 else { return nil }
        return PageImageFile(file: file, size: size)
    }
}

/// What is known about pages' margins, so going back and forth measures each page once. For any thread.
private final class Margins: @unchecked Sendable {
    private let lock = NSLock()
    private var known: [URL: CGRect?] = [:]
    private let measure: @Sendable (URL) -> CGRect?

    init(measure: @escaping @Sendable (URL) -> CGRect?) { self.measure = measure }

    func part(_ file: URL) -> CGRect? {
        if let found = lock.withLock({ known[file] }) { return found }
        let part = measure(file)
        lock.withLock { known[file] = .some(part) }
        return part
    }

    func forget(_ file: URL) { lock.withLock { _ = known.removeValue(forKey: file) } }
}
