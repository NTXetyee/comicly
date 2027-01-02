import SwiftUI

/// R4: the title's chapters, opened at the one being read.
struct ChaptersPane: View {
    let model: ReaderModel
    let onDone: () -> Void
    @Environment(\.palette) var palette
    @State var rows: [ReaderChapterRow] = []

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                List(rows.isEmpty ? model.chapters.map { ReaderChapterRow(chapter: $0) } : rows) { row in
                    let isCurrent = row.id == model.chapter?.key
                    Button {
                        model.go(to: row.chapter)
                        onDone()
                    } label: {
                        ReaderChapterLine(row: row, isCurrent: isCurrent)
                    }
                    .disabled(row.chapter.locked)
                    .listRowBackground(isCurrent ? palette.accentWash : palette.surface)
                    .listRowSeparatorTint(palette.separator)
                    .accessibilityAddTraits(isCurrent ? .isSelected : [])
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
                .background(palette.surface)
                .task {
                    rows = await model.chapterRows()
                    // The list can scroll once it has laid itself out.
                    for wait in [50, 200] {
                        try? await Task.sleep(for: .milliseconds(wait))
                        if let key = model.chapter?.key { proxy.scrollTo(key, anchor: .center) }
                    }
                }
            }
            .navigationTitle("Chapters")
            .navigationBarTitleDisplayMode(.inline)
        }
        .presentationDetents([.medium, .large])
    }
}

struct ReaderChapterLine: View {
    let row: ReaderChapterRow
    let isCurrent: Bool
    @Environment(\.palette) var palette

    var note: String? {
        if isCurrent { return String(localized: "Reading now") }
        guard let progress = row.progress, !progress.read, progress.page > 0 else { return nil }
        return progress.pageCount.map { String(localized: "Page \(progress.page + 1) of \($0)") } ?? String(localized: "Page \(progress.page + 1)")
    }

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(row.chapter.displayName).foregroundStyle(palette.label).lineLimit(2)
                if let note { Text(note).font(.footnote).foregroundStyle(isCurrent ? palette.accentText : palette.secondaryLabel) }
            }
            Spacer(minLength: 8)
            if row.chapter.locked {
                Image(systemName: "lock.fill").accessibilityLabel("Locked")
            } else if row.upscaled > 0 {
                Image(systemName: "sparkles").accessibilityLabel("Upscaled \(row.upscaled)×")
            } else if row.downloaded {
                Image(systemName: "arrow.down.circle.fill").accessibilityLabel("Downloaded")
            }
        }
        .foregroundStyle(palette.secondaryLabel)
        // Read chapters are dimmed, like on the title page.
        .opacity(!isCurrent && (row.progress?.read == true || row.chapter.locked) ? 0.5 : 1)
        .contentShape(Rectangle())
    }
}

/// R3: this title's reading mode, and the settings every title shares.
struct ReaderSettingsPane: View {
    @Bindable var model: ReaderModel
    @Environment(\.palette) var palette

    var body: some View {
        let settings = ReaderSettingsRows(preferences: model.settings) { change in model.changeSettings(change) }
        NavigationStack {
            Form {
                ListSection("Reading mode · this title") {
                    ModePicker(model: model).listRowInsets(EdgeInsets(top: 12, leading: 12, bottom: 12, trailing: 12))
                }
                .themedRow()
                ReaderUpscaleSection(model: model)
                ListSection("Display") {
                    if model.mode.isPaged {
                        settings.layout
                        settings.scaling
                    }
                    settings.background
                    if model.cropFits { settings.crop }
                    // Vertical always has gaps: that is what tells it from long strip.
                    if model.mode == .webtoon { settings.gaps }
                }
                .themedRow()
                Section {
                    if model.mode.isPaged { settings.taps }
                    settings.hideBars
                    settings.keepScreenOn
                } header: {
                    Text("Controls").listNote()
                } footer: {
                    Text("Display and controls apply to every title.").listNote()
                }
                .themedRow()
            }
            .themedList()
            .navigationTitle("Reader settings")
            .navigationBarTitleDisplayMode(.inline)
        }
        .presentationDetents([.medium, .large])
    }
}

private struct ModePicker: View {
    let model: ReaderModel
    @Environment(\.palette) var palette
    @Environment(\.dynamicTypeSize) var typeSize

    private static let tiles: [(title: TitleReadingMode, mode: ReadingMode, image: String)] = [
        (.rightToLeft, .rightToLeft, "arrow.left"),
        (.leftToRight, .leftToRight, "arrow.right"),
        (.vertical, .vertical, "arrow.down"),
        (.webtoon, .webtoon, "scroll"),
    ]

    var body: some View {
        let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: typeSize >= .accessibility1 ? 2 : 4)
        VStack(alignment: .leading, spacing: 10) {
            LazyVGrid(columns: columns, spacing: 8) {
                ForEach(Self.tiles, id: \.title) { tile in
                    let isPicked = model.titleMode == tile.title
                    Button {
                        model.setTitleMode(tile.title)
                    } label: {
                        VStack(spacing: 6) {
                            Image(systemName: tile.image).font(.title3).accessibilityHidden(true)
                            Text(tile.mode.label).font(.caption.weight(.medium)).multilineTextAlignment(.center)
                        }
                        .foregroundStyle(isPicked ? palette.onAccent : palette.label)
                        .frame(maxWidth: .infinity, minHeight: 76)
                        .background(isPicked ? palette.accent : palette.fill, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(isPicked ? .isSelected : [])
                    .accessibilityIdentifier("reader.mode.\(tile.mode)")
                }
            }
            FlowLayout(spacing: 8) {
                chip("Default", .default)
                chip("Automatic", .automatic)
                // What Default or Automatic comes down to for this title.
                if model.titleMode == .default || model.titleMode == .automatic {
                    Text(model.mode.label).font(.subheadline).foregroundStyle(palette.secondaryLabel).frame(minHeight: 36)
                }
            }
        }
    }

    func chip(_ title: LocalizedStringKey, _ mode: TitleReadingMode) -> some View {
        let isPicked = model.titleMode == mode
        return Button { model.setTitleMode(mode) } label: {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(isPicked ? palette.onAccent : palette.label)
                .padding(.horizontal, 14)
                .frame(minHeight: 36)
                .background(isPicked ? palette.accent : palette.fill, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isPicked ? .isSelected : [])
    }
}

/// The reader's settings (T4 and R3 show the same ones).
@MainActor
struct ReaderSettingsRows {
    let preferences: Preferences
    let change: (@escaping (inout Preferences) -> Void) -> Void

    private func binding<Value>(_ path: WritableKeyPath<Preferences, Value>) -> Binding<Value> {
        Binding(get: { preferences[keyPath: path] }, set: { value in change { $0[keyPath: path] = value } })
    }

    var layout: some View {
        Picker(selection: binding(\.pageLayout)) {
            Text("Auto").tag(PageLayout.auto)
            Text("Single").tag(PageLayout.single)
            Text("Two pages").tag(PageLayout.double)
        } label: {
            RowLabel(title: "Page layout", note: preferences.pageLayout == .auto ? "Two pages on a sideways iPad" : nil)
        }
    }

    var scaling: some View {
        Picker("Scaling", selection: binding(\.pageScaling)) {
            Text("Fit screen").tag(PageScaling.fitScreen)
            Text("Fit width").tag(PageScaling.fitWidth)
            Text("Fit height").tag(PageScaling.fitHeight)
            Text("Original size").tag(PageScaling.original)
        }
    }

    var background: some View {
        Picker("Background", selection: binding(\.readerBackground)) {
            Text("Black").tag(ReaderBackground.black)
            Text("Gray").tag(ReaderBackground.gray)
            Text("White").tag(ReaderBackground.white)
        }
    }

    var crop: some View { Toggle("Crop borders", isOn: binding(\.cropBorders)).accentToggle().accessibilityIdentifier("reader.crop") }

    var gaps: some View { Toggle("Gaps between long strip pages", isOn: binding(\.stripGaps)).accentToggle() }

    @ViewBuilder var taps: some View {
        Toggle("Tap the sides to turn pages", isOn: Binding(get: { preferences.tapZones != .off }, set: { on in change { $0.tapZones = on ? .edges : .off } })).accentToggle()
        if preferences.tapZones != .off { Toggle("Swap the sides", isOn: binding(\.invertTapZones)).accentToggle() }
    }

    var hideBars: some View { Toggle("Hide bars while reading", isOn: binding(\.hideBars)).accentToggle() }
    var keepScreenOn: some View { Toggle("Keep screen on", isOn: binding(\.keepScreenOn)).accentToggle() }

    var preload: some View {
        Picker("Pages to load ahead", selection: binding(\.preloadPages)) { ForEach(0...10, id: \.self) { Text($0, format: .number).tag($0) } }
    }

    var askCompleted: some View {
        Toggle(isOn: binding(\.askMarkCompleted)) { RowLabel(title: "Ask to mark as completed", note: "After the last page of a title’s last chapter") }.accentToggle()
    }
}

/// A settings row's title with a line under it.
struct RowLabel: View {
    let title: LocalizedStringKey
    var note: LocalizedStringKey?
    @Environment(\.palette) var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).foregroundStyle(palette.label)
            if let note { Text(note).font(.footnote).foregroundStyle(palette.secondaryLabel) }
        }
    }
}

/// T4 Settings › Reader: what every title starts from. The reader's own pane changes the same values.
struct ReaderSettingsView: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        let rows = ReaderSettingsRows(preferences: app.preferences) { change in app.edit { change(&$0) } }
        List {
            Section {
                Picker("Reading mode", selection: Binding(get: { app.preferences.readerMode }, set: { mode in app.edit { $0.readerMode = mode } })) {
                    Text("Auto").tag(ReadingMode?.none)
                    ForEach([ReadingMode.rightToLeft, .leftToRight, .vertical, .webtoon], id: \.self) { Text($0.label).tag(ReadingMode?.some($0)) }
                }
                rows.layout
                rows.scaling
                rows.background
                rows.crop
                rows.gaps
            } header: {
                Text("Defaults").listNote()
            } footer: {
                Text("Auto picks right to left for manga, and long strip for manhwa, manhua and webtoons. Crop borders takes empty margins off pages, except for webtoons.").listNote()
            }
            .themedRow()
            ListSection("Controls") {
                rows.taps
                rows.hideBars
                rows.keepScreenOn
            }
            .themedRow()
            ListSection("Pages") {
                rows.preload
                rows.askCompleted
            }
            .themedRow()
        }
        .themedList()
        .navigationTitle("Reader")
        .navigationBarTitleDisplayMode(.inline)
    }
}
