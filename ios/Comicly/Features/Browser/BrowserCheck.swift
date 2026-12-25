import Observation
import SwiftUI
import WebKit

/// B6: shows a site's browser check in the app and hands its cookies to the core. The user passes the check; Comicly only
/// notices that it did.
@MainActor
@Observable
final class BrowserCheck {
    struct Request: Identifiable {
        let id = UUID()
        let url: URL
    }

    var request: Request?
    @ObservationIgnored private var answer: CheckedContinuation<WebSessionData?, Never>?

    func ask(_ url: String) async -> WebSessionData? {
        // Only while there is a window to show it in.
        guard request == nil, let url = URL(string: url), UIApplication.shared.applicationState != .background else { return nil }
        return await withCheckedContinuation {
            answer = $0
            request = Request(url: url)
        }
    }

    func finish(_ session: WebSessionData?) {
        request = nil
        answer?.resume(returning: session)
        answer = nil
    }
}

struct BrowserCheckView: View {
    let url: URL
    let onDone: (WebSessionData?) -> Void
    @State var page = BrowserPage()
    @Environment(\.palette) var palette

    var body: some View {
        NavigationStack {
            WebPage(web: page.web)
                .ignoresSafeArea(edges: .bottom)
                .safeAreaInset(edge: .top, spacing: 0) {
                    Text("\(ChallengeGate.host(of: url.absoluteString)) asks for a quick browser check. Complete it and Comicly continues by itself. The cookies are only used for this site.")
                        .font(.footnote)
                        .foregroundStyle(palette.secondaryLabel)
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(palette.surface)
                }
                .navigationTitle(url.host() ?? "")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel") { onDone(nil) } }
                    ToolbarItem(placement: .topBarTrailing) { Button("Reload", systemImage: "arrow.clockwise") { page.web.reload() } }
                    // The check may pass without a trace: then the user says so.
                    ToolbarItem(placement: .confirmationAction) { Button("Done") { Task { onDone(await page.session(for: url)) } } }
                }
        }
        .interactiveDismissDisabled()
        .task {
            page.web.load(URLRequest(url: url))
            if let session = await page.passed(url) { onDone(session) }
        }
    }
}

@MainActor
final class BrowserPage {
    let web: WKWebView

    init() {
        let configuration = WKWebViewConfiguration()
        // Nothing of one site's check stays for another.
        configuration.websiteDataStore = .nonPersistent()
        web = WKWebView(frame: .zero, configuration: configuration)
    }

    private func cookies(for url: URL) async -> [HTTPCookie] {
        let host = url.host() ?? ""
        return await web.configuration.websiteDataStore.httpCookieStore.allCookies().filter {
            let domain = $0.domain.hasPrefix(".") ? String($0.domain.dropFirst()) : $0.domain
            return host == domain || host.hasSuffix("." + domain)
        }
    }

    func session(for url: URL) async -> WebSessionData {
        let agent = try? await web.evaluateJavaScript("navigator.userAgent") as? String
        return WebSessionData(cookies: await cookies(for: url).map { "\($0.name)=\($0.value); Domain=\($0.domain); Path=\($0.path)" }, userAgent: agent)
    }

    /// Waits for the cookie these checks give, with the check itself gone from the page.
    func passed(_ url: URL) async -> WebSessionData? {
        while !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(700))
            guard await cookies(for: url).contains(where: { ["cf_clearance", "__ddg2_", "__ddg1_"].contains($0.name) }) else { continue }
            let text = (try? await web.evaluateJavaScript("document.documentElement.outerHTML.slice(0, 20000)") as? String) ?? ""
            if web.isLoading || HTTPPageFetcher.isChallenge(status: 403, server: "cloudflare", mitigated: "", body: Data(text.utf8)) { continue }
            return await session(for: url)
        }
        return nil
    }
}

private struct WebPage: UIViewRepresentable {
    let web: WKWebView
    func makeUIView(context: Context) -> WKWebView { web }
    func updateUIView(_ view: WKWebView, context: Context) {}
}
