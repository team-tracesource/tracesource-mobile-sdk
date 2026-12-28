import ImageIO
import SwiftUI

/// The photo with a frame around each region. Not right is a whole line, not sure is dashed, so colour is not alone.
public struct RegionPhoto: View {
    @State private var photo: CGImage?
    private let jpeg: Data
    private let shape: CGFloat?
    private let regions: [CheckedRegion]
    private let theme: TraceSourceTheme
    private let texts: TraceSightTexts

    public init(
        jpeg: Data, regions: [CheckedRegion],
        theme: TraceSourceTheme = TraceSourceTheme(), texts: TraceSightTexts = TraceSightTexts()
    ) {
        self.jpeg = jpeg
        shape = shapeOf(jpeg)
        self.regions = regions
        self.theme = theme
        self.texts = texts
    }

    public var body: some View {
        if let shape {
            // Its place is there from the start.
            Color.clear.aspectRatio(shape, contentMode: .fit)
                .overlay(photo.map { Image(decorative: $0, scale: 1).resizable() })
                .overlay(GeometryReader { place in
                    ForEach(regions) { region in
                        let shape = RoundedRectangle(cornerRadius: 6).path(in: region.box.on(place.size))
                        // White under the colour, so it shows on any photo.
                        shape.stroke(Color.white, lineWidth: 6)
                        shape.stroke(theme.states.strong(region.result), style: StrokeStyle(lineWidth: 3, dash: region.result == .unsure ? [6, 5] : []))
                    }
                }.environment(\.colorScheme, .light)) // the frames lie on white
                .clipShape(RoundedRectangle(cornerRadius: theme.cardRadius))
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(([texts.photo] + regions.map { "\($0.name): \(texts.said($0))" }).joined(separator: ". "))
                .accessibilityAddTraits(.isImage)
                .task(id: jpeg) {
                    photo = nil
                    photo = await read(jpeg)
                }
        }
    }
}

/// Width by height, from the photo's first bytes only. `nil` when it is not a photo.
private func shapeOf(_ jpeg: Data) -> CGFloat? {
    guard let source = CGImageSourceCreateWithData(jpeg as CFData, nil),
          let facts = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
          let width = facts[kCGImagePropertyPixelWidth] as? CGFloat, let height = facts[kCGImagePropertyPixelHeight] as? CGFloat,
          width > 0, height > 0 else { return nil }
    return width / height
}

/// The whole photo, away from the main thread.
private func read(_ jpeg: Data) async -> CGImage? {
    await Task.detached(priority: .userInitiated) {
        CGImageSourceCreateWithData(jpeg as CFData, nil)
            .flatMap { CGImageSourceCreateImageAtIndex($0, 0, [kCGImageSourceShouldCacheImmediately: true] as CFDictionary) }
    }.value
}

extension CGRect {
    /// Shares of `size` as points.
    func on(_ size: CGSize) -> CGRect {
        CGRect(x: minX * size.width, y: minY * size.height, width: width * size.width, height: height * size.height)
    }
}
