import SwiftUI
import UIKit

/// Vertical and long strip: every page under the other, then the end-of-chapter block.
struct StripPages<End: View>: UIViewControllerRepresentable {
    let content: ReaderContent
    let page: Int
    let actions: ReaderActions
    let controls: PageControlsHolder
    @ViewBuilder let end: () -> End

    func makeUIViewController(context: Context) -> StripController {
        let controller = StripController(content: content, page: page, actions: actions, end: UIHostingController(rootView: AnyView(end())))
        controls.current = controller
        return controller
    }

    func updateUIViewController(_ controller: StripController, context: Context) {
        controls.current = controller
        controller.end.rootView = AnyView(end())
        controller.update(content, page: page, actions: actions)
    }
}

final class StripController: UIViewController, PageControls, UIScrollViewDelegate, UIContextMenuInteractionDelegate {
    private static let maxWidth: CGFloat = 900
    private static let maxZoom: CGFloat = 5

    private var content: ReaderContent
    private var actions: ReaderActions
    let end: UIHostingController<AnyView>

    private let scroll = UIScrollView()
    private let holder = UIView()
    private var layout = StripLayout(heights: [], estimate: 1, gap: 0, top: 0)
    private var views: [Int: PageContentView] = [:]
    private var spare: [PageContentView] = []
    private var texts: [Int: UILabel] = [:]
    /// The page to show once there is a size to lay it out for.
    private var wanted: Int?
    private var laidOutFor = CGSize.zero
    /// Counts once the user scrolled, so opening a chapter or using the slider doesn't slide on to the next page.
    private var scrolled = false
    private var pull = EdgePull()
    private var taps: ReaderTaps?
    private let glide = Glide()

    init(content: ReaderContent, page: Int, actions: ReaderActions, end: UIHostingController<AnyView>) {
        self.content = content
        self.actions = actions
        self.end = end
        wanted = page
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("not used") }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = content.surround.background
        scroll.delegate = self
        scroll.contentInsetAdjustmentBehavior = .never
        scroll.showsHorizontalScrollIndicator = false
        scroll.alwaysBounceVertical = true
        scroll.maximumZoomScale = Self.maxZoom
        scroll.scrollsToTop = false
        scroll.frame = view.bounds
        scroll.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(scroll)
        scroll.addSubview(holder)
        end.view.backgroundColor = .clear
        end.sizingOptions = .intrinsicContentSize
        addChild(end)
        holder.addSubview(end.view)
        end.didMove(toParent: self)

        let taps = ReaderTaps(view: scroll)
        // In the strip every tap shows or hides the bars.
        taps.sidesTurn = false
        taps.onTap = { [weak self] in self?.actions.toggleBars() }
        taps.onDoubleTap = { [weak self] in self?.toggleZoom($0) }
        self.taps = taps
        scroll.addInteraction(UIContextMenuInteraction(delegate: self))
        scroll.accessibilityIdentifier = "reader.strip"
    }

    // MARK: Layout

    private var width: CGFloat { min(scroll.bounds.width, Self.maxWidth) }

    private func heights() -> [CGFloat?] {
        content.pages.indices.map { index in
            if content.pages[index].url == nil { return textHeight(index) }
            return content.size(index).map { max(1, (width * $0.height / max($0.width, 1)).rounded()) }
        }
    }

    private func textHeight(_ index: Int) -> CGFloat {
        let label = texts[index] ?? UILabel()
        if texts[index] == nil {
            label.numberOfLines = 0
            label.font = .preferredFont(forTextStyle: .body)
            label.text = content.pages[index].text
            holder.addSubview(label)
            texts[index] = label
        }
        label.textColor = content.surround.text
        return label.sizeThatFits(CGSize(width: min(width - 48, 640), height: .greatestFiniteMagnitude)).height + 64
    }

    private func newLayout() -> StripLayout {
        let known = content.loads.keys.compactMap(content.size)
        // Vertical always has gaps: that is what tells it from long strip.
        let gap: CGFloat = content.mode == .vertical || content.gaps ? 12 : 0
        return StripLayout(heights: heights(), estimate: SpreadLayout.estimatedHeight(known: known, width: width), gap: gap, top: content.topInset)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        guard scroll.bounds.size != laidOutFor, scroll.bounds.width > 0 else { return }
        let old = laidOutFor
        // The page at the top keeps its place when the iPad turns.
        let place = old == .zero ? nil : self.place
        laidOutFor = scroll.bounds.size
        scroll.zoomScale = 1
        lay(newLayout())
        if let place, layout.items.indices.contains(place.page) {
            let item = layout.items[place.page]
            scroll.contentOffset.y = clamped(item.top + item.height * place.part)
        }
        if let wanted {
            self.wanted = nil
            show(wanted)
        }
        fill()
    }

    /// The page at the top of the screen, and how much of it is above.
    private var place: (page: Int, part: CGFloat)? {
        let top = scroll.contentOffset.y / scroll.zoomScale
        guard let page = layout.page(at: top) else { return nil }
        let item = layout.items[page]
        return (page, (top - item.top) / max(item.height, 1))
    }

    private var maxOffset: CGFloat { max(0, scroll.contentSize.height - scroll.bounds.height) }
    private func clamped(_ y: CGFloat) -> CGFloat { min(max(y, 0), maxOffset) }

    private func lay(_ new: StripLayout) {
        layout = new
        let zoom = scroll.zoomScale
        let endHeight = max(end.view.intrinsicContentSize.height, scroll.bounds.height * 0.6)
        let size = CGSize(width: scroll.bounds.width, height: new.end + endHeight)
        holder.bounds = CGRect(origin: .zero, size: size)
        holder.center = CGPoint(x: size.width * zoom / 2, y: size.height * zoom / 2)
        scroll.contentSize = CGSize(width: size.width * zoom, height: size.height * zoom)
        end.view.frame = CGRect(x: 0, y: new.end, width: size.width, height: endHeight)
        for (index, view) in views { view.frame = frame(index) }
        for (index, label) in texts where new.items.indices.contains(index) {
            let width = min(self.width - 48, 640)
            label.frame = CGRect(x: (size.width - width) / 2, y: new.items[index].top + 32, width: width, height: new.items[index].height - 64)
        }
    }

    private func frame(_ index: Int) -> CGRect {
        let item = layout.items[index]
        return CGRect(x: (scroll.bounds.width - width) / 2, y: item.top, width: width, height: item.height)
    }

    func update(_ new: ReaderContent, page: Int, actions: ReaderActions) {
        let old = content
        content = new
        self.actions = actions
        guard isViewLoaded else { return }
        if old.surround != new.surround { view.backgroundColor = new.surround.background }
        if old.generation != new.generation {
            glide.stop()
            for view in views.values { recycle(view) }
            views = [:]
            for label in texts.values { label.removeFromSuperview() }
            texts = [:]
            scrolled = false
            wanted = page
            laidOutFor = .zero
            view.setNeedsLayout()
            return
        }
        guard old != new, laidOutFor != .zero else { return }
        let next = newLayout()
        if next != layout {
            // What is on screen stays where it is when a page above gets its real height.
            let shift = layout.shift(to: next, viewTop: scroll.contentOffset.y / scroll.zoomScale) * scroll.zoomScale
            lay(next)
            if shift != 0 { scroll.contentOffset.y += shift }
        }
        fill()
    }

    /// Puts views where pages are near the screen, and takes them from where none are.
    private func fill() {
        guard !layout.items.isEmpty, laidOutFor != .zero else { return }
        let zoom = scroll.zoomScale
        let screen = CGRect(x: 0, y: scroll.contentOffset.y / zoom, width: 1, height: scroll.bounds.height / zoom)
        let near = (screen.minY - screen.height * 0.5)...(screen.maxY + screen.height * 1.5)
        let first = layout.page(at: near.lowerBound) ?? 0
        var last = first
        while last + 1 < layout.items.count, layout.items[last + 1].top < near.upperBound { last += 1 }
        for (index, view) in views where index < first || index > last {
            recycle(view)
            views[index] = nil
        }
        // The page on screen is asked for first.
        let middle = layout.page(at: screen.midY) ?? first
        for index in (first...last).sorted(by: { abs($0 - middle) < abs($1 - middle) }) where content.pages[index].url != nil {
            actions.want(index)
            let view = views[index] ?? spare.popLast() ?? PageContentView()
            if views[index] == nil {
                views[index] = view
                view.isHidden = false
                holder.insertSubview(view, at: 0)
                view.frame = frame(index)
            }
            view.ink = content.surround.text
            view.accent = content.surround.accent
            view.onRetry = actions.retry
            view.onBroken = actions.broken
            view.show(page: index, load: content.loads[index], image: content.image(index), part: content.part(index), width: width * traitCollection.displayScale * (zoom > 1.4 ? min(zoom, 3) : 1))
        }
    }

    private func recycle(_ view: PageContentView) {
        view.clear()
        view.isHidden = true
        spare.append(view)
    }

    // MARK: Moving

    private func show(_ page: Int) {
        guard layout.items.indices.contains(page) else { return }
        // Page 1 starts under the bar's room; the others at the screen's top.
        let y = page == 0 ? 0 : layout.items[page].top
        scroll.setContentOffset(CGPoint(x: scroll.contentOffset.x, y: clamped(y * scroll.zoomScale)), animated: false)
    }

    func go(to page: Int) {
        glide.stop()
        scrolled = false
        actions.report(page)
        show(page)
        fill()
    }

    func forward() { move(1) }
    func back() { move(-1) }

    private func move(_ direction: CGFloat) {
        actions.turned()
        scrolled = true
        let y = scroll.contentOffset.y
        if direction > 0, y >= maxOffset - 1 { return actions.nextChapter() }
        if direction < 0, y <= 1 { return actions.previousChapterEnd() }
        glide.start(scroll, to: CGPoint(x: scroll.contentOffset.x, y: clamped(y + direction * scroll.bounds.height * 0.85))) { [weak self] in self?.fill() }
    }

    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        ScreenMotion.shared.moved()
        fill()
        guard scrolled, !layout.items.isEmpty else { return }
        // The page on screen is the last one that starts above the middle.
        let atEnd = scrollView.contentOffset.y >= maxOffset - 1
        let middle = (scrollView.contentOffset.y + scrollView.bounds.height / 2) / scrollView.zoomScale
        if let page = atEnd ? layout.items.count - 1 : layout.page(at: middle) { actions.report(page) }
    }

    func scrollViewWillBeginDragging(_ scrollView: UIScrollView) {
        glide.stop()
        scrolled = true
        pull.begin(offset: scrollView.contentOffset.y, start: 0, end: maxOffset)
        actions.turned()
    }

    func scrollViewWillEndDragging(_ scrollView: UIScrollView, withVelocity velocity: CGPoint, targetContentOffset: UnsafeMutablePointer<CGPoint>) {
        switch pull.release(offset: scrollView.contentOffset.y, start: 0, end: maxOffset, threshold: 72) {
        case .before: actions.previousChapterEnd()
        case .after: actions.nextChapter()
        case nil: break
        }
    }

    // MARK: Zoom

    func viewForZooming(in scrollView: UIScrollView) -> UIView? { holder }
    func scrollViewDidZoom(_ scrollView: UIScrollView) { ScreenMotion.shared.moved() }
    func scrollViewDidEndZooming(_ scrollView: UIScrollView, with view: UIView?, atScale scale: CGFloat) { fill() }

    private func toggleZoom(_ tap: UITapGestureRecognizer) {
        if scroll.zoomScale > 1.01 { return scroll.setZoomScale(1, animated: true) }
        let point = tap.location(in: holder), zoom: CGFloat = 2.2
        let size = CGSize(width: scroll.bounds.width / zoom, height: scroll.bounds.height / zoom)
        scroll.zoom(to: CGRect(x: point.x - size.width / 2, y: point.y - size.height / 2, width: size.width, height: size.height), animated: true)
    }

    // MARK: Page menu

    private func pageView(_ point: CGPoint) -> PageContentView? {
        views.values.first { $0.convert($0.bounds, to: nil).contains(point) }
    }

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction, configurationForMenuAtLocation location: CGPoint) -> UIContextMenuConfiguration? {
        guard let view = pageView(scroll.convert(location, to: nil)), let menu = actions.menu(view.page) else { return nil }
        return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { _ in menu }
    }

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction, willDisplayMenuFor configuration: UIContextMenuConfiguration, animator: (any UIContextMenuInteractionAnimating)?) { taps?.menuOpened() }
    func contextMenuInteraction(_ interaction: UIContextMenuInteraction, willEndFor configuration: UIContextMenuConfiguration, animator: (any UIContextMenuInteractionAnimating)?) { taps?.menuClosed() }

    /// Only the part on screen is lifted: a strip page can be many screens tall.
    func contextMenuInteraction(_ interaction: UIContextMenuInteraction, configuration: UIContextMenuConfiguration, highlightPreviewForItemWithIdentifier identifier: any NSCopying) -> UITargetedPreview? {
        let parameters = UIPreviewParameters()
        parameters.backgroundColor = .clear
        return UITargetedPreview(view: view, parameters: parameters)
    }
}
