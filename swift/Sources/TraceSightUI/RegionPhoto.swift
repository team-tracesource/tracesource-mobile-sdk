import ImageIO
import SwiftUI

/// The photo with a frame around each region. Not right is a whole line, not sure is dashed, so colour is not alone.
public struct RegionPhoto: View {
    private let photo: CGImage?
    private let regions: [CheckedRegion]
    private let theme: TraceSourceTheme
    private let texts: TraceSightTexts

    public init(
        jpeg: Data, regions: [CheckedRegion],
        theme: TraceSourceTheme = TraceSourceTheme(), texts: TraceSightTexts = TraceSightTexts()
    ) {
        photo = CGImageSourceCreateWithData(jpeg as CFData, nil).flatMap { CGImageSourceCreateImageAtIndex($0, 0, nil) }
        self.regions = regions
        self.theme = theme
        self.texts = texts
    }

    public var body: some View {
        if let photo {
            Image(decorative: photo, scale: 1).resizable()
                .aspectRatio(CGFloat(photo.width) / CGFloat(photo.height), contentMode: .fit)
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
        }
    }
}

extension CGRect {
    /// Shares of `size` as points.
    func on(_ size: CGSize) -> CGRect {
        CGRect(x: minX * size.width, y: minY * size.height, width: width * size.width, height: height * size.height)
    }
}
