// Runs the app's Core ML engine on a Mac, on everything the Mac has, and compares the pictures with the references
// UpscaleOutputTests uses: upscale-on-mac.sh. Core ML in a simulator is not the one of a device or a Mac.
import CoreML
import Foundation
import ImageIO

/// The core's type, which nothing here needs.
enum UpscaleModel { case animeVideoV3, anime4K }

func picture(_ folder: String, _ name: String) throws -> PixelImage {
    guard let source = CGImageSourceCreateWithURL(URL(fileURLWithPath: "\(folder)/\(name).webp") as CFURL, nil) else { throw UpscaleError(message: "No \(name)") }
    return try PixelImage(source: source)
}

/// The 3× and 4× references show a part of the page: left 190, top 190.
func difference(_ got: PixelImage, _ want: PixelImage, _ scale: Int) -> (largest: Int, mean: Double) {
    let corner = want.width == got.width ? 0 : 190 * scale
    var largest = 0, sum = 0
    for y in 0..<want.height {
        let a = got.row(corner + y).assumingMemoryBound(to: UInt8.self) + corner * 4, b = want.row(y).assumingMemoryBound(to: UInt8.self)
        for x in 0..<want.width { for c in 0..<3 {
            let d = abs(Int(a[x * 4 + c]) - Int(b[x * 4 + c]))
            largest = max(largest, d)
            sum += d
        } }
    }
    return (largest, Double(sum) / Double(want.width * want.height * 3))
}

@main
struct UpscaleOnMac {
    static func main() async throws {
        let models = Bundle(path: CommandLine.arguments[1])!, references = CommandLine.arguments[2]
        print("Core ML can use: \(MLComputeDevice.allComputeDevices)")
        let page = try picture(references, "page")
        var isGood = true
        for device in UpscaleDevice.allCases {
            for scale in [2, 3, 4] {
                let engine = AnimeVideoEngine(device: device, bundle: models)
                guard try await engine.runsOnDevice(scale: scale) else { print("MEASURED \(device) \(scale)×: not on this Mac"); continue }
                do {
                    _ = try engine.enlarge(page, scale: scale) {}
                    let start = ContinuousClock.now
                    let big = try engine.enlarge(page, scale: scale) {}
                    let time = ContinuousClock.now - start
                    let found = difference(big, try picture(references, "animevideov3_x\(scale)"), scale)
                    let isClose = found.largest <= 3 && found.mean < 0.6
                    print("MEASURED \(device) \(scale)×: largest difference \(found.largest), mean \(found.mean), \(time) for \(page.width)×\(page.height)\(isClose ? "" : " WRONG")")
                    if !isClose { isGood = false }
                } catch {
                    print("MEASURED \(device) \(scale)×: error: \(error)")
                    isGood = false
                }
            }
        }
        exit(isGood ? 0 : 1)
    }
}
