import SwiftUI
import UIKit

/// Right to left and left to right: one page or spread at a time, then the end-of-chapter page.
struct PagedPages<End: View>: UIViewControllerRepresentable {
    let content: ReaderContent
    let page: Int
    let actions: ReaderActions
    let controls: PageControlsHolder
    @ViewBuilder let end: () -> End

    func makeUIViewController(context: Context) -> PagedController {
        let controller = PagedController(content: content, page: page, actions: actions)
        controls.current = controller
        return controller
    }

    func updateUIViewController(_ controller: PagedController, context: Context) {
        controls.current = controller
        controller.end = { UIHostingConfiguration { end() }.margins(.all, 0) }
        controller.update(content, page: page, actions: actions)
    }
}

final class PagedController: UIViewController, PageControls, UICollectionViewDataSource, UICollectionViewDelegateFlowLayout, UIContextMenuInteractionDelegate {
    private var content: ReaderContent
    private var actions: ReaderActions
    /// The spread on screen; `spreads.count` is the end-of-chapter page.
    private var current: Int
    private var laidOutFor = CGSize.zero
    private var pull = EdgePull()
    private var taps: ReaderTaps?
    /// Turning by a tap that is still running: quick taps count from where it will end.
    private var target: Int?
    private let glide = Glide()
    var end: () -> any UIContentConfiguration = { UIListContentConfiguration.cell() }

    private lazy var collection: UICollectionView = {
        let layout = UICollectionViewFlowLayout()
        layout.scrollDirection = .horizontal
        layout.minimumLineSpacing = 0
        layout.minimumInteritemSpacing = 0
        let view = UICollectionView(frame: .zero, collectionViewLayout: layout)
        view.isPagingEnabled = true
        view.showsHorizontalScrollIndicator = false
        view.contentInsetAdjustmentBehavior = .never
        view.alwaysBounceHorizontal = true
        // Left and right are the reading mode's here, not those of the device's language.
        view.semanticContentAttribute = .forceLeftToRight
        view.register(SpreadCell.self, forCellWithReuseIdentifier: "spread")
        view.register(UICollectionViewCell.self, forCellWithReuseIdentifier: "end")
        view.dataSource = self
        view.delegate = self
        return view
    }()

    init(content: ReaderContent, page: Int, actions: ReaderActions) {
        self.content = content
        self.actions = actions
        current = content.spreads.firstIndex { $0.contains(page) } ?? 0
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("not used") }

    override func loadView() { view = collection }

    override func viewDidLoad() {
        super.viewDidLoad()
        collection.backgroundColor = content.surround.background
        let taps = ReaderTaps(view: collection)
        taps.onSide = { [weak self] isLeft in
            guard let self else { return }
            if isLeft == content.leftIsForward { forward() } else { back() }
        }
        taps.onTap = { [weak self] in self?.actions.toggleBars() }
        taps.onDoubleTap = { [weak self] in self?.cell?.toggleZoom($0) }
        self.taps = taps
        taps.sidesTurn = content.sidesTurn
        collection.addInteraction(UIContextMenuInteraction(delegate: self))
        collection.accessibilityIdentifier = "reader.pages"
    }

    private var rightToLeft: Bool { content.mode == .rightToLeft }
    private var count: Int { content.spreads.count + 1 }
    /// Spreads run from the right in right to left: the first one is the last item.
    private func item(_ spread: Int) -> Int { rightToLeft ? count - 1 - spread : spread }
    private func spread(_ item: Int) -> Int { rightToLeft ? count - 1 - item : item }
    private var cell: SpreadCell? { collection.cellForItem(at: IndexPath(item: item(current), section: 0)) as? SpreadCell }

    func update(_ new: ReaderContent, page: Int, actions: ReaderActions) {
        let old = content
        content = new
        self.actions = actions
        taps?.sidesTurn = new.sidesTurn
        if old.surround != new.surround { collection.backgroundColor = new.surround.background }
        if old.generation != new.generation {
            current = new.spreads.firstIndex { $0.contains(page) } ?? 0
            reload()
        } else if old.spreads != new.spreads || old.mode != new.mode {
            // Paired differently (the iPad turned, a wide page showed up): stay on the same page.
            let first = old.spreads.indices.contains(current) ? old.spreads[current].first : nil
            current = first.map { first in new.spreads.firstIndex { $0.contains(first) } ?? 0 } ?? new.spreads.count
            reload()
        } else if old != new {
            for cell in collection.visibleCells { (cell as? SpreadCell)?.update(new, actions) }
        }
        // What is known about the next chapter can arrive while its page is on screen.
        for cell in collection.visibleCells where !(cell is SpreadCell) { cell.contentConfiguration = end() }
    }

    private func reload() {
        glide.stop()
        target = nil
        collection.reloadData()
        collection.layoutIfNeeded()
        jump(to: current)
        settle()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        guard collection.bounds.size != laidOutFor, collection.bounds.width > 0 else { return }
        laidOutFor = collection.bounds.size
        collection.collectionViewLayout.invalidateLayout()
        collection.layoutIfNeeded()
        jump(to: current)
        for cell in collection.visibleCells { (cell as? SpreadCell)?.update(content, actions) }
        wantAround()
    }

    private func jump(to spread: Int) {
        collection.setContentOffset(CGPoint(x: CGFloat(item(spread)) * collection.bounds.width, y: 0), animated: false)
    }

    // MARK: Turning

    func forward() { turn(1) }
    func back() { turn(-1) }

    private func turn(_ by: Int) {
        actions.turned()
        let next = (target ?? current) + by
        if next < 0 { return actions.previousChapterEnd() }
        if next >= count { return actions.nextChapter() }
        target = next
        let offset = CGPoint(x: CGFloat(item(next)) * collection.bounds.width, y: 0)
        if UIAccessibility.isReduceMotionEnabled {
            collection.setContentOffset(offset, animated: false)
            settle()
            return
        }
        glide.start(collection, to: offset) { [weak self] in self?.settle() }
        // The page counts as soon as it is turned to, so the bar and progress follow quick taps.
        if content.spreads.indices.contains(next) { actions.report(content.spreads[next].last) }
    }

    func go(to page: Int) {
        guard let spread = content.spreads.firstIndex(where: { $0.contains(page) }) else { return }
        glide.stop()
        target = nil
        current = spread
        jump(to: spread)
        settle()
    }

    /// The pages stopped: what is on screen counts.
    private func settle() {
        target = nil
        let width = max(collection.bounds.width, 1)
        current = min(max(spread(Int((collection.contentOffset.x / width).rounded())), 0), count - 1)
        if content.spreads.indices.contains(current) { actions.report(content.spreads[current].last) }
        for cell in collection.visibleCells where cell !== self.cell { (cell as? SpreadCell)?.resetZoom() }
        wantAround()
    }

    private func wantAround() {
        for spread in [current, current + 1, current - 1] where content.spreads.indices.contains(spread) {
            for page in content.spreads[spread].pages { actions.want(page) }
        }
    }

    func scrollViewDidScroll(_ scrollView: UIScrollView) { ScreenMotion.shared.moved() }

    func scrollViewWillBeginDragging(_ scrollView: UIScrollView) {
        glide.stop()
        target = nil
        pull.begin(offset: scrollView.contentOffset.x, start: 0, end: scrollView.contentSize.width - scrollView.bounds.width)
        actions.turned()
    }

    func scrollViewWillEndDragging(_ scrollView: UIScrollView, withVelocity velocity: CGPoint, targetContentOffset: UnsafeMutablePointer<CGPoint>) {
        let outcome = pull.release(offset: scrollView.contentOffset.x, start: 0, end: scrollView.contentSize.width - scrollView.bounds.width, threshold: 48)
        switch outcome {
        case .before: rightToLeft ? actions.nextChapter() : actions.previousChapterEnd()
        case .after: rightToLeft ? actions.previousChapterEnd() : actions.nextChapter()
        case nil: break
        }
    }

    func scrollViewDidEndDecelerating(_ scrollView: UIScrollView) { settle() }
    func scrollViewDidEndDragging(_ scrollView: UIScrollView, willDecelerate decelerate: Bool) { if !decelerate { settle() } }
    func scrollViewDidEndScrollingAnimation(_ scrollView: UIScrollView) { settle() }

    override func accessibilityScroll(_ direction: UIAccessibilityScrollDirection) -> Bool {
        switch direction {
        case .left: rightToLeft ? back() : forward()
        case .right: rightToLeft ? forward() : back()
        case .next, .down: forward()
        case .previous, .up: back()
        @unknown default: return false
        }
        return true
    }

    // MARK: Cells

    func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int { count }

    func collectionView(_ collectionView: UICollectionView, layout: UICollectionViewLayout, sizeForItemAt indexPath: IndexPath) -> CGSize { collectionView.bounds.size }

    func collectionView(_ collectionView: UICollectionView, cellForItemAt indexPath: IndexPath) -> UICollectionViewCell {
        let index = spread(indexPath.item)
        guard content.spreads.indices.contains(index) else {
            let cell = collectionView.dequeueReusableCell(withReuseIdentifier: "end", for: indexPath)
            cell.contentConfiguration = end()
            cell.backgroundConfiguration = .clear()
            return cell
        }
        let cell = collectionView.dequeueReusableCell(withReuseIdentifier: "spread", for: indexPath) as! SpreadCell
        cell.show(content.spreads[index], content, actions)
        for page in content.spreads[index].pages { actions.want(page) }
        return cell
    }

    // MARK: Page menu

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction, configurationForMenuAtLocation location: CGPoint) -> UIContextMenuConfiguration? {
        guard let view = cell?.page(at: collection.convert(location, to: nil)), let menu = actions.menu(view.page) else { return nil }
        return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { _ in menu }
    }

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction, willDisplayMenuFor configuration: UIContextMenuConfiguration, animator: (any UIContextMenuInteractionAnimating)?) { taps?.menuOpened() }
    func contextMenuInteraction(_ interaction: UIContextMenuInteraction, willEndFor configuration: UIContextMenuConfiguration, animator: (any UIContextMenuInteractionAnimating)?) { taps?.menuClosed() }

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction, configuration: UIContextMenuConfiguration, highlightPreviewForItemWithIdentifier identifier: any NSCopying) -> UITargetedPreview? {
        guard let view = cell?.page(at: interaction.location(in: nil)) else { return nil }
        let parameters = UIPreviewParameters()
        parameters.backgroundColor = content.surround.background
        return UITargetedPreview(view: view, parameters: parameters)
    }
}

/// One page or two side by side, which can be zoomed and moved.
final class SpreadCell: UICollectionViewCell, UIScrollViewDelegate {
    private static let maxZoom: CGFloat = 5
    private static let doubleTapZoom: CGFloat = 2.2
    /// Past this zoom a page is decoded again at its full size, if it was decoded smaller.
    private static let sharpZoom: CGFloat = 1.4

    private let scroll = UIScrollView()
    private let holder = UIView()
    private var pages: [PageContentView] = []
    private var text: UITextView?
    private var spread = Spread(first: 0)
    private var content: ReaderContent?
    private var laidOut: (sizes: [CGSize], parts: [CGRect], bounds: CGSize, scaling: PageScaling)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        scroll.delegate = self
        scroll.minimumZoomScale = 1
        scroll.maximumZoomScale = Self.maxZoom
        scroll.showsHorizontalScrollIndicator = false
        scroll.showsVerticalScrollIndicator = false
        scroll.contentInsetAdjustmentBehavior = .never
        scroll.decelerationRate = .fast
        scroll.semanticContentAttribute = .forceLeftToRight
        scroll.addSubview(holder)
        contentView.addSubview(scroll)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("not used") }

    override func prepareForReuse() {
        super.prepareForReuse()
        for page in pages { page.clear() }
        text?.removeFromSuperview()
        text = nil
        laidOut = nil
        scroll.zoomScale = 1
    }

    func show(_ spread: Spread, _ content: ReaderContent, _ actions: ReaderActions) {
        self.spread = spread
        laidOut = nil
        update(content, actions)
    }

    func update(_ content: ReaderContent, _ actions: ReaderActions) {
        self.content = content
        while pages.count < spread.pages.count {
            let page = PageContentView()
            holder.addSubview(page)
            pages.append(page)
        }
        for (index, view) in pages.enumerated() {
            view.isHidden = index >= spread.pages.count
            view.ink = content.surround.text
            view.accent = content.surround.accent
            view.onRetry = actions.retry
            view.onBroken = actions.broken
        }
        if content.pages.indices.contains(spread.first), content.pages[spread.first].url == nil {
            showText(content.pages[spread.first].text ?? "", content.surround)
        }
        layout()
    }

    /// A page of text (author's notes).
    private func showText(_ string: String, _ surround: Surround) {
        for page in pages { page.isHidden = true }
        let view = text ?? UITextView()
        view.text = string
        view.font = .preferredFont(forTextStyle: .body)
        view.adjustsFontForContentSizeCategory = true
        view.textColor = surround.text
        view.backgroundColor = .clear
        view.isEditable = false
        // Text that can be selected keeps the taps that turn pages for itself.
        view.isSelectable = false
        if text == nil { contentView.addSubview(view) }
        text = view
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        layout()
    }

    private func layout() {
        guard let content, bounds.width > 0 else { return }
        if let text {
            let margin = max(24, (bounds.width - 640) / 2)
            text.frame = bounds
            text.textContainerInset = UIEdgeInsets(top: safeAreaInsets.top + 72, left: margin, bottom: 96, right: margin)
        }
        // A page that isn't loaded yet holds the place of a usual one.
        let sizes = spread.pages.map { content.size($0) ?? CGSize(width: 2, height: 3) }
        let parts = spread.pages.map(content.part)
        if laidOut?.sizes != sizes || laidOut?.parts != parts || laidOut?.bounds != bounds.size || laidOut?.scaling != content.scaling {
            laidOut = (sizes, parts, bounds.size, content.scaling)
            scroll.zoomScale = 1
            scroll.frame = bounds
            let rightToLeft = content.mode == .rightToLeft
            let bands = SpreadLayout.bands(parts)
            let height = SpreadLayout.height(of: sizes, bands: bands, in: bounds.size, scaling: content.scaling, displayScale: traitCollection.displayScale)
            let frames = SpreadLayout.frames(of: sizes, bands: bands, height: height, rightToLeft: rightToLeft)
            holder.frame = CGRect(x: 0, y: 0, width: frames.map(\.maxX).max() ?? 0, height: height)
            for (view, frame) in zip(pages, frames) { view.frame = frame }
            scroll.contentSize = holder.frame.size
            center()
            // A page wider than the screen starts on the side reading starts from.
            let left = rightToLeft ? max(0, scroll.contentSize.width - scroll.bounds.width) : 0
            scroll.contentOffset = CGPoint(x: left - scroll.contentInset.left, y: -scroll.contentInset.top)
        }
        draw()
    }

    private func draw() {
        guard let content else { return }
        let sharp = scroll.zoomScale > Self.sharpZoom
        for (view, page) in zip(pages, spread.pages) where content.pages.indices.contains(page) && content.pages[page].url != nil {
            view.show(page: page, load: content.loads[page], image: content.image(page), part: content.part(page), width: view.bounds.width * traitCollection.displayScale * (sharp ? Self.maxZoom : 1))
        }
    }

    /// Content smaller than the screen sits in its middle.
    private func center() {
        let x = max(0, (scroll.bounds.width - scroll.contentSize.width) / 2), y = max(0, (scroll.bounds.height - scroll.contentSize.height) / 2)
        scroll.contentInset = UIEdgeInsets(top: y, left: x, bottom: y, right: x)
    }

    func viewForZooming(in scrollView: UIScrollView) -> UIView? { text == nil ? holder : nil }
    func scrollViewDidScroll(_ scrollView: UIScrollView) { ScreenMotion.shared.moved() }
    func scrollViewDidZoom(_ scrollView: UIScrollView) {
        ScreenMotion.shared.moved()
        center()
    }
    func scrollViewDidEndZooming(_ scrollView: UIScrollView, with view: UIView?, atScale scale: CGFloat) { draw() }

    func resetZoom() { if scroll.zoomScale != 1 { scroll.zoomScale = 1 } }

    /// Double tap: in at the finger, or back out.
    func toggleZoom(_ tap: UITapGestureRecognizer) {
        if scroll.zoomScale > 1.01 { return scroll.setZoomScale(1, animated: true) }
        let point = tap.location(in: holder)
        let size = CGSize(width: scroll.bounds.width / Self.doubleTapZoom, height: scroll.bounds.height / Self.doubleTapZoom)
        scroll.zoom(to: CGRect(x: point.x - size.width / 2, y: point.y - size.height / 2, width: size.width, height: size.height), animated: true)
    }

    /// The page under a place in the window.
    func page(at point: CGPoint) -> PageContentView? {
        pages.first { !$0.isHidden && $0.convert($0.bounds, to: nil).contains(point) }
    }
}
