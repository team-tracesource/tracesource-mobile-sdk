import SwiftUI

/// The server's answer: right, not right, or a person must look.
struct ResultScreen: View {
    @Environment(\.look) private var look
    let title: String
    let state: CheckState.Finished
    let onNext: () -> Void
    let onCheckAgain: () -> Void
    /// Nil when this person may not decide.
    let onDecide: ((Decision) -> Void)?
    let onClose: (() -> Void)?

    private var check: Check { state.check }
    private var isTest: Bool { check.summary.isTest }

    var body: some View {
        if let made = check.decision { decided(made.decision) }
        else if check.needsPerson { ask }
        else if check.finalResult == .pass { passed }
        else { notRight }
    }

    private var passed: some View {
        Sheet(title: title, isTest: isTest, paper: look.theme.states.goodTint, onClose: onClose) {
            Message(drawing: .tick, title: look.texts.passed, note: look.texts.regionsRight(check.regions.count), ink: look.theme.states.good)
        } actions: { next }
    }

    private var notRight: some View {
        Sheet(title: title, isTest: isTest, paper: look.theme.background, onClose: onClose) { regions(look.texts.notRight) } actions: { next; checkAgain }
    }

    private var ask: some View {
        Sheet(title: title, isTest: isTest, paper: look.theme.background, onClose: state.saving == nil ? onClose : nil) {
            regions(onDecide == nil ? look.texts.personMustLook : look.texts.isItRight)
        } actions: {
            if let onDecide {
                if state.saving != nil { Words(text: look.texts.saving, ink: look.theme.quietText).saysOnAppear(look.texts.saving) }
                if let problem = state.problem {
                    let text = look.texts.notSaved(look.texts.problem(problem))
                    Words(text: text, ink: look.theme.states.wrong).multilineTextAlignment(.center).saysOnAppear(text)
                }
                // Two equal buttons: neither answer is the easy one.
                Group {
                    SightButton(text: look.texts.itIsRight) { onDecide(.pass) }
                    SightButton(text: look.texts.itIsNotRight) { onDecide(.fail) }
                    SightButton(text: look.texts.askSomeoneElse, isMain: true, action: onNext)
                }.disabled(state.saving != nil)
            } else { next }
        }
    }

    private func decided(_ decision: Decision) -> some View {
        let tone: RegionResult = decision == .pass ? .pass : .fail
        return Sheet(title: title, isTest: isTest, paper: look.theme.states.tint(tone), onClose: onClose) {
            Message(drawing: .person, title: look.texts.decided(decision), ink: look.theme.states.strong(tone))
        } actions: {
            next
            if decision == .fail { checkAgain }
        }
    }

    private var next: some View { SightButton(text: look.texts.nextItem, isMain: true, action: onNext) }
    private var checkAgain: some View { SightButton(text: look.texts.checkAgain, action: onCheckAgain) }

    /// The photo, what to answer, and a line for each region that is not right.
    private func regions(_ heading: String) -> some View {
        let shown = check.notRight
        let rest = check.regions.count - shown.count
        return VStack(alignment: .leading, spacing: 0) {
            if let photo = state.photo { RegionPhoto(jpeg: photo, regions: shown, theme: look.theme, texts: look.texts) }
            Words(text: heading, kind: .title).padding(.top, 20).padding(.bottom, 8).accessibilityAddTraits(.isHeader).saysOnAppear(heading)
            if let earlier = check.earlierChecks {
                Words(text: look.texts.earlierChecks(earlier), kind: .small, ink: look.theme.quietText).padding(.bottom, 8)
            }
            ForEach(shown) { region in
                RegionLine(name: region.name, said: look.texts.said(region), result: region.result, reading: reading(of: region))
            }
            if rest > 0 { RegionLine(name: look.texts.more(rest), said: look.texts.result(.pass), result: .pass) }
        }
    }

    /// "brown, white → white, brown", or nil when there was nothing to read.
    private func reading(of region: CheckedRegion) -> String? {
        func said(_ words: [String?]) -> String { words.isEmpty ? "?" : words.map { $0 ?? "?" }.joined(separator: ", ") }
        return region.expected.isEmpty ? nil : "\(said(region.expected)) → \(said(region.seen))"
    }
}

private struct RegionLine: View {
    @Environment(\.look) private var look
    @Environment(\.isTight) private var isTight
    let name: String
    let said: String
    let result: RegionResult
    var reading: String?

    var body: some View {
        VStack(spacing: 0) {
            Rectangle().fill(look.theme.line).frame(height: 1)
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Words(text: name, kind: .name)
                    if let reading { Words(text: reading, kind: .small, ink: look.theme.quietText) }
                    if isTight { tag }
                }
                Spacer()
                if !isTight { tag }
            }
            .padding(.vertical, 8)
            .frame(minHeight: touch)
        }
        .accessibilityElement(children: .combine)
    }

    private var tag: some View { Tag(text: said, ink: look.theme.states.strong(result), tint: look.theme.states.tint(result)) }
}

/// On its way. It cannot be closed: the photo is safe either way, but the person would not know what came of it.
struct SendingScreen: View {
    @Environment(\.look) private var look
    let title: String
    let photo: ReadyPhoto
    let isChecking: Bool

    var body: some View {
        let text = isChecking ? look.texts.checking : look.texts.sending
        Sheet(title: title, paper: look.theme.background, onClose: nil) {
            VStack(spacing: 0) {
                RegionPhoto(jpeg: photo.jpeg, regions: [], theme: look.theme, texts: look.texts)
                MovingLine(isSecondHalf: isChecking).padding(.top, 32)
                Words(text: text, kind: .title).padding(.top, 20).saysOnAppear(text)
            }
        } actions: {}
    }
}

/// Two halves: sending, then looking. It shows which one, never how long.
private struct MovingLine: View {
    @Environment(\.look) private var look
    @Environment(\.accessibilityReduceMotion) private var isStill
    @State private var isAlong = false
    let isSecondHalf: Bool

    var body: some View {
        HStack(spacing: 8) { half(isNow: !isSecondHalf, isDone: isSecondHalf); half(isNow: isSecondHalf, isDone: false) }
            .accessibilityHidden(true)
            .onAppear { if !isStill { withAnimation(.linear(duration: 1.2).repeatForever(autoreverses: true)) { isAlong = true } } }
    }

    private func half(isNow: Bool, isDone: Bool) -> some View {
        Capsule().fill(isDone ? look.theme.text : look.theme.line).frame(width: 96, height: 4)
            .overlay(alignment: isAlong ? .trailing : .leading) { if isNow { Capsule().fill(look.theme.text).frame(width: 40, height: 4) } }
    }
}
