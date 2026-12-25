import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Loads page images with the source's headers. When the image host asks for a browser check (B6) it is
/// shown once, and this page and the later ones are asked for with that session; a host whose check
/// was closed isn't asked again for a while.
actor HTTPPageFetcher: PageFetcher {
    private enum Answer { case ok, refused, challenge }

    private let gate: ChallengeGate?
    private let session: URLSession
    private let now: @Sendable () -> Date
    private var declined: [String: Date] = [:]

    init(gate: ChallengeGate?, session: URLSession = HTTPPageFetcher.defaultSession, now: @escaping @Sendable () -> Date = { Date() }) {
        self.gate = gate
        self.session = session
        self.now = now
    }

    static let defaultSession: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 30
        configuration.httpShouldSetCookies = false
        configuration.httpMaximumConnectionsPerHost = 6
        configuration.urlCache = nil
        return URLSession(configuration: configuration)
    }()

    func fetch(url: String, headers: [String: String], into file: URL) async throws {
        // STUB (CORE_REQUESTS #17): a chapter's headers were made before a check passed meanwhile, so the
        // session goes in here; the core should hand out fresh ones. The headers as they are may be the
        // newer ones, and another page's check may have passed while this one was asked for.
        var tried: Set<WebSessionData?> = []
        var answer = Answer.challenge
        for attempt in 0..<3 where answer == .challenge {
            let session = attempt == 1 ? nil : await gate?.known(url)
            guard tried.insert(session).inserted else { continue }
            answer = try await send(url, Self.headers(headers, with: session), file)
        }
        if answer == .ok { return }
        if answer == .challenge {
            guard let session = await pass(url) else { throw PageError(message: "The browser check was closed") }
            if try await send(url, Self.headers(headers, with: session), file) == .ok { return }
        } else if headers.keys.contains(where: { $0.lowercased() == "user-agent" }) {
            // Some image hosts turn away a browser's user agent that a source sets: once more as Comicly.
            if try await send(url, headers.filter { $0.key.lowercased() != "user-agent" }, file) == .ok { return }
        }
        throw PageError(message: "The page was refused")
    }

    private func pass(_ url: String) async -> WebSessionData? {
        let host = ChallengeGate.host(of: url)
        if let until = declined[host], until > now() { return nil }
        let session = await gate?.pass(url)
        if session == nil { declined[host] = now().addingTimeInterval(5 * 60) }
        return session
    }

    private func send(_ url: String, _ headers: [String: String], _ file: URL) async throws -> Answer {
        guard let address = URL(string: url) else { throw PageError(message: "Bad address") }
        var request = URLRequest(url: address)
        // The system unpacks an answer only when it asked for the packing itself.
        for (name, value) in headers where name.lowercased() != "accept-encoding" { request.setValue(value, forHTTPHeaderField: name) }
        if !headers.keys.contains(where: { $0.lowercased() == "user-agent" }) { request.setValue(Self.appUserAgent, forHTTPHeaderField: "User-Agent") }
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw PageError(message: "Bad answer") }
        func header(_ name: String) -> String { http.value(forHTTPHeaderField: name) ?? "" }
        if Self.isChallenge(status: http.statusCode, server: header("Server"), mitigated: header("cf-mitigated"), body: data.prefix(16 * 1024)) {
            return .challenge
        }
        guard (200..<300).contains(http.statusCode), ImageKind(head: data) != nil else { return .refused }
        try data.write(to: file)
        return .ok
    }

    static var appUserAgent: String {
        "Comicly/\(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0") (iOS)"
    }

    /// Whether an answer is a browser check (Cloudflare, DDoS-Guard), told apart as the core does.
    static func isChallenge(status: Int, server: String, mitigated: String, body: Data) -> Bool {
        if mitigated.lowercased().contains("challenge") { return true }
        let server = server.lowercased()
        guard [403, 429, 503].contains(status), server.contains("cloudflare") || server.contains("ddos-guard") else { return false }
        // Those hosts also just refuse; only a check has one of these on its page.
        let page = String(decoding: body, as: UTF8.self).lowercased()
        return ["challenge-platform", "just a moment", "cf-chl", "checking your browser", "ddos-guard"].contains { page.contains($0) }
    }

    /// The headers with the session's cookies (name=value parts) and user agent.
    static func headers(_ headers: [String: String], with session: WebSessionData?) -> [String: String] {
        guard let session else { return headers }
        var result = headers.filter { name, _ in
            name.lowercased() != "cookie" && !(session.userAgent != nil && name.lowercased() == "user-agent")
        }
        let cookies = session.cookies.compactMap { cookie -> String? in
            let pair = cookie.prefix { $0 != ";" }.trimmingCharacters(in: .whitespaces)
            return pair.contains("=") ? pair : nil
        }
        if !cookies.isEmpty { result["Cookie"] = cookies.joined(separator: "; ") }
        if let agent = session.userAgent { result["User-Agent"] = agent }
        return result
    }
}
