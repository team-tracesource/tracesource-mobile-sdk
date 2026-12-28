import Foundation
internal import TraceSourceKit

extension TraceSourceCore.Session {
    /// TraceSight for the person in this session. Read it when your app opens, also if no camera is shown:
    /// from then on, photos that wait too long are deleted.
    public var tracesight: TraceSightClient { TraceSightClient(self) }
}

/// Compares a photo with a photo of a good item, at the regions that were set up. It says nothing about the rest.
///
/// Every call throws ``TraceSourceError``, or `CancellationError` when its task is cancelled.
public final class TraceSightClient: @unchecked Sendable {
    /// How long an unsent photo may stay on the phone.
    public static let daysKept = Int(TraceSourceKit.TraceSightClient.companion.DAYS_KEPT)

    let bridge: TraceSightBridge
    /// Different for each sign-in.
    package let sessionID: String

    init(_ session: TraceSourceCore.Session) {
        bridge = TraceSightBridge(session: session.bridge)
        sessionID = session.bridge.id
    }

    /// Photos that wait on this phone, and photos that were deleted because they waited too long: now and after
    /// every change. It never makes a call.
    public var photoStatus: AsyncStream<PhotoStatus> {
        AsyncStream { continuation in
            let task = Unchecked(bridge.watchPhotoStatus { continuation.yield(PhotoStatus($0)) })
            continuation.onTermination = { _ in task.value.cancel() }
        }
    }

    // MARK: The camera

    /// The size and the limits. Read them each time the camera opens.
    public func camera(productID: String) async throws -> SightCamera {
        SightCamera(try await answer { self.bridge.camera(productId: productID, done: $0) })
    }

    /// The good photo as faint lines, or `nil` when it cannot be read now.
    public func outline(for camera: SightCamera) async throws -> Outline? {
        try await answerIfAny { self.bridge.outline(camera: camera.kit.value, done: $0) }.map(Outline.init)
    }

    /// Turns, cuts, scales and measures a photo. The server measures again and has the last word.
    public func prepare(_ photo: Data, for camera: SightCamera) async throws -> PreparedPhoto {
        let prepared: any Prepared = try await answer { self.bridge.prepare(photo: photo, camera: camera.kit.value, done: $0) }
        return switch prepared {
        case let ready as PreparedReady: .ready(ReadyPhoto(ready.photo))
        case let retake as PreparedRetake: .retake(RetakeReason(retake.reason))
        default: .retake(.other)
        }
    }

    // MARK: Checks

    /// Saves the photo on this phone, sends it and waits for the result. When it does not get through, it stays on
    /// the phone for ``sendWaiting()``. It never makes a second check.
    ///
    /// - Parameters:
    ///   - itemID: your id for the item, such as a serial number. Never a person. At most 100 letters (A to Z), digits and `. _ : -`; the server refuses others.
    ///   - replaces: the check this one replaces, after a repair or a retake.
    public func check(productID: String, photo: ReadyPhoto, itemID: String? = nil, replaces: String? = nil) async throws -> CheckDelivery {
        CheckDelivery(try await answer {
            self.bridge.check(productId: productID, photo: photo.kit.value, itemId: itemID, replaces: replaces, done: $0)
        })
    }

    /// Sends what waits, oldest first. Call it when your app opens and when the network is back; nothing is sent in
    /// the background. It stops when nothing gets through, and keeps the rest.
    @discardableResult
    public func sendWaiting() async throws -> SentPhotos {
        SentPhotos(try await answer { self.bridge.sendWaiting(done: $0) })
    }

    /// Deletes photos taken ``daysKept`` days ago or more. The SDK does this itself when the session opens and every
    /// hour. A closed app cannot, so then it happens when the app opens.
    public func deleteExpired() async throws { try await finish { self.bridge.deleteExpired(done: $0) } }

    /// The person knows, so ``PhotoStatus/expired`` starts again at 0.
    public func dismissExpired() async throws { try await finish { self.bridge.dismissExpired(done: $0) } }

    public func read(productID: String, checkID: String) async throws -> Check {
        Check(try await answer { self.bridge.read(productId: productID, checkId: checkID, done: $0) })
    }

    // MARK: Decisions

    /// Checks that need a person. The token needs `tracesight:review`.
    public func waitingForPerson(productID: String, cursor: String? = nil) async throws -> TraceSourceCore.Page<CheckSummary> {
        let page = try await answer { self.bridge.waitingForPerson(productId: productID, cursor: cursor, done: $0) }
        return TraceSourceCore.Page(items: page.items.map { CheckSummary($0) }, nextCursor: page.nextCursor)
    }

    /// The photo of a check, or `nil` once it is deleted. Do not save it.
    public func photo(of check: Check) async throws -> Data? {
        try await answerIfAny { self.bridge.photoOf(check: check.kit.value, done: $0) } as Data?
    }

    /// Saves what a person decided, for the whole item. A check takes one decision: if someone else was first, it
    /// throws a `conflict` with the code `CHECK_ALREADY_DECIDED`. To try again after a lost connection, pass the same key.
    @discardableResult
    public func decide(
        productID: String, checkID: String, _ decision: Decision, note: String? = nil, key: TraceSourceCore.IdempotencyKey = .init()
    ) async throws -> Check {
        Check(try await answer {
            self.bridge.decide(productId: productID, checkId: checkID, decision: decision.kit, note: note, key: key.value, done: $0)
        })
    }
}
