import Foundation
import Security

/// Sign-ins in the Keychain: only on this device, out of backups, and readable while the screen is locked (a sync may run
/// then).
struct KeychainSecrets: SecretStore {
    let service: String

    private func query(_ key: String) -> [CFString: Any] {
        [kSecClass: kSecClassGenericPassword, kSecAttrService: service, kSecAttrAccount: key]
    }

    func load(_ key: String) -> String? {
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query(key).merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 } as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult func save(_ secret: String, for key: String) -> Bool {
        let value: [CFString: Any] = [kSecValueData: Data(secret.utf8), kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
        let updated = SecItemUpdate(query(key) as CFDictionary, value as CFDictionary)
        if updated == errSecSuccess { return true }
        if updated == errSecItemNotFound, SecItemAdd(query(key).merging(value) { $1 } as CFDictionary, nil) == errSecSuccess { return true }
        // The old one is no good after this either way.
        delete(key)
        return false
    }

    func delete(_ key: String) { SecItemDelete(query(key) as CFDictionary) }
}

struct KeychainTokenStore: TokenStore {
    private let secrets = KeychainSecrets(service: "app.comicly.trackers")

    func load(_ tracker: Tracker) -> String? { secrets.load(tracker.storageKey) }
    @discardableResult func save(_ token: String, for tracker: Tracker) -> Bool { secrets.save(token, for: tracker.storageKey) }
    func delete(_ tracker: Tracker) { secrets.delete(tracker.storageKey) }
}
