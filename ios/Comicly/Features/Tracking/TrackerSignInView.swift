import AuthenticationServices
import SwiftUI
import UIKit

/// Signs in on a tracker's own page in the system's sign-in window, which only gives back the address it ended on.
@MainActor
final class WebSignIn: NSObject, ASWebAuthenticationPresentationContextProviding {
    private var session: ASWebAuthenticationSession?

    /// nil when the user closed the window.
    func run(_ url: URL, scheme: String = "comicly") async throws -> URL? {
        try await withCheckedThrowingContinuation { continuation in
            // The system answers on a thread of its own choice.
            let session = ASWebAuthenticationSession(url: url, callbackURLScheme: scheme) { @Sendable address, error in
                if let address {
                    continuation.resume(returning: address)
                } else if (error as? ASWebAuthenticationSessionError)?.code == .canceledLogin {
                    continuation.resume(returning: nil)
                } else {
                    continuation.resume(throwing: error ?? URLError(.unknown))
                }
            }
            session.presentationContextProvider = self
            self.session = session
            if !session.start() { continuation.resume(throwing: URLError(.cannotLoadFromNetwork)) }
        }
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        return scenes.flatMap(\.windows).first(where: \.isKeyWindow) ?? ASPresentationAnchor()
    }
}

/// Connects a tracker: its web page, or a form for the two that take a password. Attach once per screen; set `tracker` to
/// start.
struct TrackerSignInFlow: ViewModifier {
    @Binding var tracker: Tracker?
    var onDone: (Tracker) -> Void = { _ in }
    @Environment(AppServices.self) var services
    @State var web = WebSignIn()
    @State var form: Tracker?
    @State var failure: String?

    func body(content: Content) -> some View {
        let state = services.tracking.signIn
        content
            .onChange(of: tracker) { _, wanted in
                guard let wanted else { return }
                tracker = nil
                if wanted.usesPassword { form = wanted } else { Task { await signInOnWeb(wanted) } }
            }
            .sheet(item: Binding(get: { form.map(FormTracker.init) }, set: { form = $0?.tracker })) { PasswordSignInSheet(tracker: $0.tracker).onSheet() }
            .onChange(of: state) { _, state in
                // The form shows its own errors.
                if let done = state.done {
                    form = nil
                    services.tracking.consumeSignIn()
                    onDone(done)
                } else if let error = state.error, form == nil {
                    failure = error
                    services.tracking.consumeSignIn()
                }
            }
            .errorAlert($failure, title: "The sign-in didn’t finish")
    }

    struct FormTracker: Identifiable {
        let tracker: Tracker
        var id: String { tracker.storageKey }
    }

    func signInOnWeb(_ tracker: Tracker) async {
        do {
            guard let url = URL(string: try await services.tracking.service.signInURL(tracker)), let address = try await web.run(url) else { return }
            await services.tracking.finishSignIn(tracker, redirect: address.absoluteString)
        } catch {
            failure = error.localizedDescription
        }
    }
}

/// Kitsu and MangaUpdates: name and password go to the tracker once and aren't kept.
struct PasswordSignInSheet: View {
    let tracker: Tracker
    @Environment(AppServices.self) var services
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette
    @State var user = ""
    @State var password = ""
    @FocusState var typing: Field?

    enum Field { case user, password }

    var body: some View {
        let state = services.tracking.signIn
        NavigationStack {
            Form {
                Section {
                    TextField(tracker == .kitsu ? "Email" : "Username", text: $user)
                        .textContentType(tracker == .kitsu ? .emailAddress : .username)
                        .keyboardType(tracker == .kitsu ? .emailAddress : .default)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .focused($typing, equals: .user)
                        .submitLabel(.next)
                        .onSubmit { typing = .password }
                        .accessibilityIdentifier("signin.user")
                    SecureField("Password", text: $password).textContentType(.password).focused($typing, equals: .password).submitLabel(.go).onSubmit(signIn).accessibilityIdentifier("signin.password")
                } footer: {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Comicly sends these to \(tracker.displayName) once to sign in. The password isn’t kept.")
                        if let error = state.error { Text(error).foregroundStyle(palette.danger) }
                    }
                    .listNote()
                }
                .themedRow()
            }
            .themedList()
            .navigationTitle("Connect \(tracker.displayName)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if state.busy != nil { ProgressView() } else { Button("Sign in", action: signIn).disabled(user.isEmpty || password.isEmpty) }
                }
            }
        }
        .presentationDetents([.medium, .large])
        // Typing is the only thing to do here.
        .onAppear { typing = .user }
        .onDisappear { if services.tracking.signIn.done == nil { services.tracking.dismissSignIn() } }
    }

    func signIn() {
        guard !user.isEmpty, !password.isEmpty else { return }
        Task { await services.tracking.signIn(tracker, user: user.trimmingCharacters(in: .whitespaces), password: password) }
    }
}
