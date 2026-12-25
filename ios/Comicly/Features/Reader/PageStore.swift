import Foundation
import Observation

/// A page's image file and its size in pixels.
struct PageImageFile: Hashable, Sendable {
    let file: URL
    let size: CGSize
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

    @ObservationIgnored private var tasks: [Int: Task<Void, Never>] = [:]
    @ObservationIgnored private var pages: [Page] = []
    /// Counts chapters, so an answer for the last one is told apart.
    @ObservationIgnored private var generation = 0
    @ObservationIgnored let files: PageFiles
    /// Reads an image's size from its header.
    @ObservationIgnored private let sizeOf: @Sendable (URL) -> CGSize?

    /// A page's size became known.
    @ObservationIgnored var onSize: (_ page: Int, _ size: CGSize) -> Void = { _, _ in }
    /// A page is loaded again from its source.
    @ObservationIgnored var onReload: (_ page: Int) -> Void = { _ in }

    init(files: PageFiles, sizeOf: @escaping @Sendable (URL) -> CGSize?) {
        self.files = files
        self.sizeOf = sizeOf
    }

    /// Starts a chapter: forgets the last one's pages. Pages already on the device get their size right away.
    func open(_ chapterPages: [Page]) {
        for task in tasks.values { task.cancel() }
        tasks = [:]
        loads = [:]
        upscaled = [:]
        pages = chapterPages
        generation += 1
        files.prefetch([])
        guard !chapterPages.isEmpty else { return }
        let (files, sizeOf, generation) = (files, sizeOf, generation)
        tasks[-1] = Task { [weak self] in
            for (index, page) in chapterPages.enumerated() {
                let ready = await Task.detached { files.existing(page).flatMap { Self.ready($0, sizeOf) } }.value
                guard let self, self.generation == generation, !Task.isCancelled else { return }
                if let ready, loads[index] == nil { set(index, .ready(ready)) }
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
        let (files, sizeOf, generation) = (files, sizeOf, generation)
        tasks[index] = Task { [weak self] in
            let ready = await Task.detached { () -> PageImageFile? in
                guard let file = try? await files.get(page) else { return nil }
                return Self.ready(file, sizeOf)
            }.value
            guard let self, self.generation == generation, !Task.isCancelled else { return }
            tasks[index] = nil
            set(index, ready.map(PageLoad.ready) ?? .failed)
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
        loads[index] = nil
        upscaled[index] = nil
        want(index)
        onReload(index)
    }

    private func set(_ index: Int, _ load: PageLoad) {
        if case .ready(let image) = load { onSize(index, image.size) }
        loads[index] = load
    }

    private nonisolated static func ready(_ file: URL, _ sizeOf: (URL) -> CGSize?) -> PageImageFile? {
        guard let size = sizeOf(file), size.width > 0, size.height > 0 else { return nil }
        return PageImageFile(file: file, size: size)
    }
}
