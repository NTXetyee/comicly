import SwiftUI
import UIKit

/// What taps, keys and the slider do to the pages, whichever mode shows them.
@MainActor
protocol PageControls: AnyObject {
    func forward()
    func back()
    func go(to page: Int)
}

/// Lets the reader's bars and keys reach the pages on screen.
@MainActor
final class PageControlsHolder {
    weak var current: (any PageControls)?
}

/// Colors around the pages (Settings › Reader › Background) and of what is written on them.
struct Surround: Equatable {
    let background: UIColor
    let text: UIColor
    let accent: UIColor
}

/// What both kinds of page views are given: everything about the open chapter they show.
struct ReaderContent: Equatable {
    var generation: Int
    var mode: ReadingMode
    var pages: [Page]
    var spreads: [Spread]
    var loads: [Int: PageLoad]
    var upscaled: [Int: PageImageFile]
    /// Pages that are shown without their margins.
    var parts: [Int: CGRect]
    var scaling: PageScaling
    var gaps: Bool
    /// Taps on the sides turn the page, and which side goes forward.
    var sidesTurn: Bool
    var leftIsForward: Bool
    var surround: Surround
    /// Room for the reader's top bar above the first page of a strip.
    var topInset: CGFloat

    func image(_ page: Int) -> PageImageFile? {
        guard case .ready(let own) = loads[page] else { return nil }
        return upscaled[page] ?? own
    }

    func part(_ page: Int) -> CGRect { parts[page] ?? PagePart.whole }

    /// The size of what is shown, in the page's own pixels.
    func size(_ page: Int) -> CGSize? {
        if case .ready(let own) = loads[page] { return PagePart.size(part(page), of: own.size) }
        return nil
    }
}

/// What the page views tell the reader.
struct ReaderActions {
    var report: (Int) -> Void
    var want: (Int) -> Void
    var retry: (Int) -> Void
    var broken: (Int, PageImageFile) -> Void
    var nextChapter: () -> Void
    var previousChapterEnd: () -> Void
    /// The user started turning (not the slider).
    var turned: () -> Void
    var toggleBars: () -> Void
    /// The page's menu; nil when there is nothing to offer.
    var menu: (Int) -> UIMenu?
}

/// Taps on the reader. A tap on a side that turns the page counts at once; elsewhere a tap waits to see whether it is a
/// double tap.
@MainActor
final class ReaderTaps: NSObject, UIGestureRecognizerDelegate {
    private let side = UITapGestureRecognizer()
    private let middle = UITapGestureRecognizer()
    private let double = UITapGestureRecognizer()

    var sidesTurn = true
    /// The page's menu is open. The tap that closes it is only for that.
    private var menuIsOpen = false
    var onSide: (_ isLeft: Bool) -> Void = { _ in }
    var onTap: () -> Void = {}
    var onDoubleTap: (UITapGestureRecognizer) -> Void = { _ in }

    init(view: UIView) {
        super.init()
        double.numberOfTapsRequired = 2
        middle.require(toFail: double)
        side.addTarget(self, action: #selector(sideTapped))
        middle.addTarget(self, action: #selector(middleTapped))
        double.addTarget(self, action: #selector(doubleTapped))
        for recognizer in [side, middle, double] {
            recognizer.delegate = self
            view.addGestureRecognizer(recognizer)
        }
    }

    func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        // Buttons on a page (Try again, Continue) are theirs.
        if touch.view is UIControl || menuIsOpen { return false }
        guard let view = recognizer.view?.window else { return false }
        let x = touch.location(in: view).x / max(view.bounds.width, 1)
        let onSide = sidesTurn && (x < 1 / 3 || x > 2 / 3)
        return (recognizer === side) == onSide
    }

    func menuOpened() { menuIsOpen = true }

    func menuClosed() {
        Task {
            try? await Task.sleep(for: .milliseconds(300))
            menuIsOpen = false
        }
    }

    @objc private func sideTapped() {
        guard let window = side.view?.window else { return }
        onSide(side.location(in: window).x < window.bounds.midX)
    }

    @objc private func middleTapped() { onTap() }
    @objc private func doubleTapped() { onDoubleTap(double) }
}

/// Swiping on past the first or last page moves to the previous or next chapter. Only a swipe that starts there counts:
/// one that scrolled anything on its way to the end stops at the end.
struct EdgePull {
    private var startedAtStart = false
    private var startedAtEnd = false

    mutating func begin(offset: CGFloat, start: CGFloat, end: CGFloat) {
        startedAtStart = offset <= start + 1
        startedAtEnd = offset >= end - 1
    }

    enum Outcome { case before, after }

    func release(offset: CGFloat, start: CGFloat, end: CGFloat, threshold: CGFloat) -> Outcome? {
        if startedAtStart, offset < start - threshold { return .before }
        if startedAtEnd, offset > end + threshold { return .after }
        return nil
    }
}

/// Scrolls in a fifth of a second. The system's own animation feels slow when tapping through pages, and animating a
/// scroll view as a view drops the page that is leaving right away.
@MainActor
final class Glide: NSObject {
    private var link: CADisplayLink?
    private weak var scroll: UIScrollView?
    private var from = CGPoint.zero
    private var to = CGPoint.zero
    private var began: CFTimeInterval = 0
    private var done: () -> Void = {}
    private let duration: CFTimeInterval = 0.2

    func start(_ scroll: UIScrollView, to target: CGPoint, done: @escaping () -> Void) {
        stop()
        // Ends a scroll that is still slowing down.
        scroll.setContentOffset(scroll.contentOffset, animated: false)
        (self.scroll, from, to, began, self.done) = (scroll, scroll.contentOffset, target, CACurrentMediaTime(), done)
        let link = CADisplayLink(target: self, selector: #selector(step))
        link.add(to: .main, forMode: .common)
        self.link = link
    }

    func stop() {
        link?.invalidate()
        link = nil
    }

    @objc private func step(_ link: CADisplayLink) {
        guard let scroll else { return stop() }
        let t = min(max((link.targetTimestamp - began) / duration, 0), 1), eased = 1 - pow(1 - t, 3)
        scroll.contentOffset = CGPoint(x: from.x + (to.x - from.x) * eased, y: from.y + (to.y - from.y) * eased)
        if t >= 1 {
            stop()
            done()
        }
    }
}
