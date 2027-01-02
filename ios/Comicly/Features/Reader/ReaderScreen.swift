import SwiftUI
import UIKit

/// The reader (R1–R7), over everything. Tap the sides to turn, the middle for the bars; swiping turns too; in the strip
/// modes every tap shows or hides the bars. Pinch or double-tap zooms. A long press opens the page's menu.
struct ReaderScreen: View {
    let request: ReaderRequest
    /// Whether the title's page comes next.
    let onClose: (_ toTitle: Bool) -> Void
    @Environment(AppServices.self) var services
    @State var model: ReaderModel?

    var body: some View {
        Group {
            if let model {
                ReaderView(model: model, onClose: onClose)
            } else {
                Color.black.ignoresSafeArea()
            }
        }
        .onAppear {
            if model == nil {
                model = ReaderModel(client: services.client, request: request, files: services.pages, sizeOf: imageSize, partOf: pagePart, upscaler: services.upscaler)
            }
        }
    }
}

struct ReaderView: View {
    @Bindable var model: ReaderModel
    /// Whether the title's page comes next.
    let onClose: (_ toTitle: Bool) -> Void
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @Environment(\.scenePhase) var scenePhase
    @State var showsBars = true
    @State var showsSettings = false
    @State var showsChapters = false
    @State var comparing: Int?
    @State var export = PageExport()
    @State var controls = PageControlsHolder()
    @State var next: ReaderChapterRow?
    /// The largest seen: hiding the status bar must not move the strip.
    @State var topSafeArea: CGFloat = 0
    @FocusState var isFocused: Bool

    var surround: Surround { palette.surround(model.settings.readerBackground) }
    /// A chapter that didn't load keeps the bars: they are the way out.
    var barsShown: Bool { showsBars || model.pages.isEmpty }

    var body: some View {
        GeometryReader { window in
            ZStack {
                Color(uiColor: surround.background).ignoresSafeArea()
                pages(topInset: max(topSafeArea, window.safeAreaInsets.top) + 60).ignoresSafeArea()
                VStack(spacing: 0) {
                    if barsShown { ReaderTopBar(model: model, showsChapters: $showsChapters, showsSettings: $showsSettings) }
                    Spacer(minLength: 0)
                    if barsShown {
                        if !model.pages.isEmpty { ReaderBottomBar(model: model, controls: controls) }
                    } else if let chapter = model.chapter, !model.pages.isEmpty {
                        ReaderChip(text: "\(chapter.shortName) · \(100 * (model.page + 1) / model.pages.count)%").frame(maxWidth: .infinity, alignment: .trailing)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .animation(.easeOut(duration: 0.12), value: barsShown)
                .accessibilityHidden(comparing != nil)
                if let comparing {
                    CompareView(page: comparing, store: model.store, title: compareTitle) { self.comparing = nil }
                }
            }
            .onChange(of: window.safeAreaInsets.top, initial: true) { _, top in topSafeArea = max(topSafeArea, top) }
            .onChange(of: window.size, initial: true) { _, size in
                let insets = window.safeAreaInsets
                model.setRoomForTwo(SpreadLayout.roomForTwo(CGSize(width: size.width + insets.leading + insets.trailing, height: size.height + insets.top + insets.bottom)))
            }
        }
        .statusBarHidden(!barsShown || comparing != nil)
        .persistentSystemOverlays(barsShown ? .automatic : .hidden)
        .focusable()
        .focused($isFocused)
        .focusEffectDisabled()
        .onKeyPress(phases: .down, action: key)
        .onAppear {
            isFocused = true
            UIApplication.shared.isIdleTimerDisabled = model.settings.keepScreenOn
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            model.flush()
        }
        .onChange(of: model.settings.keepScreenOn) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onChange(of: scenePhase) { _, phase in if phase != .active { model.flush() } }
        .onChange(of: services.upscaler.status) { model.upscalerChanged() }
        .onChange(of: model.isClosed) { _, closed in if closed { onClose(model.leadsToTitle) } }
        .task(id: model.next?.key) {
            next = nil
            guard let key = model.next?.key else { return }
            next = await model.chapterRows().first { $0.id == key }
        }
        .alert("Mark as completed?", isPresented: Binding(get: { model.askCompleted != nil }, set: { _ in })) {
            Button("Mark as completed") { model.answerCompleted(true) }
            Button("Not now", role: .cancel) { model.answerCompleted(false) }
            Button("Don’t ask again") { model.stopAskingCompleted() }
        } message: {
            CompletedQuestion(model: model)
        }
        .pageExport(export)
        .accessibilityAction(.escape) { model.close() }
        .accessibilityAction(.magicTap) { showsBars.toggle() }
    }

    var compareTitle: String {
        guard let choice = model.upscale.choice, let used = model.upscale.model else { return "" }
        return "\(used == .anime4K ? "Anime4K" : "AnimeVideo v3") · \(choice.scale)×"
    }

    @ViewBuilder
    func pages(topInset: CGFloat) -> some View {
        if let error = model.errorMessage {
            VStack(spacing: 16) {
                Text(error).font(.body).foregroundStyle(Color(uiColor: surround.text)).multilineTextAlignment(.center)
                Button("Try again") { model.retry() }.buttonStyle(.bordered).buttonBorderShape(.capsule).tint(Color(uiColor: surround.accent))
            }
            .frame(maxWidth: 420, maxHeight: .infinity)
            .padding(32)
        } else if model.isLoading {
            SlowSpinner(color: Color(uiColor: surround.accent)).frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if model.mode.isPaged {
            PagedPages(content: content(topInset), page: model.page, actions: actions, controls: controls) { end }
        } else {
            StripPages(content: content(topInset), page: model.page, actions: actions, controls: controls) { end }
        }
    }

    var end: some View {
        ChapterEnd(finished: model.chapter, next: model.next, state: next, surround: surround, onContinue: model.nextChapter, onReturn: model.returnToTitle)
    }

    func content(_ topInset: CGFloat) -> ReaderContent {
        let settings = model.settings
        return ReaderContent(
            generation: model.generation, mode: model.mode, pages: model.pages, spreads: model.spreads, loads: model.store.loads, upscaled: model.store.upscaled, parts: model.store.parts,
            scaling: settings.pageScaling, gaps: settings.stripGaps, sidesTurn: settings.tapZones != .off,
            leftIsForward: (model.mode == .rightToLeft) != settings.invertTapZones, surround: surround, topInset: topInset
        )
    }

    var actions: ReaderActions {
        ReaderActions(
            // A turn is reported while the views lay themselves out: the state changes right after.
            report: { page in Task { model.report(page) } },
            want: { page in Task { model.store.want(page) } },
            retry: { model.store.reload($0) },
            broken: { page, image in if !model.store.dropUpscaled(page, image: image) { model.store.fail(page) } },
            nextChapter: { model.nextChapter() },
            previousChapterEnd: { model.previousChapterEnd() },
            turned: { if model.settings.hideBars, showsBars { showsBars = false } },
            toggleBars: { showsBars.toggle() },
            menu: menu
        )
    }

    /// R7: what can be done with one page.
    func menu(_ page: Int) -> UIMenu? {
        guard let image = model.store.image(page) else { return nil }
        let name = [model.mangaTitle, model.chapter?.displayName ?? "", String(format: "%03d", page + 1)].filter { !$0.isEmpty }.joined(separator: " - ")
        var items = [
            UIAction(title: String(localized: "Save image"), image: UIImage(systemName: "square.and.arrow.down")) { _ in export.save(image.file) },
            UIAction(title: String(localized: "Share"), image: UIImage(systemName: "square.and.arrow.up")) { _ in export.share(image.file, name: name) },
            UIAction(title: String(localized: "Copy"), image: UIImage(systemName: "doc.on.doc")) { _ in export.copy(image.file) },
        ]
        if model.store.isUpscaled(page) {
            items.append(UIAction(title: String(localized: "Compare"), image: UIImage(systemName: "rectangle.split.2x1")) { _ in comparing = page })
        }
        // A downloaded page has nowhere to load again from.
        if model.pages[page].url?.hasPrefix("file:") == false {
            items.append(UIAction(title: String(localized: "Reload page"), image: UIImage(systemName: "arrow.clockwise")) { _ in
                PageDecoder.shared.forget()
                model.store.reload(page)
            })
        }
        return UIMenu(title: String(localized: "Page \(page + 1)"), children: items)
    }

    func key(_ press: KeyPress) -> KeyPress.Result {
        guard comparing == nil, !model.pages.isEmpty else {
            if press.key == .escape { comparing == nil ? model.close() : (comparing = nil) }
            return press.key == .escape ? .handled : .ignored
        }
        let rightToLeft = model.mode == .rightToLeft
        switch press.key {
        case .leftArrow: rightToLeft ? controls.current?.forward() : controls.current?.back()
        case .rightArrow: rightToLeft ? controls.current?.back() : controls.current?.forward()
        case .downArrow, .space, .pageDown: controls.current?.forward()
        case .upArrow, .pageUp: controls.current?.back()
        case .escape: model.close()
        case "[": model.previousChapter()
        case "]": model.nextChapter()
        default: return .ignored
        }
        return .handled
    }
}

/// Appears after a moment, so quick loads don't flicker.
struct SlowSpinner: View {
    let color: Color
    @State var isShown = false

    var body: some View {
        ProgressView()
            .controlSize(.large)
            .tint(color)
            .opacity(isShown ? 1 : 0)
            .task {
                try? await Task.sleep(for: .milliseconds(300))
                isShown = true
            }
    }
}

struct CompletedQuestion: View {
    let model: ReaderModel
    @State var tracker: String?

    var body: some View {
        Group {
            if let tracker {
                Text("That was the last page of \(model.mangaTitle). Mark every chapter read, move it to Completed and update \(tracker)?")
            } else {
                Text("That was the last page of \(model.mangaTitle). Mark every chapter read and move it to Completed? You can turn this question off in Settings › Reader.")
            }
        }
        .task { tracker = await model.trackerName() }
    }
}

// MARK: Bars

struct ReaderTopBar: View {
    let model: ReaderModel
    @Binding var showsChapters: Bool
    @Binding var showsSettings: Bool
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 4) {
            BarButton(title: "Close", systemImage: "chevron.backward") { model.close() }
                .accessibilityIdentifier("reader.close")
            VStack(alignment: .leading, spacing: 1) {
                Text(model.mangaTitle).font(.headline).foregroundStyle(palette.label).lineLimit(1)
                if let chapter = model.chapter {
                    Text(chapter.displayName).font(.footnote).foregroundStyle(palette.secondaryLabel).lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 6)
            .accessibilityElement(children: .combine)
            if !model.chapters.isEmpty {
                BarButton(title: "Chapters", systemImage: "list.bullet") { showsChapters.toggle() }
                    .accessibilityIdentifier("reader.chapters")
                    .popover(isPresented: $showsChapters) {
                        ChaptersPane(model: model) { showsChapters = false }
                            .frame(idealWidth: 400, idealHeight: 640)
                            .onSheet()
                    }
            }
            BarButton(title: "Reader settings", systemImage: "textformat.size") { showsSettings.toggle() }
                .accessibilityIdentifier("reader.settings")
                .popover(isPresented: $showsSettings) {
                    ReaderSettingsPane(model: model).frame(idealWidth: 400, idealHeight: 680).onSheet()
                }
        }
        .padding(6)
        .readerBar()
    }
}

struct BarButton: View {
    let title: LocalizedStringKey
    let systemImage: String
    let action: () -> Void
    @Environment(\.palette) var palette
    @Environment(\.isEnabled) var isEnabled

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.body.weight(.semibold))
                .foregroundStyle(isEnabled ? palette.label : palette.tertiaryLabel)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .hoverEffect(.highlight)
        .accessibilityLabel(title)
    }
}

/// Previous and next chapter around the page slider, laid out in reading direction.
struct ReaderBottomBar: View {
    let model: ReaderModel
    let controls: PageControlsHolder
    @Environment(\.palette) var palette
    @State var dragged: Double?

    var body: some View {
        let count = model.pages.count, shown = dragged.map { Int($0.rounded()) } ?? model.page
        let rightToLeft = model.mode == .rightToLeft
        HStack(spacing: 6) {
            BarButton(title: "Previous chapter", systemImage: rightToLeft ? "forward.end.fill" : "backward.end.fill") { model.previousChapter() }
                .disabled(model.previous == nil)
            Text(shown + 1, format: .number).frame(minWidth: 30).accessibilityHidden(true)
            if count > 1 {
                Slider(value: Binding(get: { dragged ?? Double(model.page) }, set: { dragged = $0 }), in: 0...Double(count - 1), step: 1) {
                    Text("Page")
                } onEditingChanged: { editing in
                    if !editing, let page = dragged {
                        controls.current?.go(to: Int(page.rounded()))
                        dragged = nil
                    }
                }
                .tint(palette.accent)
                // The system's own track is a gray that disappears in a light bar over a black page.
                .background(Capsule().fill(palette.secondaryLabel.opacity(0.35)).frame(height: 6))
                .accessibilityValue("Page \(shown + 1) of \(count)")
                .accessibilityIdentifier("reader.slider")
            } else {
                Spacer()
            }
            Text(count, format: .number).frame(minWidth: 30).accessibilityHidden(true)
            BarButton(title: "Next chapter", systemImage: rightToLeft ? "backward.end.fill" : "forward.end.fill") { model.nextChapter() }
                .disabled(model.next == nil)
        }
        .font(.subheadline.weight(.semibold).monospacedDigit())
        .foregroundStyle(palette.label)
        .padding(6)
        .readerBar()
        .frame(maxWidth: 640)
        .environment(\.layoutDirection, rightToLeft ? .rightToLeft : .leftToRight)
        // The pages follow the thumb, a moment behind, so a quick drag doesn't load every page it passes.
        .task(id: dragged) {
            guard let dragged else { return }
            try? await Task.sleep(for: .milliseconds(100))
            if !Task.isCancelled { controls.current?.go(to: Int(dragged.rounded())) }
        }
    }
}

/// While the bars are hidden: "Ch. 98 · 34%" (R2).
struct ReaderChip: View {
    let text: String
    @Environment(\.palette) var palette

    var body: some View {
        Text(text)
            .font(.caption.weight(.semibold).monospacedDigit())
            .foregroundStyle(palette.label)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(palette.surface.opacity(0.85), in: Capsule())
            .allowsHitTesting(false)
            .accessibilityIdentifier("reader.chip")
    }
}

extension View {
    /// Floating bar over the pages: Liquid Glass on iOS 26, a solid surface where transparency is reduced.
    func readerBar() -> some View { modifier(ReaderBarModifier()) }
}

private struct ReaderBarModifier: ViewModifier {
    @Environment(\.palette) var palette
    @Environment(\.accessibilityReduceTransparency) var reduceTransparency

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: 28, style: .continuous)
        if reduceTransparency {
            content.background(palette.surface, in: shape).overlay(shape.strokeBorder(palette.separator))
        } else if #available(iOS 26, *) {
            // Tinted, so the title stays readable over a white page. Light glass turns gray over a black one, which hides
            // the chapter's name and the slider's track, so it lets less through.
            content.glassEffect(.regular.tint(palette.surface.opacity(palette.isDark ? 0.75 : 0.9)), in: shape)
        } else {
            content.background(.regularMaterial, in: shape).overlay(shape.strokeBorder(palette.separator))
        }
    }
}

// MARK: End of chapter

/// R5: after the last page. The next chapter, or that there is none yet.
struct ChapterEnd: View {
    let finished: Chapter?
    let next: Chapter?
    /// What is known about the next chapter: downloaded, upscaled.
    let state: ReaderChapterRow?
    let surround: Surround
    let onContinue: () -> Void
    let onReturn: () -> Void
    @Environment(\.palette) var palette

    var body: some View {
        let ink = Color(uiColor: surround.text)
        VStack(spacing: 0) {
            line("Finished", finished?.displayName ?? "")
            Rectangle().fill(ink.opacity(0.25)).frame(width: 72, height: 1).padding(.vertical, 28)
            if let next {
                line("Next", next.displayName)
                if let state, state.downloaded || state.upscaled > 0 {
                    HStack(spacing: 16) {
                        if state.downloaded { Label("Downloaded", systemImage: "arrow.down.circle.fill") }
                        if state.upscaled > 0 { Label("Upscaled \(state.upscaled)×", systemImage: "sparkles") }
                    }
                    .font(.footnote)
                    .foregroundStyle(Color(uiColor: surround.accent))
                    .padding(.top, 10)
                }
                Button("Continue", action: onContinue)
                    .buttonStyle(PrimaryButtonStyle())
                    .padding(.top, 24)
                    .accessibilityIdentifier("reader.continue")
                Text("or swipe to keep reading").font(.footnote).foregroundStyle(ink.opacity(0.6)).padding(.top, 12)
            } else {
                Text("That’s the latest chapter.").font(.headline).foregroundStyle(ink)
                Button("Return to title", action: onReturn)
                    .buttonStyle(PrimaryButtonStyle())
                    .padding(.top, 24)
                    .accessibilityIdentifier("reader.return")
            }
        }
        .multilineTextAlignment(.center)
        .padding(.horizontal, 32)
        .padding(.vertical, 48)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    func line(_ label: LocalizedStringKey, _ chapter: String) -> some View {
        VStack(spacing: 6) {
            Text(label).font(.subheadline).foregroundStyle(Color(uiColor: surround.text).opacity(0.6))
            Text(chapter).font(.title3.weight(.semibold)).foregroundStyle(Color(uiColor: surround.text))
        }
        .accessibilityElement(children: .combine)
    }
}
