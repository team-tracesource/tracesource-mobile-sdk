#if os(iOS)
import AVFoundation
import CoreImage
import UIKit

/// The back camera. `preview` shows it. Everything but the preview is only touched on `queue`, so it is safe to share.
public final class AVCameraSource: NSObject, CameraSource, @unchecked Sendable {
    @MainActor public private(set) lazy var preview = newPreview()
    private let session = AVCaptureSession()
    private let photos = AVCapturePhotoOutput()
    private let live = AVCaptureVideoDataOutput()
    private let queue = DispatchQueue(label: "co.tracesource.sdk.tracesight.camera")
    private let drawing = CIContext()
    private var device: AVCaptureDevice?
    private var asked: Asked?
    private var questions = 0
    private var taking: Taking?
    private var orientation = AVCaptureVideoOrientation.portrait

    /// Someone waiting for the next frame. Other frames are let go at once.
    private struct Asked {
        let id: Int
        let size: PhotoSize
        let answer: CheckedContinuation<Data?, Never>
    }

    @MainActor private func newPreview() -> CameraPreviewView {
        let preview = CameraPreviewView()
        preview.videoLayer.session = session
        preview.videoLayer.videoGravity = .resizeAspectFill
        preview.onTurn = { [weak self] in self?.turn(to: $0) }
        return preview
    }

    public func open() async -> CameraOpening {
        guard AVCaptureDevice.authorizationStatus(for: .video) == .authorized else { return .noPermission }
        let isOpen = await onQueue { [self] in
            guard device != nil || connect() else { return false }
            session.startRunning()
            return session.isRunning
        }
        return isOpen ? .open : .noCamera
    }

    private func connect() -> Bool {
        guard let camera = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back),
              let input = try? AVCaptureDeviceInput(device: camera) else { return false }
        session.beginConfiguration()
        defer { session.commitConfiguration() }
        // Preview, live frames and photo all have the sensor's own shape, so the middle of one is the middle of all.
        session.sessionPreset = .photo
        guard session.canAddInput(input), session.canAddOutput(photos), session.canAddOutput(live) else { return false }
        session.addInput(input)
        session.addOutput(photos)
        session.addOutput(live)
        live.alwaysDiscardsLateVideoFrames = true
        live.setSampleBufferDelegate(self, queue: queue)
        device = camera
        turnOutputs()
        return true
    }

    public func look(size: PhotoSize) async -> Data? {
        await withCheckedContinuation { answer in
            queue.async { [self] in
                asked?.answer.resume(returning: nil)
                asked = nil
                guard session.isRunning else { return answer.resume(returning: nil) }
                questions += 1
                let id = questions
                asked = Asked(id: id, size: size, answer: answer)
                // A camera that another app took sends no more frames.
                queue.asyncAfter(deadline: .now() + 2) { [weak self] in self?.giveUp(on: id) }
            }
        }
    }

    private func giveUp(on id: Int) {
        guard let waiting = asked, waiting.id == id else { return }
        asked = nil
        waiting.answer.resume(returning: nil)
    }

    /// Into memory only: no file, no gallery, no place.
    public func take() async -> Data? {
        // The photo says itself how to turn it.
        await withCheckedContinuation { answer in
            queue.async { [self] in
                guard session.isRunning, taking == nil else { return answer.resume(returning: nil) }
                let settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
                settings.flashMode = .off
                let taking = Taking { [self] data in
                    queue.async { self.taking = nil }
                    answer.resume(returning: data)
                }
                self.taking = taking
                photos.capturePhoto(with: settings, delegate: taking)
            }
        }
    }

    public func lock() async -> Bool {
        for _ in 0..<20 {
            guard await onQueue({ [self] in device?.isAdjustingFocus == true || device?.isAdjustingExposure == true }) else { break }
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        return await onQueue { [self] in
            set { camera in
                guard camera.isFocusModeSupported(.locked) else { return false }
                camera.focusMode = .locked
                // Light only after focus. A phone that cannot hold light just goes on measuring it.
                if camera.isExposureModeSupported(.locked) { camera.exposureMode = .locked }
                if camera.isWhiteBalanceModeSupported(.locked) { camera.whiteBalanceMode = .locked }
                return true
            }
        }
    }

    public func unlock() async {
        _ = await onQueue { [self] in
            set { camera in
                if camera.isFocusModeSupported(.continuousAutoFocus) { camera.focusMode = .continuousAutoFocus }
                if camera.isExposureModeSupported(.continuousAutoExposure) { camera.exposureMode = .continuousAutoExposure }
                if camera.isWhiteBalanceModeSupported(.continuousAutoWhiteBalance) { camera.whiteBalanceMode = .continuousAutoWhiteBalance }
                return true
            }
        }
    }

    private func set(_ change: (AVCaptureDevice) -> Bool) -> Bool {
        guard let device, (try? device.lockForConfiguration()) != nil else { return false }
        defer { device.unlockForConfiguration() }
        return change(device)
    }

    public func close() {
        queue.async { [self] in
            asked?.answer.resume(returning: nil)
            asked = nil
            session.stopRunning()
        }
    }

    @MainActor private func turn(to orientation: AVCaptureVideoOrientation) {
        preview.videoLayer.connection?.videoOrientation = orientation
        queue.async { [self] in
            self.orientation = orientation
            turnOutputs()
        }
    }

    private func turnOutputs() {
        for output in [photos, live] {
            guard let connection = output.connection(with: .video), connection.isVideoOrientationSupported else { continue }
            connection.videoOrientation = orientation
        }
    }

    private func onQueue<T: Sendable>(_ work: @escaping @Sendable () -> T) async -> T {
        await withCheckedContinuation { done in queue.async { done.resume(returning: work()) } }
    }
}

extension AVCameraSource: AVCaptureVideoDataOutputSampleBufferDelegate {
    public func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        guard let question = asked, let buffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        asked = nil
        question.answer.resume(returning: drawing.pixels(of: CIImage(cvPixelBuffer: buffer), size: question.size))
    }
}

private final class Taking: NSObject, AVCapturePhotoCaptureDelegate {
    private let done: @Sendable (Data?) -> Void
    private var data: Data?

    init(done: @escaping @Sendable (Data?) -> Void) { self.done = done }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        if error == nil { data = photo.fileDataRepresentation() }
    }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishCaptureFor settings: AVCaptureResolvedPhotoSettings, error: Error?) {
        done(data)
    }
}

/// What the camera sees, filling its place.
public final class CameraPreviewView: UIView {
    public override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    var videoLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
    var onTurn: ((AVCaptureVideoOrientation) -> Void)?

    public override func layoutSubviews() {
        super.layoutSubviews()
        guard let orientation = window?.windowScene?.interfaceOrientation else { return }
        onTurn?(AVCaptureVideoOrientation(rawValue: orientation.rawValue) ?? .portrait)
    }
}
#endif
