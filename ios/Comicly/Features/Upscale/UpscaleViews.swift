import SwiftUI

/// R3: upscaling for this title. The choice stays with the title.
struct ReaderUpscaleSection: View {
    let model: ReaderModel
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette

    var body: some View {
        let state = model.upscale, status = services.upscaler.status
        ListSection("Upscaling") {
            if state.chapterScale > 0 {
                Text("Pages of this chapter are already upscaled \(state.chapterScale)×").foregroundStyle(palette.secondaryLabel)
            } else if status.probing || status.probe == nil {
                HStack { Text("Testing what this device can do…").foregroundStyle(palette.secondaryLabel); Spacer(); ProgressView() }
            } else if !status.available {
                Text("This device can’t upscale pages while you read.").foregroundStyle(palette.secondaryLabel)
            } else if let choice = state.choice {
                Toggle(isOn: Binding(get: { choice.on }, set: { model.setUpscale(TitleUpscale(on: $0, model: choice.model, scale: choice.scale)) })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Upscale this title").foregroundStyle(palette.label)
                        if let runs = status.runsText(choice.model, active: state.active) { Text(runs).font(.footnote).foregroundStyle(palette.secondaryLabel) }
                        if let slow = status.slow(choice.model) { Text(slow.text).font(.footnote).foregroundStyle(palette.danger) }
                    }
                }
                .accentToggle()
                .accessibilityIdentifier("reader.upscale")
                if choice.on {
                    if status.isAvailable(.animeVideoV3), status.isAvailable(.anime4K) {
                        Picker("Model", selection: Binding(get: { choice.model }, set: { model.setUpscale(TitleUpscale(on: true, model: $0, scale: choice.scale)) })) {
                            ForEach([UpscaleModel.animeVideoV3, .anime4K], id: \.self) { Text($0.name).tag($0) }
                        }
                    }
                    ScalePicker(scale: Binding(get: { choice.scale }, set: { model.setUpscale(TitleUpscale(on: true, model: choice.model, scale: $0)) }))
                }
            }
        }
        .themedRow()
        .task { await services.upscaler.ensureProbed() }
    }
}

struct ScalePicker: View {
    @Binding var scale: UInt32

    var body: some View {
        Picker("Scale", selection: $scale) { ForEach([UInt32(2), 3, 4], id: \.self) { Text("\($0)×").tag($0) } }
    }
}

/// T5 Settings › Upscaling.
struct UpscalingSettingsView: View {
    @Environment(AppModel.self) var app
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @State var settings: UpscaleSettings?
    @State var cacheSize: UInt64 = 0
    @State var errorMessage: String?

    var body: some View {
        let status = services.upscaler.status
        List {
            Section {
                DeviceRows(status: status)
            } header: {
                Text("This device").listNote()
            } footer: {
                Text("While you read, the faster of the graphics chip and the Neural Engine does the work. Downloads are upscaled on the Neural Engine, which keeps going when the screen is locked.").listNote()
            }
            .themedRow()

            if let settings, status.probe != nil, status.available || status.canUpscaleDownloads {
                if status.available { reading(settings, status) }
                if status.canUpscaleDownloads { downloads(settings) }
                storage(settings)
            }
        }
        .themedList()
        .navigationTitle("Upscaling")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            await load()
            await services.upscaler.ensureProbed()
        }
        .errorAlert($errorMessage)
    }

    func reading(_ settings: UpscaleSettings, _ status: UpscaleStatus) -> some View {
        Section {
            Toggle(isOn: binding(\.whileReading, settings)) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Upscale while reading")
                    if let slow = status.slow(settings.model) { Text(slow.text).font(.footnote).foregroundStyle(palette.danger) }
                }
            }
            .accentToggle()
            .accessibilityIdentifier("settings.upscaleReading")
            if status.isAvailable(.animeVideoV3), status.isAvailable(.anime4K) {
                Picker(selection: binding(\.model, settings)) {
                    ForEach([UpscaleModel.animeVideoV3, .anime4K], id: \.self) { Text($0.name).tag($0) }
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Model")
                        Text(settings.model.note).font(.footnote).foregroundStyle(palette.secondaryLabel)
                    }
                }
            }
            ScalePicker(scale: binding(\.scale, settings))
            Picker("Pages to upscale ahead", selection: binding(\.pagesAhead, settings)) { ForEach(0...10, id: \.self) { Text($0, format: .number).tag(UInt32($0)) } }
            Picker(selection: binding(\.skipTallerThan, settings)) {
                ForEach([UInt32(3000), 4000, 6000, 8000], id: \.self) { Text("\(Int($0).formatted()) px").tag($0) }
                Text("No limit").tag(UInt32(0))
            } label: {
                RowLabel(title: "Skip images taller than", note: "Long webtoon strips are shown as they are.")
            }
        } header: {
            Text("While reading").listNote()
        } footer: {
            Text("Titles you set in the reader keep their own choice.").listNote()
        }
        .themedRow()
    }

    func downloads(_ settings: UpscaleSettings) -> some View {
        Section {
            Picker("Saved format", selection: binding(\.bakeFormat, settings)) {
                Text("WebP (lossless)").tag(BakeFormat.webpLossless)
                Text("PNG").tag(BakeFormat.png)
            }
            Toggle("Only while charging", isOn: binding(\.onlyWhileCharging, settings)).accentToggle()
            Toggle("Pause in Low Power Mode", isOn: binding(\.pauseInBatterySaver, settings)).accentToggle()
        } header: {
            Text("Download upscaled").listNote()
        } footer: {
            Text("Chapters are upscaled with AnimeVideo v3 at the scale above after they download. WebP keeps every pixel in about a third less space than PNG.").listNote()
        }
        .themedRow()
    }

    func storage(_ settings: UpscaleSettings) -> some View {
        Section {
            Picker("Upscale cache limit", selection: binding(\.cacheLimitMb, settings)) {
                ForEach([UInt32(250), 500, 1000, 2000, 5000], id: \.self) { Text(byteText(UInt64($0) * 1_000_000)).tag($0) }
            }
            HStack {
                Button("Clear upscale cache") {
                    Task {
                        do { try await services.client.run { try $0.clearUpscaleCache() } } catch { errorMessage = error.localizedDescription }
                        await load()
                    }
                }
                .foregroundStyle(cacheSize == 0 ? palette.tertiaryLabel : palette.accentText)
                .disabled(cacheSize == 0)
                Spacer()
                Text(cacheSize == 0 ? String(localized: "Empty") : byteText(cacheSize)).foregroundStyle(palette.secondaryLabel)
            }
        } header: {
            Text("Storage").listNote()
        } footer: {
            Text("Upscaled pages are kept so they show at once next time. The oldest go first.").listNote()
        }
        .themedRow()
    }

    func load() async {
        settings = try? await services.client.run { try $0.upscaleSettings() }
        cacheSize = (try? await services.client.run { try $0.upscaleCacheSize() }) ?? 0
    }

    func binding<Value>(_ path: WritableKeyPath<UpscaleSettings, Value>, _ settings: UpscaleSettings) -> Binding<Value> {
        Binding(get: { self.settings?[keyPath: path] ?? settings[keyPath: path] }, set: { value in
            var next = self.settings ?? settings
            next[keyPath: path] = value
            self.settings = next
            let wanted = next
            Task {
                do { try await services.client.run { try $0.setUpscaleSettings(settings: wanted) } } catch { errorMessage = error.localizedDescription }
                await load()
            }
        })
    }
}

/// What was found on this device: each chip with its time for a page.
struct DeviceRows: View {
    let status: UpscaleStatus
    @Environment(\.palette) var palette

    var body: some View {
        if status.stopped {
            Text("Upscaling stopped after repeated errors. It starts again when Comicly restarts.").foregroundStyle(palette.danger)
        } else if let probe = status.probe {
            ForEach(UpscaleDevice.allCases.filter { probe.video[$0] != nil }, id: \.self) { device in
                row(device.name, probe.video[device]!, status.pageMs(on: device), uses(device))
            }
            if let anime4k = probe.anime4k { row("Anime4K", anime4k, status.pageMs(.anime4K), status.anime4kTooSlow ? String(localized: "Too slow here to use") : nil) }
        } else {
            HStack {
                RowLabel(title: "Testing what this device can do…", note: "This takes a few seconds.")
                Spacer()
                ProgressView()
            }
        }
    }

    func uses(_ device: UpscaleDevice) -> String? {
        switch (status.device == device, status.downloadDevice == device) {
        case (true, true): String(localized: "Used while reading and for downloads")
        case (true, false): String(localized: "Used while reading")
        case (false, true): String(localized: "Used for downloads")
        case (false, false): nil
        }
    }

    func row(_ name: String, _ result: ProbeResult, _ ms: Double?, _ note: String?) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(name).foregroundStyle(palette.label)
                if let text = note ?? result.problem?.text { Text(text).font(.footnote).foregroundStyle(palette.secondaryLabel) }
            }
            Spacer()
            if let ms { Text("\(pageTimeText(ms)) a page").foregroundStyle(palette.secondaryLabel) }
        }
        .accessibilityElement(children: .combine)
    }
}
