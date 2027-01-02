import SwiftUI

/// Adds a Komga server, or signs in to one again.
struct AddServerSheet: View {
    /// The server to sign in to again; nil to add one.
    var server: ComicServer?
    @Environment(AppServices.self) var services
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette
    @State var address = ""
    @State var usesKey = false
    @State var user = ""
    @State var password = ""
    @State var key = ""
    @State var isBusy = false
    @State var failure: String?
    @FocusState var typing: Field?

    enum Field { case address, user, secret }

    var isComplete: Bool { !address.trimmingCharacters(in: .whitespaces).isEmpty && (usesKey ? !key.isEmpty : !user.isEmpty && !password.isEmpty) }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("192.168.1.10:25600", text: $address)
                        .keyboardType(.URL)
                        .textContentType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .focused($typing, equals: .address)
                        .submitLabel(.next)
                        .onSubmit { typing = usesKey ? .secret : .user }
                        .disabled(server != nil)
                        .accessibilityLabel("Address")
                        .accessibilityIdentifier("server.address")
                } header: {
                    Text("Address").listNote()
                }
                .themedRow()
                Section {
                    Picker("Sign in with", selection: $usesKey) {
                        Text("Password").tag(false)
                        Text("API key").tag(true)
                    }
                    .pickerStyle(.segmented)
                    if usesKey {
                        SecureField("API key", text: $key)
                            .focused($typing, equals: .secret)
                            .submitLabel(.go)
                            .onSubmit(connect)
                            .accessibilityIdentifier("server.key")
                    } else {
                        TextField("Username", text: $user)
                            .textContentType(.username)
                            .keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .focused($typing, equals: .user)
                            .submitLabel(.next)
                            .onSubmit { typing = .secret }
                            .accessibilityIdentifier("server.user")
                        SecureField("Password", text: $password)
                            .textContentType(.password)
                            .focused($typing, equals: .secret)
                            .submitLabel(.go)
                            .onSubmit(connect)
                            .accessibilityIdentifier("server.password")
                    }
                } header: {
                    Text("Sign in").listNote()
                } footer: {
                    VStack(alignment: .leading, spacing: 8) {
                        if let failure { Text(failure).foregroundStyle(palette.danger).accessibilityIdentifier("server.failure") }
                        Text("Kept in the Keychain of this device. Comicly tells the server which pages you’ve read, except in incognito mode.")
                    }
                    .listNote()
                }
                .themedRow()
            }
            .themedList()
            .navigationTitle(server == nil ? "Add Komga server" : "Sign in again")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if isBusy { ProgressView() } else { Button("Connect", action: connect).disabled(!isComplete).accessibilityIdentifier("server.connect") }
                }
            }
        }
        .presentationDetents([.large])
        .interactiveDismissDisabled(isBusy)
        .onAppear {
            guard let server else { return typing = .address }
            (address, user, usesKey) = (server.url, server.user ?? "", server.user == nil)
            typing = .secret
        }
    }

    func connect() {
        guard isComplete, !isBusy else { return }
        (isBusy, failure) = (true, nil)
        Task {
            failure = await services.servers.add(address, usesKey ? .apiKey(key: key) : .password(user: user, password: password))
            isBusy = false
            if failure == nil { dismiss() }
        }
    }
}

/// A server in Browse: its libraries, or what keeps them away.
struct ServerSection: View {
    let server: ComicServer
    let libraries: [SourceInfo]
    let signIn: () -> Void
    let remove: () -> Void
    @Environment(\.palette) var palette

    var body: some View {
        Section {
            if !server.signedIn {
                Button("Sign in again", action: signIn).foregroundStyle(palette.accentText).themedRow()
            } else if server.libraries.isEmpty {
                Text("This server has no libraries you can read.").foregroundStyle(palette.secondaryLabel).themedRow()
            }
            ForEach(libraries) { library in
                NavigationLink(value: AppRoute.source(library, query: nil)) { SourceRow(source: library) }.themedRow()
            }
        } header: {
            HStack {
                Text(Servers.name(server.url)).textCase(nil).listNote()
                Spacer()
                Menu {
                    Button("Sign in again", systemImage: "key", action: signIn)
                    Button("Copy address", systemImage: "doc.on.doc") { UIPasteboard.general.string = server.url }
                    Button("Remove server", systemImage: "trash", role: .destructive, action: remove)
                } label: {
                    Image(systemName: "ellipsis").frame(width: 44, height: 32).contentShape(Rectangle())
                }
                .accessibilityLabel("Options for \(Servers.name(server.url))")
                .accessibilityIdentifier("server.menu")
            }
        }
    }
}
