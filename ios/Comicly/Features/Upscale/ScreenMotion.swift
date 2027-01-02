import Foundation

/// Whether a page is moving on screen. Upscaling on the graphics chip holds its next tile back meanwhile: the chip also
/// draws, and a tile takes longer than a frame has. For any thread.
final class ScreenMotion: @unchecked Sendable {
    static let shared = ScreenMotion()

    /// A page counts as still this long after its last movement.
    private let rest: TimeInterval
    /// Somebody who never stops scrolling still gets a sharper page now and then.
    private let longest: TimeInterval
    private let lock = NSLock()
    private var last = Date.distantPast

    init(rest: TimeInterval = 0.2, longest: TimeInterval = 3) {
        self.rest = rest
        self.longest = longest
    }

    func moved() { lock.withLock { last = Date() } }

    var isMoving: Bool { lock.withLock { Date().timeIntervalSince(last) < rest } }

    /// Holds the caller's thread until nothing moves. `check` may throw to stop.
    func waitUntilStill(_ check: () throws -> Void) rethrows {
        let end = Date().addingTimeInterval(longest)
        while isMoving, Date() < end {
            try check()
            Thread.sleep(forTimeInterval: 0.02)
        }
    }
}
