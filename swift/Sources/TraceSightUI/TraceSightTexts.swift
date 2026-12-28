import SwiftUI
@_exported import TraceSight
@_exported import TraceSourceUI

/// Every text on the screens, in English. Change or translate any of them.
public struct TraceSightTexts: Sendable {
    public var test = "Test"
    public var close = "Close"
    public var ok = "OK"
    public var opening = "Opening the camera"
    public var cameraView = "What the camera sees"
    public var photo = "The photo"

    public var takePhoto = "Take the photo"
    public var focusHeld = "Focus held"
    public var focusAgain = "Focus again"
    public var takeAgain = "Take it again"
    public var tryAgain = "Try again"
    public var nextItem = "Next item"
    public var checkAgain = "Fixed, check again"
    public var askSomeoneElse = "Ask someone else"
    public var openSettings = "Open settings"

    public var sending = "Sending"
    public var checking = "Looking"
    public var savedOnPhone = "The photo is saved on this phone"
    public var resultNotHere = "The result is not here yet"
    public var expired: @Sendable (_ count: Int, _ days: Int) -> String = {
        $0 == 1 ? "1 unsent photo was deleted after \($1) days" : "\($0) unsent photos were deleted after \($1) days"
    }

    public var passed = "Passed"
    public var notRight = "Not right"
    public var personMustLook = "A person must look"
    public var isItRight = "Is it right?"
    /// Of the same item.
    public var earlierChecks: @Sendable (Check.EarlierChecks) -> String = { "Earlier checks: \($0.fail) not right, \($0.review) not sure" }
    public var itIsRight = "It is right"
    public var itIsNotRight = "It is not right"
    public var saving = "Saving"
    public var notSaved: @Sendable (_ problem: String) -> String = { "\($0). Not saved, try again." }
    /// Only the regions that were set up. It says nothing about the rest of the item.
    public var regionsRight: @Sendable (_ count: Int) -> String = { $0 == 1 ? "1 region looks right" : "\($0) regions look right" }
    public var more: @Sendable (_ count: Int) -> String = { "\($0) more" }
    public var decided: @Sendable (Decision) -> String = { $0 == .pass ? "Saved as right" : "Saved as not right" }

    public var cameraIsOff = "The camera is off"
    public var allowCamera = "Allow it for this app"
    public var noCamera = "No camera here"

    public var hint: @Sendable (Hint) -> String = {
        switch $0 {
        case .tooDark: "It is too dark"
        case .tooBright: "There is too much light"
        case .shine: "Tilt it a little, there is a shine"
        case .moveCloser: "Move a little closer"
        case .moveBack: "Move back a little"
        case .moveIntoFrame: "Move it into the frame"
        case .holdSteady: "Hold still"
        }
    }
    public var retake: @Sendable (RetakeReason) -> String = {
        switch $0 {
        case .blur: "It is blurred. Hold still"
        case .exposure: "The light is not right"
        case .glare: "There is a shine on it"
        case .framing: "It is not in the frame"
        case .alignment: "Line it up with the outline"
        case .wrongSize, .unreadable, .other: "This photo cannot be used"
        }
    }
    /// What is wrong with a region, in a few words. `nil`: say only the result.
    public var reason: @Sendable (RegionReason) -> String? = {
        switch $0 {
        case .wrongColour: "Wrong colour"
        case .notLikeGoodPhoto: "Looks different"
        case .upsideDown: "Upside down"
        case .outOfPlace: "Out of place"
        case .wrongPosition: "Wrong position"
        case .cannotSee: "Cannot see it"
        case .notFound: "Not found"
        case .asExpected, .notSure: nil
        }
    }
    public var result: @Sendable (RegionResult) -> String = {
        switch $0 {
        case .pass: "Right"
        case .fail: "Not right"
        case .unsure: "Not sure"
        }
    }
    public var problem: @Sendable (SightProblem) -> String = {
        switch $0 {
        case .offline: "No connection"
        case .busy: "TraceSight is busy"
        case .signInNeeded: "Sign in again"
        case .stillChecking: "Still looking"
        case .notAllowed: "You cannot do this"
        case .notFound: "It is not here"
        case .notReady: "This product is not ready yet"
        case .phoneFull: "No room on this phone"
        case .expired: "The photo waited too long"
        case .other: "That did not work"
        }
    }

    public init() {}

    func said(_ region: CheckedRegion) -> String { region.reason.flatMap(reason) ?? result(region.result) }
}

/// What every screen here draws with.
struct Look: Sendable {
    var theme = TraceSourceTheme()
    var texts = TraceSightTexts()
}

private struct LookKey: EnvironmentKey { static let defaultValue = Look() }

extension EnvironmentValues {
    var look: Look {
        get { self[LookKey.self] }
        set { self[LookKey.self] = newValue }
    }
}

extension StateColors {
    func strong(_ result: RegionResult) -> Color {
        switch result {
        case .pass: good
        case .fail: wrong
        case .unsure: unsure
        }
    }

    func tint(_ result: RegionResult) -> Color {
        switch result {
        case .pass: goodTint
        case .fail: wrongTint
        case .unsure: unsureTint
        }
    }
}
