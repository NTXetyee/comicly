import Foundation

/// What the paged modes show at once: one page, or two side by side.
struct Spread: Hashable, Sendable {
    let first: Int
    var second: Int?

    var last: Int { second ?? first }
    var pages: [Int] { second.map { [first, $0] } ?? [first] }
    func contains(_ page: Int) -> Bool { page == first || page == second }
}

enum SpreadLayout {
    /// Pairs pages: the first page (cover) alone, then two by two. A page in `alone` (wide, or text)
    /// stands alone, and so does the page before it.
    static func spreads(count: Int, double: Bool, alone: Set<Int>) -> [Spread] {
        var result: [Spread] = []
        var i = 0
        while i < count {
            let pair = double && i > 0 && i + 1 < count && !alone.contains(i) && !alone.contains(i + 1)
            result.append(Spread(first: i, second: pair ? i + 1 : nil))
            i += pair ? 2 : 1
        }
        return result
    }

    /// Height a page of a spread is drawn at. Pages of a spread share it; widths follow their own proportions.
    static func height(of pages: [CGSize], in viewport: CGSize, scaling: PageScaling, displayScale: CGFloat) -> CGFloat {
        let aspect = pages.reduce(0) { $0 + $1.width / max($1.height, 1) }
        guard aspect > 0 else { return viewport.height }
        return switch scaling {
        case .fitWidth: viewport.width / aspect
        case .fitHeight: viewport.height
        case .original: (pages.map(\.height).max() ?? viewport.height) / displayScale
        case .fitScreen: min(viewport.height, viewport.width / aspect)
        }
    }

    /// Where each page of a spread goes, in the pages' order, in a box that starts at 0,0.
    static func frames(of pages: [CGSize], height: CGFloat, rightToLeft: Bool) -> [CGRect] {
        var x: CGFloat = 0
        let placed = (rightToLeft ? pages.reversed() : pages).map { size -> CGRect in
            let width = height * size.width / max(size.height, 1)
            defer { x += width }
            return CGRect(x: x, y: 0, width: width, height: height)
        }
        return rightToLeft ? placed.reversed() : placed
    }

    /// Height for a page that isn't loaded yet, from the pages known so far (a manga page's 3:2 until then).
    static func estimatedHeight(known: [CGSize], width: CGFloat) -> CGFloat {
        let ratios = known.filter { $0.width > 0 }.map { $0.height / $0.width }
        let ratio = ratios.isEmpty ? 1.5 : ratios.reduce(0, +) / CGFloat(ratios.count)
        return max(1, (width * ratio).rounded())
    }

    /// Two pages side by side: Settings › Page layout, and for Auto a window with room for two.
    static func isDouble(_ layout: PageLayout, roomForTwo: Bool) -> Bool {
        switch layout {
        case .single: false
        case .double: true
        case .auto: roomForTwo
        }
    }

    /// An iPad in landscape, also the mini; not an iPhone on its side, nor half a screen.
    static func roomForTwo(_ window: CGSize) -> Bool { window.width > window.height && window.height >= 600 }
}

/// Where the pages of the strip modes are, top to bottom. Pages without a size yet hold an estimated place.
struct StripLayout: Equatable, Sendable {
    struct Item: Equatable, Sendable {
        var top: CGFloat
        var height: CGFloat
        var known: Bool
        var bottom: CGFloat { top + height }
    }

    private(set) var items: [Item] = []
    /// Where the end-of-chapter block starts.
    private(set) var end: CGFloat = 0

    /// `heights[i]` is nil while a page's size isn't known.
    init(heights: [CGFloat?], estimate: CGFloat, gap: CGFloat, top: CGFloat) {
        var y = top
        for (i, height) in heights.enumerated() {
            let item = Item(top: y, height: height ?? estimate, known: height != nil)
            items.append(item)
            y = item.bottom + (i < heights.count - 1 ? gap : 0)
        }
        end = y
    }

    /// The page at a height; the nearest one between and outside them.
    func page(at y: CGFloat) -> Int? {
        guard !items.isEmpty else { return nil }
        var low = 0, high = items.count - 1
        while low < high {
            let mid = (low + high + 1) / 2
            if items[mid].top <= y { low = mid } else { high = mid - 1 }
        }
        return low
    }

    /// How far to move the view when sizes became known, so that what is on screen stays where it is:
    /// the page at the screen's top edge keeps its place, by its bottom while its own height was a guess.
    func shift(to new: StripLayout, viewTop: CGFloat) -> CGFloat {
        guard items.count == new.items.count, let page = page(at: viewTop) else { return 0 }
        let old = items[page], now = new.items[page]
        if !old.known, now.known, viewTop > old.top { return now.bottom - old.bottom }
        return now.top - old.top
    }
}
