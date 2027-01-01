import Foundation
import Metal

/// Anime4K's mode A as Metal compute kernels, graphics chip only: Restore (CNN, M), which mends lines and takes out
/// compression noise, then Upscale (CNN x2, M), which alone would keep a page as it is. Pages run in 512 px tiles with
/// 16 px around them, more than both networks look at. One run doubles a page: 4× upscales twice (and restores once),
/// 3× is averaged down from 4×.
final class Anime4KEngine: PageEngine, @unchecked Sendable {
    private struct Pass {
        let reads: [String]
        let writes: String
    }

    /// Printed by ios/tools/anime4k_to_metal.py. "MAIN" is the page's tile, and in the end the enlarged one.
    private static let passes = [
        Pass(reads: ["MAIN"], writes: "conv2d_tf"),
        Pass(reads: ["conv2d_tf"], writes: "conv2d_1_tf"),
        Pass(reads: ["conv2d_1_tf"], writes: "conv2d_2_tf"),
        Pass(reads: ["conv2d_2_tf"], writes: "conv2d_3_tf"),
        Pass(reads: ["conv2d_3_tf"], writes: "conv2d_4_tf"),
        Pass(reads: ["conv2d_4_tf"], writes: "conv2d_5_tf"),
        Pass(reads: ["conv2d_5_tf"], writes: "conv2d_6_tf"),
        Pass(reads: ["MAIN", "conv2d_tf", "conv2d_1_tf", "conv2d_2_tf", "conv2d_3_tf", "conv2d_4_tf", "conv2d_5_tf", "conv2d_6_tf"], writes: "RESTORED"),
        Pass(reads: ["RESTORED"], writes: "conv2d_tf"),
        Pass(reads: ["conv2d_tf"], writes: "conv2d_1_tf"),
        Pass(reads: ["conv2d_1_tf"], writes: "conv2d_2_tf"),
        Pass(reads: ["conv2d_2_tf"], writes: "conv2d_3_tf"),
        Pass(reads: ["conv2d_3_tf"], writes: "conv2d_4_tf"),
        Pass(reads: ["conv2d_4_tf"], writes: "conv2d_5_tf"),
        Pass(reads: ["conv2d_5_tf"], writes: "conv2d_6_tf"),
        Pass(reads: ["conv2d_tf", "conv2d_1_tf", "conv2d_2_tf", "conv2d_3_tf", "conv2d_4_tf", "conv2d_5_tf", "conv2d_6_tf"], writes: "conv2d_last_tf"),
        Pass(reads: ["RESTORED", "conv2d_last_tf"], writes: "MAIN"),
    ]
    private static let tile = UpscaleStatus.anime4kTile
    /// What Restore writes and Upscale reads as its page.
    private static let restored = "RESTORED"
    private static let upscaleStart = passes.firstIndex { $0.writes == restored }! + 1
    private static let pad = 16
    private static let side = tile + 2 * pad

    private let queue: any MTLCommandQueue
    private let pipelines: [any MTLComputePipelineState]
    private let textures: [String: any MTLTexture]
    private let enlarged: any MTLTexture

    /// Throws when this device has no graphics chip that can run it.
    init(bundle: Bundle = .main) throws {
        guard let device = MTLCreateSystemDefaultDevice(), let queue = device.makeCommandQueue() else {
            throw UpscaleError(message: "No graphics chip")
        }
        let library = try device.makeDefaultLibrary(bundle: bundle)
        pipelines = try Self.passes.indices.map { index in
            guard let function = library.makeFunction(name: "anime4k_\(index)") else { throw UpscaleError(message: "anime4k_\(index) is missing") }
            return try device.makeComputePipelineState(function: function)
        }
        func texture(_ format: MTLPixelFormat, side: Int, shared: Bool) throws -> any MTLTexture {
            let descriptor = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: format, width: side, height: side, mipmapped: false)
            descriptor.usage = [.shaderRead, .shaderWrite]
            descriptor.storageMode = shared ? .shared : .private
            guard let texture = device.makeTexture(descriptor: descriptor) else { throw UpscaleError(message: "No room for a tile") }
            return texture
        }
        // The page's tile has 8 bits a channel, every convolution writes half floats.
        var textures = ["MAIN": try texture(.bgra8Unorm, side: Self.side, shared: true)]
        for pass in Self.passes where pass.writes != "MAIN" && textures[pass.writes] == nil { textures[pass.writes] = try texture(.rgba16Float, side: Self.side, shared: false) }
        self.textures = textures
        enlarged = try texture(.bgra8Unorm, side: 2 * Self.side, shared: true)
        self.queue = queue
    }

    func enlarge(_ page: PixelImage, scale: Int, check: () throws -> Void) throws -> PixelImage {
        let double = try twice(page, restore: true, check)
        if scale == 2 { return double }
        let large = try twice(double, restore: false, check)
        return scale == 4 ? large : large.fourToThree()
    }

    private func twice(_ page: PixelImage, restore: Bool, _ check: () throws -> Void) throws -> PixelImage {
        let big = PixelImage(width: page.width * 2, height: page.height * 2)
        for top in stride(from: 0, to: page.height, by: Self.tile) {
            for left in stride(from: 0, to: page.width, by: Self.tile) {
                try check()
                // The tile around this core, inside the page: the kernels repeat the tile's edge, which is the
                // page's edge wherever there's less than `pad` around the core.
                let x = max(0, left - Self.pad), y = max(0, top - Self.pad)
                let width = min(page.width, left + Self.tile + Self.pad) - x, height = min(page.height, top + Self.tile + Self.pad) - y
                try run(page, x: x, y: y, width: width, height: height, restore: restore)
                let core = MTLRegionMake2D(2 * (left - x), 2 * (top - y), 2 * min(Self.tile, page.width - left), 2 * min(Self.tile, page.height - top))
                enlarged.getBytes(big.row(2 * top) + 2 * left * 4, bytesPerRow: big.bytesPerRow, from: core, mipmapLevel: 0)
            }
        }
        return big
    }

    private func run(_ page: PixelImage, x: Int, y: Int, width: Int, height: Int, restore: Bool) throws {
        textures["MAIN"]!.replace(region: MTLRegionMake2D(0, 0, width, height), mipmapLevel: 0, withBytes: page.row(y) + x * 4, bytesPerRow: page.bytesPerRow)
        guard let commands = queue.makeCommandBuffer(), let encoder = commands.makeComputeCommandEncoder() else {
            throw UpscaleError(message: "The graphics chip isn’t available", isTemporary: true)
        }
        var size = SIMD2<Int32>(Int32(width), Int32(height))
        for (pass, pipeline) in zip(Self.passes, pipelines).dropFirst(restore ? 0 : Self.upscaleStart) {
            let isLast = pass.writes == "MAIN"
            encoder.setComputePipelineState(pipeline)
            for (index, name) in pass.reads.enumerated() {
                // A page that was restored already goes straight into Upscale.
                encoder.setTexture(textures[!restore && name == Self.restored ? "MAIN" : name], index: index)
            }
            encoder.setTexture(isLast ? enlarged : textures[pass.writes], index: pass.reads.count)
            encoder.setBytes(&size, length: MemoryLayout.size(ofValue: size), index: 0)
            let scale = isLast ? 2 : 1
            encoder.dispatchThreadgroups(
                MTLSize(width: (scale * width + 7) / 8, height: (scale * height + 7) / 8, depth: 1),
                threadsPerThreadgroup: MTLSize(width: 8, height: 8, depth: 1)
            )
        }
        encoder.endEncoding()
        commands.commit()
        commands.waitUntilCompleted()
        if let error = commands.error {
            // iPadOS takes the graphics chip away as soon as the app is in the background or the screen locks.
            throw UpscaleError(message: error.localizedDescription, isTemporary: (error as? MTLCommandBufferError)?.code == .notPermitted)
        }
    }
}
