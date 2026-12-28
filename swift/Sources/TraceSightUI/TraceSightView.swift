import SwiftUI

/// What the screens cannot know by themselves.
public struct TraceSightOptions {
    /// The product's name, as this person knows it.
    public var title: String
    /// True when this person's token has `tracesight:review`. The server checks it again.
    public var canDecide: Bool
    /// Call ``CheckModel/next(itemID:)`` here, or leave the screen.
    public var onNext: () -> Void
    public var onOpenSettings: () -> Void
    public var onClose: (() -> Void)?

    public init(
        title: String, canDecide: Bool = false, onNext: @escaping () -> Void,
        onOpenSettings: @escaping () -> Void = {}, onClose: (() -> Void)? = nil
    ) {
        self.title = title
        self.canDecide = canDecide
        self.onNext = onNext
        self.onOpenSettings = onOpenSettings
        self.onClose = onClose
    }
}

/// Only the drawing, for apps with their own ``CheckModel`` or camera. `camera` draws what the camera sees.
public struct TraceSightContent<Camera: View>: View {
    @ObservedObject private var model: CheckModel
    private let options: TraceSightOptions
    private let look: Look
    private let camera: Camera

    public init(
        model: CheckModel, options: TraceSightOptions, theme: TraceSourceTheme = TraceSourceTheme(),
        texts: TraceSightTexts = TraceSightTexts(), @ViewBuilder camera: () -> Camera
    ) {
        self.model = model
        self.options = options
        look = Look(theme: theme, texts: texts)
        self.camera = camera()
    }

    public var body: some View {
        screen.environment(\.look, look)
    }

    private var texts: TraceSightTexts { look.texts }

    @ViewBuilder private var screen: some View {
        switch model.state {
        case .opening:
            look.theme.cameraBackground.ignoresSafeArea().overlay(Words(text: texts.opening, ink: look.theme.onCamera))
        case .noCamera(let needsPermission):
            sheet(.noCamera, needsPermission ? texts.cameraIsOff : texts.noCamera, note: needsPermission ? texts.allowCamera : nil) {
                if needsPermission { SightButton(text: texts.openSettings, isMain: true, action: options.onOpenSettings) }
                SightButton(text: texts.tryAgain, action: model.start)
            }
        case .cannotStart(let problem):
            sheet(Drawing(problem), texts.problem(problem)) { SightButton(text: texts.tryAgain, isMain: true, action: model.start) }
        case .aiming(let aiming): guide(aiming.camera, aiming.outline, aiming)
        case .taking(let camera, let outline): guide(camera, outline, nil)
        case .retake(let reason, let check):
            sheet(Drawing(reason), texts.retake(reason), ink: look.theme.states.unsure, isTest: check?.summary.isTest == true) {
                SightButton(text: texts.takeAgain, isMain: true, action: model.checkAgain)
            }
        case .sending(let photo, let isChecking): SendingScreen(title: options.title, photo: photo, isChecking: isChecking)
        case .notThrough(let problem, _, let canSendAgain): notThrough(problem, canSendAgain)
        case .finished(let finished):
            ResultScreen(
                title: options.title, state: finished, onNext: options.onNext, onCheckAgain: model.checkAgain,
                onDecide: options.canDecide ? { model.decide($0) } : nil, onClose: options.onClose
            )
        }
    }

    private func guide(_ limits: SightCamera, _ outline: Outline?, _ aiming: CheckState.Aiming?) -> some View {
        GuideScreen(
            title: options.title, camera: limits, outline: outline, aiming: aiming, onTake: model.take,
            onFocusAgain: model.holding == .fixed ? { model.focusAgain() } : nil, onClose: options.onClose,
            expired: model.photoStatus.expired, onExpiredSeen: model.dismissExpired, picture: camera
        )
    }

    /// No result yet. It never guesses one.
    private func notThrough(_ problem: SightProblem, _ canSendAgain: Bool) -> some View {
        let note = problem == .stillChecking ? texts.resultNotHere : canSendAgain ? texts.savedOnPhone : nil
        return sheet(Drawing(problem), texts.problem(problem), note: note) {
            if canSendAgain { SightButton(text: texts.tryAgain, isMain: true, action: model.sendAgain) }
            SightButton(text: texts.nextItem, isMain: !canSendAgain, action: options.onNext)
        }
    }

    private func sheet<Actions: View>(
        _ drawing: Drawing, _ text: String, note: String? = nil, ink: Color? = nil, isTest: Bool = false,
        @ViewBuilder actions: () -> Actions
    ) -> some View {
        Sheet(title: options.title, isTest: isTest, paper: look.theme.background, onClose: options.onClose) {
            Message(drawing: drawing, title: text, note: note, ink: ink)
        } actions: { actions() }
    }
}

#if os(iOS)
import AVFoundation

/// The whole check with the phone's camera: point, take, wait, see the result. It asks for the camera permission
/// itself. Your app needs `NSCameraUsageDescription`.
public struct TraceSightView: View {
    private let sight: TraceSightClient
    private let productID: String
    private let holding: Holding
    private let screen: PhoneCheckScreen.Parts

    /// - Parameters:
    ///   - title: the product's name, as this person knows it.
    ///   - canDecide: true when this person's token has `tracesight:review`. The server checks it again.
    ///   - holding: a fixed camera unless you say otherwise. ``Holding/handHeld`` is experimental.
    ///   - nextItemID: your id for the item now in front of the camera, such as a serial number. Never a person.
    public init(
        sight: TraceSightClient, productID: String, title: String,
        theme: TraceSourceTheme = TraceSourceTheme(), texts: TraceSightTexts = TraceSightTexts(),
        canDecide: Bool = false, holding: Holding = .fixed,
        nextItemID: @escaping () -> String? = { nil }, onClose: (() -> Void)? = nil
    ) {
        self.sight = sight
        self.productID = productID
        self.holding = holding
        screen = PhoneCheckScreen.Parts(
            title: title, theme: theme, texts: texts, canDecide: canDecide, nextItemID: nextItemID, onClose: onClose
        )
    }

    public var body: some View {
        PhoneCheckScreen(check: PhoneCheck(sight, productID, holding), parts: screen)
            // SwiftUI would keep the last person's photo when someone else signs in.
            .id("\(sight.sessionID) \(productID) \(holding)")
    }
}

private struct PhoneCheckScreen: View {
    struct Parts {
        let title: String
        let theme: TraceSourceTheme
        let texts: TraceSightTexts
        let canDecide: Bool
        let nextItemID: () -> String?
        let onClose: (() -> Void)?
    }

    @Environment(\.scenePhase) private var phase
    @StateObject private var check: PhoneCheck
    private let parts: Parts

    init(check: @autoclosure @escaping () -> PhoneCheck, parts: Parts) {
        _check = StateObject(wrappedValue: check())
        self.parts = parts
    }

    var body: some View {
        TraceSightContent(model: check.model, options: TraceSightOptions(
            title: parts.title, canDecide: parts.canDecide, onNext: { check.model.next(itemID: parts.nextItemID()) },
            onOpenSettings: { URL(string: UIApplication.openSettingsURLString).map { UIApplication.shared.open($0) } },
            onClose: parts.onClose
        ), theme: parts.theme, texts: parts.texts) { CameraPreview(view: check.camera.preview) }
        // It also comes back from another tab, where it had let go of the camera.
        .task {
            check.model.setItem(parts.nextItemID())
            _ = await AVCaptureDevice.requestAccess(for: .video)
            if !Task.isCancelled { check.model.start() }
        }
        // Coming back from the settings, or to a camera another app has used.
        .onChange(of: phase) { now in
            guard now == .active else { return }
            if case .noCamera = check.model.state { check.model.start() } else { check.model.focusAgain() }
        }
        .onDisappear { check.camera.close() }
    }
}

/// The phone's camera and the check that uses it live as long as the screen.
@MainActor
private final class PhoneCheck: ObservableObject {
    let camera = AVCameraSource()
    let model: CheckModel

    init(_ sight: TraceSightClient, _ productID: String, _ holding: Holding) {
        model = CheckModel(sight, productID: productID, camera: camera, holding: holding)
    }
}

private struct CameraPreview: UIViewRepresentable {
    let view: CameraPreviewView
    func makeUIView(context: Context) -> CameraPreviewView { view }
    func updateUIView(_ view: CameraPreviewView, context: Context) {}
}
#endif
