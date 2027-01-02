import Foundation

/// Sync through Google Drive without its app. The core does it all; this gets the sign-in and keeps it. A stand-in in tests.
@MainActor
protocol GoogleDrive {
    /// False in a build without Google's ID for Comicly: then nothing about it is shown.
    var isAvailable: Bool { get }

    /// Google's page, and syncing is on. False when the user closed it.
    func signIn(deviceName: String) async throws -> Bool
    func forget() async
}

/// Google's own page in the system's sign-in window: Comicly never sees a password.
@MainActor
final class CoreGoogleDrive: GoogleDrive {
    private let client: CoreClient
    private let store: any SecretStore
    /// Shows a page until it goes to an address with this scheme; nil when the user closed it.
    private let show: @MainActor (_ page: URL, _ scheme: String) async throws -> URL?

    private static let key = "google-drive"

    init(client: CoreClient, store: any SecretStore, show: @escaping @MainActor (_ page: URL, _ scheme: String) async throws -> URL?) {
        self.client = client
        self.store = store
        self.show = show
    }

    var isAvailable: Bool { googleDriveAppRedirect() != nil }

    /// The kept sign-in reaches the core: at every start, before the first round.
    func restore() async {
        let token = store.load(Self.key)
        try? await client.run { $0.googleDriveUseToken(token: token) }
    }

    func signIn(deviceName: String) async throws -> Bool {
        guard let redirect = googleDriveAppRedirect(), let scheme = URL(string: redirect)?.scheme else { return false }
        guard let page = URL(string: try await client.run({ try $0.googleDriveSignInUrl(redirectUri: redirect) })) else { return false }
        guard let answer = try await show(page, scheme)?.absoluteString else { return false }
        let token = try await client.run { try $0.googleDriveFinishSignIn(callbackUrl: answer, deviceName: deviceName) }
        store.save(token, for: Self.key)
        return true
    }

    func forget() async {
        store.delete(Self.key)
        try? await client.run { $0.googleDriveUseToken(token: nil) }
    }
}
