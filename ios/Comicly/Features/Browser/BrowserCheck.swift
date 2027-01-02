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
            if let session = await page.passed(url) { onDone(session) }
        }
    }
}

@MainActor
final class BrowserPage: NSObject, WKNavigationDelegate {
    let web: WKWebView
    private var url: URL?
    private var status = 200
    private var isMitigated = false
    private var frontPageTried = false
    private var answer: CheckedContinuation<Void, Never>?

    override init() {
        let configuration = WKWebViewConfiguration()
        // Nothing of one site's check stays for another.
        configuration.websiteDataStore = .nonPersistent()
        web = WKWebView(frame: .zero, configuration: configuration)
        super.init()
        web.navigationDelegate = self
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

    /// Opens the address and waits until the site itself is there. Whether the session works is the core's call, on the retry.
    func passed(_ url: URL) async -> WebSessionData? {
        self.url = url
        await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                answer = continuation
                web.load(URLRequest(url: url))
            }
        } onCancel: {
            Task { @MainActor in self.finish() }
        }
        return Task.isCancelled ? nil : await session(for: url)
    }

    private func finish() {
        answer?.resume()
        answer = nil
    }

    func webView(_ web: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
        // Not into other apps.
        ["http", "https", "about", "blob", "data"].contains(action.request.url?.scheme?.lowercased() ?? "") ? .allow : .cancel
    }

    func webView(_ web: WKWebView, decidePolicyFor response: WKNavigationResponse) async -> WKNavigationResponsePolicy {
        if response.isForMainFrame, let http = response.response as? HTTPURLResponse {
            status = http.statusCode
            isMitigated = http.value(forHTTPHeaderField: "cf-mitigated")?.lowercased().contains("challenge") == true
        }
        return .allow
    }

    func webView(_ web: WKWebView, didFinish navigation: WKNavigation?) {
        switch CheckPage.judge(status: status, title: web.title, mitigated: isMitigated) {
        case .check: break
        case .passed: finish()
        case .notAPage:
            guard !frontPageTried, let url, let front = CheckPage.frontPage(url) else { return }
            frontPageTried = true
            web.load(URLRequest(url: front))
        }
    }
}

private struct WebPage: UIViewRepresentable {
    let web: WKWebView
    func makeUIView(context: Context) -> WKWebView { web }
    func updateUIView(_ view: WKWebView, context: Context) {}
}
