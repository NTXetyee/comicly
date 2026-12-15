import Foundation

/// Developer-only switches kept on this device (not app settings, so not in the core).
/// Unlocked by tapping the version in Settings › About seven times; shown in Settings › Advanced.
enum DeveloperSettings {
    private static let unlockedKey = "developer.unlocked"
    private static let demoSourcesKey = "developer.demoSources"

    static var isUnlocked: Bool {
        get { UserDefaults.standard.bool(forKey: unlockedKey) }
        set { UserDefaults.standard.set(newValue, forKey: unlockedKey) }
    }

    /// Opens the core with the built-in demo source list. Takes effect on the next launch.
    static var demoSources: Bool {
        get { UserDefaults.standard.bool(forKey: demoSourcesKey) }
        set { UserDefaults.standard.set(newValue, forKey: demoSourcesKey) }
    }
}
