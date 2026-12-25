import SwiftUI

/// R8: the original on the left of the divider, the upscaled page on the right. Drag to compare, pinch to look closer.
struct CompareView: View {
    let page: Int
    let store: PageStore
    /// "AnimeVideo v3 · 2×"
    let title: String
    let onClose: () -> Void
    @Environment(\.palette) var palette
    @Environment(\.displayScale) var displayScale
    @State var divider: CGFloat = 0.5
    @State var zoom: CGFloat = 1
    @State var offset = CGSize.zero
    @State var original: CGImage?
    @State var upscaled: CGImage?
    @GestureState var pinch: CGFloat = 1
    @GestureState var drag = CGSize.zero

    var body: some View {
        GeometryReader { space in
            let scale = min(max(zoom * pinch, 1), 6)
            let shift = CGSize(width: offset.width + drag.width, height: offset.height + drag.height)
            ZStack {
                Color.black
                picture(original, scale, shift)
                picture(upscaled, scale, shift)
                    .mask(alignment: .trailing) { Rectangle().frame(width: space.size.width * (1 - divider)) }
                handle(space.size)
                labels
            }
            .contentShape(Rectangle())
            .gesture(
                MagnifyGesture().updating($pinch) { value, state, _ in state = value.magnification }
                    .onEnded { zoom = min(max(zoom * $0.magnification, 1), 6); if zoom == 1 { offset = .zero } }
                    .simultaneously(with: DragGesture().updating($drag) { value, state, _ in if zoom > 1 { state = value.translation } }
                        .onEnded { if zoom > 1 { offset.width += $0.translation.width; offset.height += $0.translation.height } })
            )
            .onTapGesture(count: 2) {
                withAnimation(.easeOut(duration: 0.2)) { (zoom, offset) = zoom > 1 ? (1, .zero) : (3, .zero) }
            }
            .task {
                guard let own = store.original(page), let big = store.image(page) else { return }
                original = await PageDecoder.shared.decode(own, width: own.size.width)
                upscaled = await PageDecoder.shared.decode(big, width: big.size.width)
            }
        }
        .ignoresSafeArea()
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Page \(page + 1), original and upscaled")
        .accessibilityAction(.escape, onClose)
    }

    @ViewBuilder
    func picture(_ image: CGImage?, _ scale: CGFloat, _ shift: CGSize) -> some View {
        if let image {
            Image(decorative: image, scale: 1)
                .resizable()
                // The difference is in the pixels: nothing may smooth them.
                .interpolation(scale > 2 ? .none : .high)
                .scaledToFit()
                .scaleEffect(scale)
                .offset(shift)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    func handle(_ size: CGSize) -> some View {
        ZStack {
            Rectangle().fill(palette.accent).frame(width: 2)
            Image(systemName: "arrow.left.and.right")
                .font(.headline)
                .foregroundStyle(palette.onAccent)
                .frame(width: 44, height: 44)
                .background(palette.accent, in: Circle())
        }
        .frame(width: 44)
        .contentShape(Rectangle())
        .position(x: size.width * divider, y: size.height / 2)
        .highPriorityGesture(DragGesture(coordinateSpace: .named("compare")).onChanged { divider = min(max($0.location.x / max(size.width, 1), 0.02), 0.98) })
        .accessibilityLabel("Divider")
        .accessibilityValue("\(Int(divider * 100))% original")
        .accessibilityAdjustableAction { divider = min(max(divider + ($0 == .increment ? 0.1 : -0.1), 0), 1) }
    }

    var labels: some View {
        VStack {
            HStack {
                label("Original")
                Spacer()
                Button(action: onClose) {
                    Label("Close", systemImage: "xmark").labelStyle(.iconOnly).font(.body.weight(.bold)).foregroundStyle(palette.label)
                        .frame(width: 44, height: 44).background(palette.surface, in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("compare.close")
                Spacer()
                label(LocalizedStringKey(title))
            }
            Spacer()
        }
        .padding(.horizontal, 16)
        .padding(.top, 36)
    }

    func label(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .font(.footnote.weight(.semibold))
            .foregroundStyle(palette.label)
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(palette.surface, in: Capsule())
    }
}
