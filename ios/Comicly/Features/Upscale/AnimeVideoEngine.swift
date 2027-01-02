import CoreML
import CoreVideo
import Foundation

/// animevideov3 (Real-ESRGAN AnimeVideo v3) on Core ML. Pages go through it in 256 px tiles that overlap by 16 px
/// on each side. The model files have the scale built in (ios/tools/onnx_to_coreml.py).
final class AnimeVideoEngine: PageEngine, @unchecked Sendable {
    let device: UpscaleDevice
    private let bundle: Bundle
    private var model: (scale: Int, model: MLModel)?

    init(device: UpscaleDevice, bundle: Bundle = .main) {
        self.device = device
        self.bundle = bundle
    }

    private var configuration: MLModelConfiguration {
        let configuration = MLModelConfiguration()
        configuration.computeUnits = switch device {
        case .gpu: .cpuAndGPU
        case .neuralEngine: .cpuAndNeuralEngine
        case .cpu: .cpuOnly
        }
        return configuration
    }

    private func url(scale: Int) throws -> URL {
        guard let url = bundle.url(forResource: "animevideov3_x\(scale)", withExtension: "mlmodelc") else {
            throw UpscaleError(message: "The model for \(scale)× is missing")
        }
        return url
    }

    private func model(scale: Int) throws -> MLModel {
        if let model, model.scale == scale { return model.model }
        model = nil
        let loaded = try MLModel(contentsOf: try url(scale: scale), configuration: configuration)
        model = (scale, loaded)
        return loaded
    }

    /// Whether the chip itself does the work. Core ML quietly takes the processor instead for what a chip can't
    /// do, and the test must not time that.
    func runsOnDevice(scale: Int) async throws -> Bool {
        let present = MLComputeDevice.allComputeDevices.contains {
            switch ($0, device) {
            case (.gpu, .gpu), (.neuralEngine, .neuralEngine), (.cpu, .cpu): true
            default: false
            }
        }
        guard present else { return false }
        guard #available(iOS 17.4, *), device != .cpu else { return true }
        let plan = try await MLComputePlan.load(contentsOf: try url(scale: scale), configuration: configuration)
        guard case .program(let program) = plan.modelStructure, let main = program.functions["main"] else { return true }
        let layers = main.block.operations.filter { $0.operatorName.hasSuffix("conv") }
        let onChip = layers.count {
            switch (plan.deviceUsage(for: $0)?.preferred, device) {
            case (.gpu?, .gpu), (.neuralEngine?, .neuralEngine): true
            default: false
            }
        }
        return layers.isEmpty || onChip * 2 > layers.count
    }

    func enlarge(_ page: PixelImage, scale: Int, check: () throws -> Void) throws -> PixelImage {
        let model = try model(scale: scale)
        let side = UpscaleStatus.videoTile
        let big = PixelImage(width: page.width * scale, height: page.height * scale)
        let tiling = Tiling(width: page.width, height: page.height, tile: side, overlap: UpscaleStatus.videoOverlap)
        for row in tiling.rows {
            try check()
            // A row at a time: Core ML keeps the chip busy with the next tile while this one is read back.
            let inputs = try row.map { tile -> any MLFeatureProvider in
                let buffer = try Self.buffer(side: side)
                Self.locked(buffer, readOnly: false) { page.read(tile, side: side, into: $0, bytesPerRow: $1) }
                return try MLDictionaryFeatureProvider(dictionary: ["tile": MLFeatureValue(pixelBuffer: buffer)])
            }
            let outputs = try model.predictions(fromBatch: MLArrayBatchProvider(array: inputs))
            for (index, tile) in row.enumerated() {
                let output = outputs.features(at: index).featureValue(for: "enlarged")
                guard let buffer = output?.imageBufferValue,
                      CVPixelBufferGetPixelFormatType(buffer) == kCVPixelFormatType_32BGRA, CVPixelBufferGetWidth(buffer) == side * scale
                else { throw UpscaleError(message: "The model gave no picture", detail: Self.described(output, outputs.features(at: index))) }
                Self.locked(buffer, readOnly: true) { big.write(tile, scale: scale, from: $0, bytesPerRow: $1) }
            }
        }
        // The network leaves the fourth byte to whatever the buffer had.
        DispatchQueue.concurrentPerform(iterations: big.height) { y in
            let line = big.row(y).assumingMemoryBound(to: UInt8.self)
            for x in 0..<big.width { line[x * 4 + 3] = 255 }
        }
        return big
    }

    private static func described(_ output: MLFeatureValue?, _ all: any MLFeatureProvider) -> String {
        guard let output else { return "only \(all.featureNames)" }
        guard let buffer = output.imageBufferValue else { return "type \(output.type.rawValue), array \(output.multiArrayValue?.shape ?? [])" }
        return "format \(CVPixelBufferGetPixelFormatType(buffer)), \(CVPixelBufferGetWidth(buffer))×\(CVPixelBufferGetHeight(buffer))"
    }

    private static func buffer(side: Int) throws -> CVPixelBuffer {
        var buffer: CVPixelBuffer?
        let options = [kCVPixelBufferIOSurfacePropertiesKey: [:] as CFDictionary, kCVPixelBufferMetalCompatibilityKey: true] as CFDictionary
        CVPixelBufferCreate(kCFAllocatorDefault, side, side, kCVPixelFormatType_32BGRA, options, &buffer)
        guard let buffer else { throw UpscaleError(message: "No room for a tile") }
        return buffer
    }

    private static func locked(_ buffer: CVPixelBuffer, readOnly: Bool, _ body: (UnsafeMutableRawPointer, Int) -> Void) {
        let flags: CVPixelBufferLockFlags = readOnly ? .readOnly : []
        CVPixelBufferLockBaseAddress(buffer, flags)
        defer { CVPixelBufferUnlockBaseAddress(buffer, flags) }
        if let base = CVPixelBufferGetBaseAddress(buffer) { body(base, CVPixelBufferGetBytesPerRow(buffer)) }
    }
}
