// swift-tools-version:5.9
// Local package wrapping the generated UniFFI bindings for the Rust core.
// `core/scripts/build-apple.sh` writes ComiclyCoreFFI.xcframework and Sources/ComiclyCore/*.swift;
// both are build outputs and are not committed. Tools version 5.9 keeps the generated code in
// Swift 5 language mode; the app itself builds in Swift 6 mode.
import PackageDescription

let package = Package(
    name: "ComiclyCore",
    platforms: [.iOS(.v17)],
    products: [
        .library(name: "ComiclyCore", targets: ["ComiclyCore"]),
    ],
    targets: [
        .binaryTarget(name: "ComiclyCoreFFI", path: "ComiclyCoreFFI.xcframework"),
        .target(name: "ComiclyCore", dependencies: ["ComiclyCoreFFI"], path: "Sources/ComiclyCore"),
    ]
)
