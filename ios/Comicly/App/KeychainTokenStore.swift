import Foundation
import Security

/// Tracker sign-ins in the Keychain: only on this device, out of backups, and readable while the screen is locked (a sync
/// may run then).
struct KeychainTokenStore: TokenStore {
    private func query(_ tracker: Tracker) -> [CFString: Any] {
        [kSecClass: kSecClassGenericPassword, kSecAttrService: "app.comicly.trackers", kSecAttrAccount: tracker.storageKey]
    }

    func load(_ tracker: Tracker) -> String? {
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query(tracker).merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 } as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult func save(_ token: String, for tracker: Tracker) -> Bool {
        let value: [CFString: Any] = [kSecValueData: Data(token.utf8), kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
        let updated = SecItemUpdate(query(tracker) as CFDictionary, value as CFDictionary)
        if updated == errSecSuccess { return true }
        if updated == errSecItemNotFound, SecItemAdd(query(tracker).merging(value) { $1 } as CFDictionary, nil) == errSecSuccess { return true }
        // The old token is no good after this either way.
        delete(tracker)
        return false
    }

    func delete(_ tracker: Tracker) { SecItemDelete(query(tracker) as CFDictionary) }
}
