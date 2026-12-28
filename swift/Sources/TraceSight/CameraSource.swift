import CoreImage
import Foundation
internal import TraceSourceKit

public enum CameraOpening: Sendable { case open, noPermission, noCamera }

/// A camera, as thin as it can be. Nothing here throws: what cannot be done is `nil` or `false`.
/// The SDK has one for the phone, `AVCameraSource`. Write your own for another camera.
public protocol CameraSource: AnyObject, Sendable {
    /// Opens the camera. It never asks for permission; the screen does.
    func open() async -> CameraOpening
    /// What it sees now, upright and cut to the middle like the photo will be: RGBA, row by row, in exactly this size.
    func look(size: PhotoSize) async -> Data?
    /// Takes a photo that says itself how to turn it. It stays in memory and never reaches the gallery.
    func take() async -> Data?
    /// Holds focus and exposure as they are. `false` when this phone cannot.
    func lock() async -> Bool
    func unlock() async
    func close()
}

/// One photo that stands still, for previews, tests and the simulator. It is not a camera.
public final class StillCamera: CameraSource {
    public let photo: Data
    private let drawing = Unchecked(CIContext())

    public init(photo: Data) { self.photo = photo }

    public func open() async -> CameraOpening { .open }
    public func look(size: PhotoSize) async -> Data? {
        CIImage(data: photo, options: [.applyOrientationProperty: true]).flatMap { drawing.value.pixels(of: $0, size: size) }
    }
    public func take() async -> Data? { photo }
    public func lock() async -> Bool { true }
    public func unlock() async {}
    public func close() {}
}

extension CIContext {
    /// Cut to the middle and scaled to exactly `size`, as the photo will be.
    func pixels(of image: CIImage, size: PhotoSize) -> Data {
        // The sums below end the app when there is nothing to scale.
        guard size.width > 0, size.height > 0, image.extent.width >= 1, image.extent.height >= 1, !image.extent.isInfinite else { return Data() }
        let whole = TraceSourceKit.PhotoSize(width: Int32(image.extent.width), height: Int32(image.extent.height))
        let middle = whole.middleFor(wanted: TraceSourceKit.PhotoSize(width: Int32(size.width), height: Int32(size.height)))
        let place = image
            .transformed(by: CGAffineTransform(translationX: -image.extent.minX - CGFloat(middle.x), y: -image.extent.minY - CGFloat(middle.y)))
            .transformed(by: CGAffineTransform(scaleX: CGFloat(size.width) / CGFloat(middle.width), y: CGFloat(size.height) / CGFloat(middle.height)))
        var data = Data(count: size.width * size.height * 4)
        data.withUnsafeMutableBytes { bytes in
            render(place, toBitmap: bytes.baseAddress!, rowBytes: size.width * 4,
                   bounds: CGRect(x: 0, y: 0, width: size.width, height: size.height),
                   format: .RGBA8, colorSpace: CGColorSpace(name: CGColorSpace.sRGB))
        }
        return data
    }
}

/// Lets Kotlin use a camera written in Swift.
final class CameraBridge: NSObject, BridgeCamera {
    private let camera: any CameraSource

    init(_ camera: any CameraSource) { self.camera = camera }

    func open(done: @escaping (TraceSourceKit.CameraOpening) -> Void) {
        ask(done) {
            switch await $0.open() {
            case .open: .open
            case .noPermission: .nopermission
            case .noCamera: .nocamera
            }
        }
    }

    func look(size: TraceSourceKit.PhotoSize, done: @escaping (Data?) -> Void) {
        let size = PhotoSize(size)
        ask(done) { await $0.look(size: size) }
    }

    func take(done: @escaping (Data?) -> Void) { ask(done) { await $0.take() } }
    func lock(done: @escaping (KotlinBoolean) -> Void) { ask(done) { KotlinBoolean(bool: await $0.lock()) } }
    func unlock(done: @escaping () -> Void) { ask({ _ in done() }) { await $0.unlock() } }
    func close() { camera.close() }

    private func ask<Answer>(_ done: @escaping (Answer) -> Void, _ work: @escaping @Sendable (any CameraSource) async -> Answer) {
        let done = Unchecked(done)
        Task { [camera] in done.value(await work(camera)) }
    }
}
