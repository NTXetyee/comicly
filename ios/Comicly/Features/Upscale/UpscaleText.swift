import Foundation

extension UpscaleModel {
    var name: String { self == .anime4K ? "Anime4K" : "AnimeVideo v3" }
    var note: String {
        switch self {
        case .animeVideoV3: String(localized: "Real-ESRGAN AnimeVideo v3 · cleaner lines")
        case .anime4K: String(localized: "Shader upscaler · graphics chip only · lighter cleanup")
        }
    }
}

extension UpscaleDevice {
    var name: String {
        switch self {
        case .gpu: String(localized: "Graphics chip")
        case .neuralEngine: String(localized: "Neural Engine")
        case .cpu: String(localized: "Processor")
        }
    }

    /// "on the Neural Engine"
    var place: String {
        switch self {
        case .gpu: String(localized: "on the graphics chip")
        case .neuralEngine: String(localized: "on the Neural Engine")
        case .cpu: String(localized: "on the processor")
        }
    }
}

extension ProbeProblem {
    var text: String {
        switch self {
        case .missing: String(localized: "Not on this device.")
        case .cantRun: String(localized: "This device can’t run it.")
        case .crashed: String(localized: "It stopped working while it was being tested.")
        case .timedOut: String(localized: "The test took too long.")
        case .wrongPicture: String(localized: "The picture came out wrong in the test.")
        }
    }
}

/// "0.4 s", "120 ms"
func pageTimeText(_ ms: Double) -> String {
    ms >= 1000 ? "\((ms / 1000).formatted(.number.precision(.fractionLength(1)))) s" : "\(Int((ms / 10).rounded()) * 10) ms"
}

extension SlowUpscaling {
    var text: String {
        let time = pageTimeText(pageMs)
        return onProcessor
            ? String(localized: "Slow on this device: about \(time) a page. There’s no graphics chip or Neural Engine here that can upscale, so the processor does it.")
            : String(localized: "Slow on this device: about \(time) a page.")
    }
}

extension UpscaleStatus {
    /// Where `model` runs while reading: "Runs on the Neural Engine".
    func runsText(_ model: UpscaleModel, active: Bool) -> String? {
        guard let resolved = resolve(model) else { return nil }
        let device = resolved == .anime4K ? UpscaleDevice.gpu : self.device
        return device.map { active ? String(localized: "Running \($0.place)") : String(localized: "Runs \($0.place)") }
    }
}
