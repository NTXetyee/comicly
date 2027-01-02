import SwiftUI
import UIKit

/// Loads covers with the source's request headers (`image_request`), downsampled and cached.
actor ImageLoader {
    static let shared = ImageLoader()

    private let cache = NSCache<NSString, UIImage>()
    private var inFlight: [String: Task<UIImage?, Never>] = [:]

    /// Covers stay on the device: the library shows them at once and without a network.
    private let session: URLSession = {
        let configuration = URLSessionConfiguration.default
        configuration.urlCache = URLCache(memoryCapacity: 4 << 20, diskCapacity: 300 << 20, directory: FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("covers"))
        configuration.requestCachePolicy = .returnCacheDataElseLoad
        configuration.httpShouldSetCookies = false
        return URLSession(configuration: configuration)
    }()

    init() {
        cache.totalCostLimit = 96 * 1024 * 1024
    }

    func image(client: CoreClient, sourceID: String, url: String) async -> UIImage? {
        let cacheKey = "\(sourceID)|\(url)" as NSString
        if let cached = cache.object(forKey: cacheKey) { return cached }
        if let task = inFlight[cacheKey as String] { return await task.value }

        if !UITesting.loads(url) {
            let drawn = UITesting.cover(UITesting.seed(url))
            cache.setObject(drawn, forKey: cacheKey, cost: 300 * 450 * 4)
            return drawn
        }
        let session = session
        let task = Task<UIImage?, Never> {
            if OwnPage.has(url) {
                return await Task.detached {
                    if let pdf = OwnPage.pdf(url) { return PDFPages.draw(pdf.path, page: pdf.page, width: 480).map { UIImage(cgImage: $0) } }
                    guard let image = (try? ownPage(url: url)).flatMap(UIImage.init(data:)) else { return nil }
                    return await image.byPreparingThumbnail(ofSize: fitting(image.size)) ?? image
                }.value
            }
            guard let request = try? await client.imageRequest(sourceID: sourceID, url: url),
                  let target = URL(string: request.url) else { return nil }
            var urlRequest = URLRequest(url: target)
            for (name, value) in request.headers {
                urlRequest.setValue(value, forHTTPHeaderField: name)
            }
            var answer = try? await session.data(for: urlRequest)
            if let status = (answer?.1 as? HTTPURLResponse)?.statusCode, [401, 403, 406].contains(status), request.headers.keys.contains(where: { $0.lowercased() == "user-agent" }) {
                // Some image hosts turn away a browser's user agent that a source sets: once more as Comicly, as pages do.
                urlRequest.setValue(nil, forHTTPHeaderField: "User-Agent")
                answer = try? await session.data(for: urlRequest)
            }
            guard let data = answer?.0, let image = UIImage(data: data) else { return nil }
            return await image.byPreparingThumbnail(ofSize: fitting(image.size)) ?? image
        }
        inFlight[cacheKey as String] = task
        let image = await task.value
        inFlight[cacheKey as String] = nil
        if let image {
            cache.setObject(image, forKey: cacheKey, cost: Int(image.size.width * image.size.height * image.scale * image.scale * 4))
        }
        return image
    }
}

/// A cover's size in memory: 480 pixels wide, in its own proportions.
private func fitting(_ size: CGSize) -> CGSize {
    let scale = min(1, 480 / max(size.width, 1))
    return CGSize(width: max(1, size.width * scale), height: max(1, size.height * scale))
}

/// A 2:3 cover. Shows a themed placeholder until (or unless) the image loads.
struct CoverImage: View {
    let sourceID: String
    let url: String?
    var cornerRadius: CGFloat = 10

    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var image: UIImage?

    var body: some View {
        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
            .fill(palette.surfaceRaised)
            .aspectRatio(2 / 3, contentMode: .fit)
            .overlay {
                if let image {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                } else {
                    Image(systemName: "book.closed")
                        .font(.title2)
                        .foregroundStyle(palette.tertiaryLabel)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
            .accessibilityHidden(true)
            .task(id: url) {
                guard let url, let client = app.client else {
                    image = nil
                    return
                }
                image = await ImageLoader.shared.image(client: client, sourceID: sourceID, url: url)
            }
    }
}

/// Cover with the title on it or below it, used in browse, search and library grids.
struct CoverTile<Badges: View>: View {
    let sourceID: String
    let coverURL: String?
    let title: String
    var titleMode: CoverTitleMode = .onCover
    /// The title's key at its source, for the language badge; nil leaves the badge out.
    var key: String?
    @ViewBuilder var badges: Badges
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            CoverImage(sourceID: sourceID, url: coverURL)
                .overlay(alignment: .bottomLeading) {
                    if titleMode == .onCover {
                        Text(title)
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.white)
                            .lineLimit(2)
                            .padding([.horizontal, .bottom], 8)
                            .padding(.top, CoverShade.fade)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background { CoverShade() }
                    }
                }
                .overlay(alignment: .topLeading) { if let key { LanguageBadge(sourceID: sourceID, key: key).padding(6) } }
                .overlay(alignment: .topTrailing) { badges.padding(6) }
            if titleMode == .below {
                Text(title)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(palette.label)
                    .lineLimit(2)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel([title, key.flatMap { app.languages.name(sourceID: sourceID, key: $0) }].compactMap { $0 }.joined(separator: ", "))
    }
}

/// The shade under a title on its cover. It is done fading in where the text starts: on a white cover the first of two
/// lines is 5.7:1 that way.
private struct CoverShade: View {
    static let fade: CGFloat = 24

    var body: some View {
        GeometryReader { place in
            LinearGradient(
                stops: [
                    .init(color: .clear, location: 0),
                    .init(color: .black.opacity(0.6), location: min(1, Self.fade / max(place.size.height, 1))),
                    .init(color: .black.opacity(0.8), location: 1),
                ],
                startPoint: .top, endPoint: .bottom
            )
            .clipShape(UnevenRoundedRectangle(bottomLeadingRadius: 10, bottomTrailingRadius: 10))
        }
    }
}

extension CoverTile where Badges == EmptyView {
    init(sourceID: String, coverURL: String?, title: String, titleMode: CoverTitleMode = .onCover, key: String? = nil) {
        self.init(sourceID: sourceID, coverURL: coverURL, title: title, titleMode: titleMode, key: key) { EmptyView() }
    }
}
