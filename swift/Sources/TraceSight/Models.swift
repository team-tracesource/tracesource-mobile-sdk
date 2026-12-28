import Foundation
@_exported import TraceSourceCore
internal import TraceSourceKit

/// In pixels.
public struct PhotoSize: Hashable, Sendable {
    public let width: Int
    public let height: Int

    public init(width: Int, height: Int) {
        self.width = width
        self.height = height
    }
}

/// What the camera needs to know about a product.
public struct SightCamera: Sendable {
    public let productID: String
    public let version: Int
    public let photoSize: PhotoSize
    /// Where the item has to be, in shares of the photo from the top left.
    public let guide: CGRect?
    let kit: Unchecked<TraceSourceKit.SightCamera>
}

/// The good photo as thin lines, to hold the item against.
public struct Outline: Sendable {
    /// Flat boxes, in shares of the photo from the top left.
    public let lines: [CGRect]
}

/// Why a photo cannot be used.
public enum RetakeReason: Sendable {
    case exposure, glare, framing, blur, alignment, wrongSize, unreadable, other
}

/// One thing to change now.
public enum Hint: Sendable {
    case tooDark, tooBright, shine, moveCloser, moveBack, moveIntoFrame, holdSteady
}

/// A photo that is ready to send: upright, the right size, measured, and without place or phone details.
public struct ReadyPhoto: Sendable {
    public let jpeg: Data
    let kit: Unchecked<TraceSourceKit.ReadyPhoto>
}

public enum PreparedPhoto: Sendable {
    case ready(ReadyPhoto)
    case retake(RetakeReason)
}

/// What TraceSight said. `unknown` is a value newer than this SDK: treat it as "a person must look".
public enum CheckResult: Sendable { case pass, fail, review, retake, unknown }

public enum CheckStatus: Sendable { case running, completed, failed }

public enum Decision: Sendable { case pass, fail }

/// Never a pass when it is not sure, or when this SDK does not know the word.
public enum RegionResult: Sendable { case pass, fail, unsure }

public enum RegionReason: Sendable {
    case asExpected, wrongColour, notLikeGoodPhoto, upsideDown, outOfPlace, wrongPosition, cannotSee, notFound, notSure
}

public struct CheckedRegion: Identifiable, Sendable {
    public let id: String
    public let name: String
    public let result: RegionResult
    /// `nil` when this SDK does not know the reason: use ``result``.
    public let reason: RegionReason?
    /// In shares of the photo from the top left.
    public let box: CGRect
    /// Colours in order, or one label. Empty when there is nothing to read. A `nil` could not be read.
    public let expected: [String?]
    public let seen: [String?]
}

/// One line of a list of checks.
public struct CheckSummary: Identifiable, Sendable {
    public let id: String
    public let productID: String
    public let version: Int
    public let itemID: String?
    public let status: CheckStatus
    /// It never changes. `nil` until completed.
    public let result: CheckResult?
    /// The one to act on. `nil` while a person must look, and for a retake.
    public let finalResult: Decision?
    /// Made with test data.
    public let isTest: Bool
    public let createdAt: Date
}

/// Only an answer from the server can make one, so a result is never made up on the phone.
public struct Check: Identifiable, Sendable {
    public struct DecisionMade: Sendable {
        public let decision: Decision
        /// The person, or `nil` when your server did not say.
        public let decidedBy: String?
        public let decidedAt: Date
        public let note: String?
    }

    /// Checks of the same item before this one. A pass after these may only mean that someone tried until it passed.
    public struct EarlierChecks: Hashable, Sendable {
        public let fail: Int
        public let review: Int
    }

    public let summary: CheckSummary
    public let regions: [CheckedRegion]
    public let retake: RetakeReason?
    public let decision: DecisionMade?
    /// The check this one replaces.
    public let replaces: String?
    /// `nil` without an item id, or when there were none that failed or needed a person.
    public let earlierChecks: EarlierChecks?
    /// Everything that is not right, wrong ones first.
    public let notRight: [CheckedRegion]
    /// TraceSight is not sure, and nobody has decided.
    public let needsPerson: Bool
    let kit: Unchecked<TraceSourceKit.Check>

    public var id: String { summary.id }
    public var result: CheckResult? { summary.result }
    public var finalResult: Decision? { summary.finalResult }
}

/// What happened to a photo. A photo the server refused for good is an error instead.
public enum CheckDelivery: Sendable {
    case done(Check)
    /// Not sent. It is saved on this phone; ``TraceSightClient/sendWaiting()`` tries again.
    case waiting(TraceSourceError)
    /// The server has the photo, but its answer took too long. ``TraceSightClient/sendWaiting()`` reads it.
    case stillChecking
    /// TraceSight broke. It says nothing about the item.
    case failed
    /// It waited ``TraceSightClient/daysKept`` days, so it was deleted from this phone.
    case expired
}

/// What ``TraceSightClient/sendWaiting()`` did.
public struct SentPhotos: Sendable {
    /// The server will never take this photo, so it was deleted.
    public struct Refused: Sendable {
        public let productID: String
        public let itemID: String?
        public let error: TraceSourceError
    }

    public let checks: [Check]
    public let refused: [Refused]
}

/// Photos on this phone that the server does not have.
public struct PhotoStatus: Hashable, Sendable {
    public let waiting: Int
    /// Deleted because nobody could send them within ``TraceSightClient/daysKept`` days. Tell the person,
    /// then call ``TraceSightClient/dismissExpired()``. It survives a restart.
    public let expired: Int
}

// MARK: - From Kotlin, which gives its enum values lowercase names

/// Pairs of the same value on both sides, so each is written once and works both ways.
nonisolated(unsafe) private let retakeReasons: [(RetakeReason, TraceSourceKit.RetakeReason)] = [
    (.exposure, .exposure), (.glare, .glare), (.framing, .framing), (.blur, .blur), (.alignment, .alignment),
    (.wrongSize, .wrongsize), (.unreadable, .unreadable), (.other, .other),
]

extension RetakeReason {
    init(_ reason: TraceSourceKit.RetakeReason) { self = retakeReasons.first { $0.1 == reason }?.0 ?? .other }
    var kit: TraceSourceKit.RetakeReason { retakeReasons.first { $0.0 == self }!.1 }
}

extension Hint {
    init?(_ hint: TraceSourceKit.Hint) {
        switch hint {
        case .toodark: self = .tooDark
        case .toobright: self = .tooBright
        case .shine: self = .shine
        case .movecloser: self = .moveCloser
        case .moveback: self = .moveBack
        case .moveintoframe: self = .moveIntoFrame
        case .holdsteady: self = .holdSteady
        default: return nil
        }
    }
}

extension Decision {
    init(_ decision: TraceSourceKit.Decision) { self = decision == .pass ? .pass : .fail }
    var kit: TraceSourceKit.Decision { self == .pass ? .pass : .fail }
}

extension Data {
    init(_ bytes: KotlinByteArray) { self = Jpeg_appleKt.dataOf(bytes: bytes) }
}

extension CGRect {
    init(_ box: Box) { self.init(x: box.x, y: box.y, width: box.width, height: box.height) }
}

extension PhotoSize {
    init(_ size: TraceSourceKit.PhotoSize) { self.init(width: Int(size.width), height: Int(size.height)) }
}

extension SightCamera {
    init(_ camera: TraceSourceKit.SightCamera) {
        productID = camera.productId
        version = Int(camera.version)
        photoSize = PhotoSize(camera.photoSize)
        guide = camera.limits.guide.map { CGRect($0) }
        kit = Unchecked(camera)
    }
}

extension Outline {
    init(_ outline: TraceSourceKit.Outline) { lines = outline.lines.map { CGRect($0) } }
}

extension ReadyPhoto {
    init(_ photo: TraceSourceKit.ReadyPhoto) {
        jpeg = Data(photo.jpeg)
        kit = Unchecked(photo)
    }
}

extension CheckedRegion {
    init(_ region: TraceSourceKit.CheckedRegion) {
        id = region.id
        name = region.name
        result = switch region.result {
        case .pass: .pass
        case .fail: .fail
        default: .unsure
        }
        reason = region.reason.flatMap {
            switch $0 {
            case .asexpected: .asExpected
            case .wrongcolour: .wrongColour
            case .notlikegoodphoto: .notLikeGoodPhoto
            case .upsidedown: .upsideDown
            case .outofplace: .outOfPlace
            case .wrongposition: .wrongPosition
            case .cannotsee: .cannotSee
            case .notfound: .notFound
            case .notsure: .notSure
            default: nil
            }
        }
        box = CGRect(region.box)
        expected = region.expected.map { $0 as? String }
        seen = region.seen.map { $0 as? String }
    }
}

extension CheckSummary {
    init(_ summary: TraceSourceKit.CheckSummary) {
        id = summary.id
        productID = summary.productId
        version = Int(summary.version)
        itemID = summary.itemId
        status = switch summary.status {
        case .running: .running
        case .completed: .completed
        default: .failed
        }
        result = summary.result.map {
            switch $0 {
            case .pass: .pass
            case .fail: .fail
            case .review: .review
            case .retake: .retake
            default: .unknown
            }
        }
        finalResult = summary.finalResult.map(Decision.init)
        isTest = summary.isTest
        createdAt = Date(summary.createdAt)
    }
}

extension Check {
    init(_ check: TraceSourceKit.Check) {
        summary = CheckSummary(check.summary)
        regions = check.regions.map(CheckedRegion.init)
        retake = check.retake.map(RetakeReason.init)
        decision = check.decision.map {
            DecisionMade(decision: Decision($0.decision), decidedBy: $0.decidedBy, decidedAt: Date($0.decidedAt), note: $0.note)
        }
        replaces = check.replaces
        earlierChecks = check.earlierChecks.map { EarlierChecks(fail: Int($0.fail), review: Int($0.review)) }
        notRight = check.notRight.map(CheckedRegion.init)
        needsPerson = check.needsPerson
        kit = Unchecked(check)
    }
}

extension TraceSourceError {
    init(_ failure: TraceSourceException) { self.init(TraceSightBridgeKt.errorOf(failure: failure)) }
}

extension CheckDelivery {
    init(_ delivery: any TraceSourceKit.CheckDelivery) {
        switch delivery {
        case let done as CheckDeliveryDone: self = .done(Check(done.check))
        case let waiting as CheckDeliveryWaiting: self = .waiting(TraceSourceError(waiting.reason))
        case is CheckDeliveryStillChecking: self = .stillChecking
        case is CheckDeliveryExpired: self = .expired
        default: self = .failed
        }
    }
}

extension SentPhotos {
    init(_ sent: TraceSourceKit.SentPhotos) {
        checks = sent.checks.map(Check.init)
        refused = sent.refused.map { Refused(productID: $0.productId, itemID: $0.itemId, error: TraceSourceError($0.error)) }
    }
}

extension PhotoStatus {
    init(_ status: TraceSourceKit.PhotoStatus) { self.init(waiting: Int(status.waiting), expired: Int(status.expired)) }
}
