import SwiftUI

/// B2/B3. A source's listings as chips, search with filters, and an endless cover grid.
struct SourceScreen: View {
    let source: SourceInfo
    /// A search to start with ("See all" in Search).
    var query: String?
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var model: SourceModel?
    @State var searchText = ""
    @State var showsFilters = false

    var body: some View {
        ScrollView {
            if let model {
                VStack(alignment: .leading, spacing: 12) {
                    if !model.listings.isEmpty && model.query.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(model.listings, id: \.id) { listing in
                                    FolderPill(title: listing.name, count: nil, isSelected: model.selectedListingID == listing.id) {
                                        Task { await model.select(listingID: listing.id) }
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }
                    MangaGrid(items: model.items)
                    footer(model)
                }
                .padding(.vertical, 8)
            }
        }
        .themedBackground()
        .navigationTitle(source.name)
        .navigationBarTitleDisplayMode(.inline)
        .searchField($searchText, prompt: Text("Search \(source.name)"))
        .onSubmit(of: .search) { Task { await model?.search(searchText) } }
        .onChange(of: searchText) { _, text in
            if text.isEmpty, model?.query.isEmpty == false { Task { await model?.search("") } }
        }
        .toolbar {
            if let model, !model.filters.isEmpty {
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        showsFilters = true
                    } label: {
                        Label("Filters", systemImage: model.activeFilterCount > 0 ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle")
                    }
                    .accessibilityValue(model.activeFilterCount > 0 ? Text("\(model.activeFilterCount) active") : Text(""))
                }
            }
        }
        .sheet(isPresented: $showsFilters) {
            if let model {
                FiltersSheet(filters: model.filters, values: model.filterValues) { values in
                    Task { await model.apply(filters: values) }
                }
                .onSheet()
            }
        }
        .task {
            guard model == nil else { return }
            let new = SourceModel(source: source, client: app.client)
            model = new
            if let query { searchText = query }
            await new.start(query: query)
        }
    }

    @ViewBuilder
    func footer(_ model: SourceModel) -> some View {
        if model.isLoading {
            ProgressView().frame(maxWidth: .infinity).padding(.vertical, 24)
        } else if let error = model.errorMessage {
            EmptyStateView(systemImage: "exclamationmark.triangle", title: "Couldn’t load this", message: LocalizedStringKey(error)) {
                SecondaryButton("Try again") { Task { await model.reload() } }
            }
        } else if model.items.isEmpty {
            EmptyStateView(systemImage: "magnifyingglass", title: "Nothing found", message: "Try other words or fewer filters.")
        } else if model.hasNext {
            // Reaching the end of the grid loads the next page.
            Color.clear.frame(height: 1).onAppear { Task { await model.loadMore() } }
        }
    }
}

/// Adaptive grid of titles from a source; tapping one opens the title page.
struct MangaGrid: View {
    let items: [MangaSummary]
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 118, maximum: 190), spacing: 12, alignment: .top)], spacing: 14) {
            ForEach(items) { item in
                NavigationLink(value: AppRoute.title(item.ref)) {
                    CoverTile(sourceID: item.sourceId, coverURL: item.coverUrl, title: item.title, titleMode: app.preferences.coverTitle == .hidden ? .below : app.preferences.coverTitle, key: item.key) {
                        if item.inLibrary != nil {
                            Image(systemName: "checkmark")
                                .font(.caption2.weight(.bold))
                                .foregroundStyle(palette.onAccent)
                                .padding(5)
                                .background(palette.accent, in: Circle())
                                .accessibilityLabel("In library")
                        }
                    }
                }
                .buttonStyle(.plain)
                .hoverEffect(.lift)
                .accessibilityHint(item.inLibrary != nil ? "In your library" : "")
                .accessibilityIdentifier("manga.tile")
            }
        }
        .padding(.horizontal, 16)
    }
}

/// B3. Filters generated from the source's filter list. Values are kept only when they differ
/// from the default.
struct FiltersSheet: View {
    let filters: [Filter]
    @State var values: [String: FilterValue]
    let onApply: ([String: FilterValue]) -> Void
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette

    init(filters: [Filter], values: [String: FilterValue], onApply: @escaping ([String: FilterValue]) -> Void) {
        self.filters = filters
        self._values = State(initialValue: values)
        self.onApply = onApply
    }

    var body: some View {
        NavigationStack {
            Form {
                ForEach(filters, id: \.id) { filter in
                    ListSection(verbatim: filter.title ?? "") {
                        control(for: filter).themedRow()
                    }
                }
            }
            .themedList()
            .navigationTitle("Filters")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Reset") { values = [:] }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Apply") {
                        onApply(values)
                        dismiss()
                    }
                    .accessibilityIdentifier("filters.apply")
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    @ViewBuilder
    func control(for filter: Filter) -> some View {
        switch filter.kind {
        case .text(let placeholder):
            TextField(placeholder ?? filter.title ?? "", text: Binding(
                get: { if case .text(_, let value) = values[filter.id] { value } else { "" } },
                set: { values[filter.id] = $0.isEmpty ? nil : .text(id: filter.id, value: $0) }
            ))

        case .sort(let canAscend, let options, let defaultIndex, let defaultAscending):
            let current: (index: Int32, ascending: Bool) = {
                if case .sort(_, let index, let ascending) = values[filter.id] { return (index, ascending) }
                return (defaultIndex ?? 0, defaultAscending)
            }()
            Picker("Sort by", selection: Binding(
                get: { Int(current.index) },
                set: { values[filter.id] = .sort(id: filter.id, index: Int32($0), ascending: current.ascending) }
            )) {
                ForEach(options.indices, id: \.self) { Text(options[$0]).tag($0) }
            }
            if canAscend {
                Toggle("Ascending", isOn: Binding(
                    get: { current.ascending },
                    set: { values[filter.id] = .sort(id: filter.id, index: current.index, ascending: $0) }
                ))
                .accentToggle()
            }

        case .check(let name, let canExclude, _):
            let state: Int32? = { if case .check(_, let value) = values[filter.id] { return value } else { return nil } }()
            if canExclude {
                Picker(name ?? filter.title ?? "", selection: Binding(
                    get: { state.map { Int($0) } ?? -1 },
                    set: { values[filter.id] = $0 < 0 ? nil : .check(id: filter.id, value: Int32($0)) }
                )) {
                    Text("Any").tag(-1)
                    Text("Include").tag(1)
                    Text("Exclude").tag(0)
                }
                .pickerStyle(.segmented)
            } else {
                Toggle(name ?? filter.title ?? "", isOn: Binding(
                    get: { state == 1 },
                    set: { values[filter.id] = $0 ? .check(id: filter.id, value: 1) : nil }
                ))
                .accentToggle()
            }

        case .select(_, _, let options, let ids, let defaultValue):
            let valueFor = { (i: Int) in ids?[i] ?? options[i] }
            Picker(filter.title ?? "", selection: Binding(
                get: {
                    if case .select(_, let value) = values[filter.id] { return value }
                    return defaultValue ?? (options.isEmpty ? "" : valueFor(0))
                },
                set: { values[filter.id] = .select(id: filter.id, value: $0) }
            )) {
                ForEach(options.indices, id: \.self) { Text(options[$0]).tag(valueFor($0)) }
            }

        case .multiSelect(_, let canExclude, _, let options, let ids, _, _):
            let selection: (included: [String], excluded: [String]) = {
                if case .multiSelect(_, let inc, let exc) = values[filter.id] { return (inc, exc) }
                return ([], [])
            }()
            if canExclude {
                Text("Tap twice to exclude").font(.footnote).foregroundStyle(palette.secondaryLabel)
            }
            TagFlow(options: options.indices.map { (label: options[$0], value: ids?[$0] ?? options[$0]) },
                    included: selection.included, excluded: selection.excluded) { value in
                var inc = selection.included
                var exc = selection.excluded
                if inc.contains(value) {
                    inc.removeAll { $0 == value }
                    if canExclude { exc.append(value) }
                } else if exc.contains(value) {
                    exc.removeAll { $0 == value }
                } else {
                    inc.append(value)
                }
                values[filter.id] = inc.isEmpty && exc.isEmpty ? nil : .multiSelect(id: filter.id, included: inc, excluded: exc)
            }

        case .note(let text):
            Text(text).font(.footnote).foregroundStyle(palette.secondaryLabel)

        case .range(let min, let max, let decimal):
            let bounds: (from: Float?, to: Float?) = {
                if case .range(_, let from, let to) = values[filter.id] { return (from, to) }
                return (nil, nil)
            }()
            HStack {
                RangeField(title: min.map { "≥ \($0.formatted())" } ?? String(localized: "From"), value: bounds.from, decimal: decimal) {
                    values[filter.id] = ($0 == nil && bounds.to == nil) ? nil : .range(id: filter.id, from: $0, to: bounds.to)
                }
                Text("–").foregroundStyle(palette.secondaryLabel)
                RangeField(title: max.map { "≤ \($0.formatted())" } ?? String(localized: "To"), value: bounds.to, decimal: decimal) {
                    values[filter.id] = ($0 == nil && bounds.from == nil) ? nil : .range(id: filter.id, from: bounds.from, to: $0)
                }
            }
        }
    }
}

struct RangeField: View {
    let title: String
    let value: Float?
    let decimal: Bool
    let onChange: (Float?) -> Void

    var body: some View {
        TextField(title, text: Binding(
            get: { value.map { decimal ? $0.formatted() : String(Int($0)) } ?? "" },
            set: { onChange(Float($0.replacingOccurrences(of: ",", with: "."))) }
        ))
        .keyboardType(decimal ? .decimalPad : .numberPad)
    }
}

/// Wrapping tag chips: included (lime), excluded (struck through, red), or neither.
struct TagFlow: View {
    let options: [(label: String, value: String)]
    let included: [String]
    let excluded: [String]
    let onTap: (String) -> Void
    @Environment(\.palette) var palette

    var body: some View {
        FlowLayout(spacing: 8) {
            ForEach(options, id: \.value) { option in
                let isIncluded = included.contains(option.value)
                let isExcluded = excluded.contains(option.value)
                Button {
                    onTap(option.value)
                } label: {
                    HStack(spacing: 4) {
                        if isExcluded { Image(systemName: "xmark").font(.caption2.weight(.bold)) }
                        Text(option.label).strikethrough(isExcluded)
                    }
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(isIncluded ? palette.onAccent : isExcluded ? palette.danger : palette.label)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background(isIncluded ? palette.accent : palette.fill, in: Capsule())
                }
                .buttonStyle(.borderless)
                .accessibilityValue(isIncluded ? "Included" : isExcluded ? "Excluded" : "")
            }
        }
        .padding(.vertical, 4)
    }
}

/// Minimal wrapping layout for chips.
struct FlowLayout: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        var x: CGFloat = 0, y: CGFloat = 0, rowHeight: CGFloat = 0, maxX: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > 0, x + size.width > width {
                x = 0
                y += rowHeight + spacing
                rowHeight = 0
            }
            x += size.width + spacing
            maxX = max(maxX, x - spacing)
            rowHeight = max(rowHeight, size.height)
        }
        return CGSize(width: proposal.width ?? maxX, height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX, y = bounds.minY, rowHeight: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > bounds.minX, x + size.width > bounds.maxX {
                x = bounds.minX
                y += rowHeight + spacing
                rowHeight = 0
            }
            view.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
        }
    }
}
