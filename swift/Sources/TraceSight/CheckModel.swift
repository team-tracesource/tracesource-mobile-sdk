import Combine
import Foundation
internal import TraceSourceKit

/// How the phone is held while it takes photos.
public enum Holding: Sendable {
    /// A stand or frame. Focus and exposure lock once and stay locked between items, until ``CheckModel/focusAgain()``.
    case fixed
    /// **Experimental.** The engine finds each landmark only within about 24 pixels, so a photo from the hand can
    /// look right and still need a retake.
    case handHeld
}

/// Where one check is. Draw one screen for each.
public enum CheckState: Sendable {
    /// Reading the limits and opening the camera.
    case opening
    /// `needsPermission`: the person can allow it in the phone's settings.
    case noCamera(needsPermission: Bool)
    /// It cannot start, for example because nobody turned on a version yet.
    case cannotStart(SightProblem)
    case aiming(Aiming)
    /// The photo is being taken and measured.
    case taking(SightCamera, Outline?)
    /// `check` is the server's, or `nil` when the phone saw it first and sent nothing.
    case retake(RetakeReason, check: Check?)
    /// `isChecking`: the server has the photo and is looking at it.
    case sending(ReadyPhoto, isChecking: Bool)
    /// No result yet. If it cannot be sent again, this photo is gone and a new one is needed.
    case notThrough(SightProblem, photo: ReadyPhoto, canSendAgain: Bool)
    /// An answer from the server: right, wrong, or a person must look.
    case finished(Finished)

    public struct Aiming: Sendable {
        public let camera: SightCamera
        public let outline: Outline?
        public let hint: Hint?
        /// Nothing to change for two looks. The server can still ask for a retake.
        public let isReady: Bool
        /// Focus and exposure are held.
        public let isLocked: Bool
    }

    public struct Finished: Sendable {
        public let check: Check
        /// For drawing only. It is not on the phone's disk any more.
        public let photo: Data?
        /// The decision being saved now.
        public let saving: Decision?
        /// Why the last decision was not saved.
        public let problem: SightProblem?
    }
}

public enum SightProblem: Sendable {
    /// No connection.
    case offline
    case busy
    /// The person must sign in to your app again.
    case signInNeeded
    /// The server has the photo, but its answer took too long.
    case stillChecking
    /// This person may not do this.
    case notAllowed
    /// The product or the check is not there.
    case notFound
    /// Nobody has turned on a version of this product.
    case notReady
    /// The photo could not be saved on this phone.
    case phoneFull
    /// The photo waited too long and was deleted.
    case expired
    case other
}

/// Takes one item after another from camera to result, the same as on Android. Draw your own screens with it, or
/// use `TraceSightView`. Every result in ``state`` came from the server.
@MainActor
public final class CheckModel: ObservableObject {
    @Published public private(set) var state = CheckState.opening
    /// Photos that wait, and photos that were deleted because they waited too long.
    @Published public private(set) var photoStatus = PhotoStatus(waiting: 0, expired: 0)
    public let holding: Holding
    private let sight: TraceSightClient
    private let flow: Unchecked<CheckFlowBridge>
    private var watching: Task<Void, Never>?
    /// The outline is long and comes back with every look, so it is read once.
    private var outline: (kit: TraceSourceKit.Outline, value: Outline)?

    /// - Parameter holding: a fixed camera unless you say otherwise. ``Holding/handHeld`` is experimental.
    public init(_ sight: TraceSightClient, productID: String, camera: any CameraSource, holding: Holding = .fixed) {
        self.sight = sight
        self.holding = holding
        let flow = sight.bridge.checkFlow(
            camera: CameraBridge(camera), productId: productID, holding: holding == .fixed ? .fixed : .handheld
        )
        self.flow = Unchecked(flow)
        // Kotlin runs this flow on the main thread.
        _ = flow.watch { @Sendable [weak self] state in
            let state = Unchecked(state)
            MainActor.assumeIsolated { self?.show(state.value) }
        }
        watching = Task { [weak self, photos = sight.photoStatus] in
            for await status in photos { self?.photoStatus = status }
        }
    }

    deinit {
        watching?.cancel()
        let flow = flow
        DispatchQueue.main.async { flow.value.close() }
    }

    /// Your id for the item in front of the camera, such as a serial number. Never a person.
    public func setItem(_ id: String?) { flow.value.setItem(id: id) }
    /// Opens the camera. Call it again after the person allowed the camera, or to try again.
    public func start() { flow.value.start() }
    /// Lets the camera focus and measure light again, for example after the stand or the lamp moved.
    public func focusAgain() { flow.value.focusAgain() }
    /// Takes the photo. A hint never stops it: the person decides, and the photo is measured after.
    public func take() { flow.value.take() }
    /// Sends the photo that did not get through, with the same keys.
    public func sendAgain() { flow.value.sendAgain() }
    /// Back to the camera for the next item.
    public func next(itemID: String? = nil) { flow.value.next(itemId: itemID) }
    /// The same item again, after a retake or a repair. The new check says which one it replaces.
    public func checkAgain() { flow.value.checkAgain() }
    /// Saves what the person decided about the whole item.
    public func decide(_ decision: Decision, note: String? = nil) { flow.value.decide(decision: decision.kit, note: note) }
    /// Shows a check that waits for a person, from ``TraceSightClient/waitingForPerson(productID:cursor:)``.
    public func show(checkID: String) { flow.value.show(checkId: checkID) }
    /// The person knows about the deleted photos.
    public func dismissExpired() { Task { [sight] in try? await sight.dismissExpired() } }
    /// Lets go of the camera. It cannot start again.
    public func close() { flow.value.close() }

    private func outline(_ kit: TraceSourceKit.Outline?) -> Outline? {
        guard let kit else { return nil }
        if outline?.kit !== kit { outline = (kit, Outline(kit)) }
        return outline?.value
    }

    private func show(_ kit: any TraceSourceKit.CheckState) {
        state = switch kit {
        case let kit as CheckStateNoCamera: .noCamera(needsPermission: kit.needsPermission)
        case let kit as CheckStateCannotStart: .cannotStart(SightProblem(kit.problem))
        case let kit as CheckStateAiming: .aiming(CheckState.Aiming(
            camera: SightCamera(kit.camera), outline: outline(kit.outline), hint: kit.hint.flatMap(Hint.init),
            isReady: kit.isReady, isLocked: kit.isLocked
        ))
        case let kit as CheckStateTaking: .taking(SightCamera(kit.camera), outline(kit.outline))
        case let kit as CheckStateRetake: .retake(RetakeReason(kit.reason), check: kit.check.map(Check.init))
        case let kit as CheckStateSending: .sending(ReadyPhoto(kit.photo), isChecking: kit.isChecking)
        case let kit as CheckStateNotThrough:
            .notThrough(SightProblem(kit.problem), photo: ReadyPhoto(kit.photo), canSendAgain: kit.canSendAgain)
        case let kit as CheckStateFinished: .finished(CheckState.Finished(
            check: Check(kit.check), photo: kit.photo.map { Data($0) }, saving: kit.saving.map(Decision.init),
            problem: kit.problem.map(SightProblem.init)
        ))
        default: .opening
        }
    }
}

nonisolated(unsafe) private let problems: [(SightProblem, TraceSourceKit.SightProblem)] = [
    (.offline, .offline), (.busy, .busy), (.signInNeeded, .signinneeded), (.stillChecking, .stillchecking),
    (.notAllowed, .notallowed), (.notFound, .notfound), (.notReady, .notready), (.phoneFull, .phonefull),
    (.expired, .expired), (.other, .other),
]

private extension SightProblem {
    init(_ problem: TraceSourceKit.SightProblem) { self = problems.first { $0.1 == problem }?.0 ?? .other }
    var kit: TraceSourceKit.SightProblem { problems.first { $0.0 == self }!.1 }
}

/// Thin line drawings, the same on both phones. Each line goes through its points, from 0 to 1.
package struct Drawing: Sendable {
    package let lines: [[CGPoint]]

    private init(_ kit: TraceSourceKit.Drawing) {
        lines = kit.lines.map { $0.map { CGPoint(x: CGFloat($0.x), y: CGFloat($0.y)) } }
    }

    package init(_ problem: SightProblem) { self.init(problem.kit.drawing) }
    package init(_ reason: RetakeReason) { self.init(reason.kit.drawing) }

    package static let tick = Drawing(.tick)
    package static let person = Drawing(.person)
    package static let noCamera = Drawing(.nocamera)
}
