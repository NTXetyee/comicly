import Photos
import SwiftUI
import UIKit

/// Saving, sharing and copying one page's image (R7).
@MainActor
@Observable
final class PageExport {
    fileprivate(set) var note: String?
    fileprivate var sharing: SharedFile?

    struct SharedFile: Identifiable {
        let url: URL
        var id: URL { url }
    }

    /// A file other apps know: WebP and AVIF pages become PNG.
    private nonisolated static func portable(_ file: URL) throws -> (data: Data, ending: String) {
        let data = try Data(contentsOf: file)
        guard let kind = ImageKind(head: data) else { throw PageError(message: "Not an image") }
        if [.jpeg, .png, .gif, .heif].contains(kind) { return (data, kind.fileExtension) }
        guard let png = UIImage(data: data)?.pngData() else { throw PageError(message: "Not an image") }
        return (png, "png")
    }

    func save(_ file: URL) {
        Task {
            let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
            guard status == .authorized || status == .limited else {
                return say(String(localized: "Allow Comicly to add photos in the device’s Settings first."))
            }
            do {
                let image = try await Task.detached { try Self.portable(file).data }.value
                try await PHPhotoLibrary.shared().performChanges { @Sendable in PHAssetCreationRequest.forAsset().addResource(with: .photo, data: image, options: nil) }
                say(String(localized: "Image saved to Photos"))
            } catch {
                say(String(localized: "The image couldn’t be saved."))
            }
        }
    }

    func share(_ file: URL, name: String) {
        Task {
            do {
                sharing = SharedFile(url: try await Task.detached {
                    let (data, ending) = try Self.portable(file)
                    let safe = name.map { "/\\:?*\"<>|".contains($0) ? "_" : $0 }
                    let copy = FileManager.default.temporaryDirectory.appendingPathComponent("\(String(safe)).\(ending)")
                    try data.write(to: copy)
                    return copy
                }.value)
            } catch {
                say(String(localized: "The image couldn’t be saved."))
            }
        }
    }

    func copy(_ file: URL) {
        Task {
            guard let data = try? await Task.detached(operation: { try Self.portable(file).data }).value, let image = UIImage(data: data) else { return }
            UIPasteboard.general.image = image
            say(String(localized: "Image copied"))
        }
    }

    private func say(_ text: String) {
        note = text
        UIAccessibility.post(notification: .announcement, argument: text)
        Task {
            try? await Task.sleep(for: .seconds(2.5))
            if note == text { note = nil }
        }
    }
}

extension View {
    /// The share sheet and the short note that say what became of a page's image.
    func pageExport(_ export: PageExport) -> some View { modifier(PageExportModifier(export: export)) }
}

private struct PageExportModifier: ViewModifier {
    @Bindable var export: PageExport
    @Environment(\.palette) var palette

    func body(content: Content) -> some View {
        content
            .overlay(alignment: .bottom) {
                if let note = export.note {
                    Text(note)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.label)
                        .padding(.horizontal, 18)
                        .padding(.vertical, 12)
                        .background(palette.surfaceRaised, in: Capsule())
                        .padding(.bottom, 100)
                        .transition(.opacity)
                }
            }
            .animation(.easeOut(duration: 0.15), value: export.note)
            .sheet(item: $export.sharing) { ShareSheet(items: [$0.url]) }
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: items, applicationActivities: nil) }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
