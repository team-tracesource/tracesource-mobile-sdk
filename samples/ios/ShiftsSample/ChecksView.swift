import SwiftUI
import TraceSight
import TraceSightUI

/// The ready TraceSight screen. The mock server looks at no photo: it answers by the item's id.
struct ChecksView: View {
    let sight: TraceSightClient
    private let items = SampleItems()

    var body: some View {
        screen
            // Photos taken without a connection. Nothing is sent while the app is closed.
            .task { _ = try? await sight.sendWaiting() }
    }

    #if targetEnvironment(simulator)
    // A simulator has no camera, so it looks at the mock server's drawing.
    @State private var drawing: StillCamera?

    @ViewBuilder private var screen: some View {
        if let drawing {
            DrawnCheck(sight: sight, camera: drawing, items: items)
        } else {
            Text("Getting the drawing").task { await getDrawing() }
        }
    }

    private func getDrawing() async {
        guard let (photo, _) = try? await URLSession.shared.data(from: URL(string: "\(mock)/mock/item.jpg")!) else { return }
        drawing = StillCamera(photo: photo)
    }
    #else
    private var screen: some View {
        TraceSightView(sight: sight, productID: "test-product", title: "Test product", canDecide: true, nextItemID: items.next)
    }
    #endif
}

/// One item id for each answer the mock server knows. A real app reads the item's own code.
@MainActor
final class SampleItems {
    private var ids = ["test-pass", "test-fail", "test-review", "test-retake"]

    func next() -> String? {
        ids.append(ids.removeFirst())
        return ids.last
    }
}

#if targetEnvironment(simulator)
private struct DrawnCheck: View {
    @StateObject private var model: CheckModel
    private let photo: UIImage?
    private let items: SampleItems

    init(sight: TraceSightClient, camera: StillCamera, items: SampleItems) {
        _model = StateObject(wrappedValue: CheckModel(sight, productID: "test-product", camera: camera))
        photo = UIImage(data: camera.photo)
        self.items = items
    }

    var body: some View {
        TraceSightContent(model: model, options: TraceSightOptions(title: "Test product", canDecide: true) {
            model.next(itemID: items.next())
        }) {
            if let photo { Image(uiImage: photo).resizable() }
        }
        .task {
            model.setItem(items.next())
            model.start()
        }
    }
}
#endif
