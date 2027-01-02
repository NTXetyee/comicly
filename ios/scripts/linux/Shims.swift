// Linux only: what the app's logic uses and Foundation on Linux doesn't have.
import Foundation

extension String {
    /// The app's texts are English; on Linux they are used as written.
    init(localized text: String) { self = text }
}

extension URL {
    func startAccessingSecurityScopedResource() -> Bool { false }
    func stopAccessingSecurityScopedResource() {}
}

/// The Keychain is Apple's.
enum KeychainSecrets { static func forgetAll() {} }
