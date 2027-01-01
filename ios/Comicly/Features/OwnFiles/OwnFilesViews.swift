import SwiftUI
import UniformTypeIdentifiers

enum OwnFileTypes {
    /// What the file picker offers. Apps don't agree on what a CBZ is called, so every name for it counts.
    static let all: [UTType] = [.zip, .pdf, .epub] + UTType.types(tag: "cbz", tagClass: .filenameExtension, conformingTo: nil)
}

/// "Add files…" in the library. Turns while files are being added.
struct AddFilesButton: View {
    let files: OwnFiles
    let folderIDs: [Int64]
    @State var picks = false

    var body: some View {
        Group {
            if files.isAdding {
                ProgressView().accessibilityLabel("Adding files…")
            } else {
                Button("Add files…", systemImage: "plus") { picks = true }.accessibilityIdentifier("library.addFiles")
            }
        }
        .fileImporter(isPresented: $picks, allowedContentTypes: OwnFileTypes.all, allowsMultipleSelection: true) { result in
            switch result {
            case .success(let urls): Task { await files.add(urls, folderIDs: folderIDs) }
            case .failure(let error): files.errorMessage = error.localizedDescription
            }
        }
    }
}

/// Which files weren't added, over whatever is on screen.
struct OwnFilesProblems: ViewModifier {
    @Bindable var files: OwnFiles

    func body(content: Content) -> some View {
        content
            .alert(
                plural(files.problems.count, String(localized: "1 file wasn’t added"), String(localized: "\(files.problems.count.formatted()) files weren’t added")),
                isPresented: Binding(get: { !files.problems.isEmpty }, set: { if !$0 { files.problems = [] } })
            ) {
                Button("Close", role: .cancel) {}
            } message: {
                Text(files.problems.map { "\($0.name): \(coreText($0.reason))" }.joined(separator: "\n"))
            }
            .alert("The files weren’t added", isPresented: Binding(get: { files.errorMessage != nil }, set: { if !$0 { files.errorMessage = nil } })) {
                Button("Close", role: .cancel) {}
            } message: {
                Text(files.errorMessage ?? "")
            }
    }
}
