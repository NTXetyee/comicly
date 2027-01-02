import Foundation
import Observation

/// The reader's comic servers and their sign-ins. Each library of a server is a source, so nothing else knows about servers.
@MainActor
@Observable
final class Servers {
    private(set) var all: [ComicServer] = []
    /// Servers being asked for their libraries.
    private(set) var busy: Set<String> = []
    var errorMessage: String?

    @ObservationIgnored private let client: CoreClient
    @ObservationIgnored private let secrets: any SecretStore
    @ObservationIgnored private var follower: Follower?

    init(client: CoreClient, secrets: any SecretStore) {
        (self.client, self.secrets) = (client, secrets)
        // At once: the first screen already asks for covers, which need the sign-in.
        for server in (try? client.now { try $0.servers() }) ?? [] {
            let secret = secrets.load(server.url)
            try? client.now { $0.useServerSignIn(url: server.url, secret: secret) }
        }
        follower = Follower(client) { [weak self] event in
            if case .sourcesChanged = event { Task { await self?.load() } }
        }
    }

    func load() async { all = (try? await client.run { try $0.servers() }) ?? all }

    /// Adds a server or signs in to it again. The reason when it doesn't work.
    func add(_ address: String, _ signIn: ServerSignIn) async -> String? {
        if let problem = Self.problem(address) { return problem }
        do {
            let added = try await client.run { try $0.addServer(address: address, signIn: signIn) }
            secrets.save(added.secret, for: added.server.url)
            await load()
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    /// Asks every server for its libraries again. Quietly: what is there stays usable.
    func refresh() async {
        for server in all where server.signedIn { _ = try? await client.run { try $0.refreshServer(url: server.url) } }
        await load()
    }

    func remove(_ server: ComicServer) async {
        busy.insert(server.url)
        defer { busy.remove(server.url) }
        do {
            try await client.run { try $0.removeServer(url: server.url) }
            secrets.delete(server.url)
            await load()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    /// iOS only loads pictures over plain http from IP addresses, names without a dot and `.local` names (Info.plist,
    /// NSAllowsLocalNetworking). Better said here than shown as covers that never come.
    nonisolated static func problem(_ address: String) -> String? {
        let typed = address.trimmingCharacters(in: .whitespacesAndNewlines)
        // Without http or https the core takes http only for addresses at home, a few of which iOS doesn't count as such.
        let plain = typed.lowercased().hasPrefix("http://")
        guard plain || !typed.contains("://"), let host = URLComponents(string: plain ? typed : "http://\(typed)")?.host?.lowercased() else { return nil }
        let isIP = host.contains(":") || host.split(separator: ".", omittingEmptySubsequences: false).allSatisfy { UInt8($0) != nil }
        if isIP || !host.contains(".") || host.hasSuffix(".local") { return nil }
        guard plain || [".lan", ".home", ".home.arpa", ".internal"].contains(where: host.hasSuffix) else { return nil }
        return String(localized: "iOS doesn’t allow http for \(host). Use https, or the server’s IP address, such as http://192.168.1.10:25600.")
    }

    /// "nas:25600", as a name for the server.
    nonisolated static func name(_ url: String) -> String {
        guard let parts = URLComponents(string: url), let host = parts.host else { return url }
        return host + (parts.port.map { ":\($0)" } ?? "") + parts.path
    }
}
