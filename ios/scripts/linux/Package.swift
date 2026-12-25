// swift-tools-version:6.0
// Used by ../linux-check.sh only: the app's files that don't need Apple's frameworks, the generated
// core bindings and the unit tests, compiled against the real core on Linux.
import PackageDescription

let package = Package(
    name: "ComiclyLogic",
    targets: [
        .systemLibrary(name: "ComiclyCoreFFI", path: "Sources/ComiclyCoreFFI"),
        .target(name: "ComiclyCore", dependencies: ["ComiclyCoreFFI"], path: "Sources/ComiclyCore", swiftSettings: [.swiftLanguageMode(.v5)]),
        .target(
            name: "Comicly",
            dependencies: ["ComiclyCore"],
            path: "Sources/Comicly",
            swiftSettings: [.swiftLanguageMode(.v6)]
        ),
        .testTarget(name: "ComiclyTests", dependencies: ["Comicly"], path: "Tests/ComiclyTests"),
    ]
)
