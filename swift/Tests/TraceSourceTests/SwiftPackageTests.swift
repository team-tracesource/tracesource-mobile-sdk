import SwiftUI
import XCTest
@testable import TraceSourceSchedulingUI
import TraceSourceScheduling

/// Scheduling, and what every product shares. Each test proves the app stays alive as well.
final class SwiftPackageTests: MockTestCase {
    /// Someone nobody else in this run uses, with no shifts.
    private func newPerson() -> String { "emp-\(UUID().uuidString)" }

    private let nobodyThere = URL(string: "http://127.0.0.1:9")!

    func testShiftsBecomeSwiftValues() async throws {
        let list = try await session("emp-101").scheduling.shifts(from: Date(), to: Date().addingTimeInterval(28 * 86400))
        let night = try XCTUnwrap(list.shifts.first { $0.roleID == "night-porter" })
        XCTAssertEqual(night.timeZone.identifier, "Europe/Stockholm")
        XCTAssertTrue(night.endsOnLaterDay)
        XCTAssertEqual(CalendarDay(night.startsAt, in: night.timeZone), night.day)
        XCTAssertFalse(list.isOfflineCopy)
    }

    func testDaysLeaveAndSwaps() async throws {
        let client = try session(newPerson()).scheduling
        let day = CalendarDay(Date().addingTimeInterval(20 * 86400), in: .current)
        let hours = UnavailableHours(start: WallTime(hour: 8, minute: 0), end: WallTime(hour: 12, minute: 30))
        let marked = try await client.markUnavailable(day, hours: hours)
        XCTAssertEqual(marked.days.map(\.date), [day])
        XCTAssertEqual(marked.days.first?.hours, hours)
        try await client.clearUnavailable(day)

        let key = IdempotencyKey()
        let leave = try await client.requestLeave(firstDay: day, lastDay: day, key: key)
        let again = try await client.requestLeave(firstDay: day, lastDay: day, key: key)
        XCTAssertEqual(leave, again)
        XCTAssertEqual(leave.kind, .leave(firstDay: day, lastDay: day, clashingShiftIDs: []))
        XCTAssertEqual(leave.status, .waiting)
        try await client.withdrawRequest(id: leave.id)

        let offers = try await client.swapOffers().items
        let taken = try await client.takeSwapOffer(id: try XCTUnwrap(offers.first).id)
        XCTAssertEqual(taken.status, .waiting)
        do {
            try await client.takeSwapOffer(id: taken.id)
            XCTFail("Taking it twice should fail")
        } catch let error as TraceSourceError {
            XCTAssertEqual(error.kind, .conflict)
            XCTAssertEqual(error.code, "OFFER_GONE")
            XCTAssertNotNil(error.requestID)
        }
    }

    func testClockingInAndOut() async throws {
        let client = try session(newPerson()).scheduling
        let at = Date().addingTimeInterval(-7200)
        let sent = try await client.clockIn(at: at)
        XCTAssertEqual(sent, .sent)
        let atWork = await client.clockStatus.first { $0.isAtWork }
        XCTAssertEqual(try XCTUnwrap(atWork?.clockedInAt).timeIntervalSince(at), 0, accuracy: 0.01)
        try await client.clockOut()
        let entries = try await client.timeEntries().items
        XCTAssertEqual(entries.count, 1)
        XCTAssertNotNil(entries.first?.clockedOutAt)
        XCTAssertEqual(entries.first?.status, .closed)
    }

    func testOfflineTapWaits() async throws {
        let client = try session(newPerson(), at: nobodyThere).scheduling
        let delivery = try await client.clockIn()
        XCTAssertEqual(delivery, .waiting)
        let failure = await kind { try await client.sendWaitingClocks() }
        XCTAssertEqual(failure, .connectionFailed)
    }

    func testWrongInputThrowsInsteadOfEndingTheApp() async throws {
        for address in ["", "http://example.com", "not an address"] {
            XCTAssertThrowsError(try TraceSource(baseURL: address, mode: .live) { _ in throw CancellationError() }) {
                XCTAssertEqual(($0 as? TraceSourceError)?.kind, .badSetup)
            }
        }
        let session = try session("emp-101")
        let badDay = await kind { try await session.scheduling.clearUnavailable(CalendarDay(year: 2027, month: 2, day: 31)) }
        XCTAssertEqual(badDay, .badSetup)
        let badKey = await kind { try await session.scheduling.offerShift(id: "x", key: IdempotencyKey("")) }
        XCTAssertEqual(badKey, .badSetup)
        let sdk = try TraceSource(baseURL: "https://api.example.com", mode: .live, storage: folder) { _ in throw CancellationError() }
        XCTAssertThrowsError(try sdk.session(for: Person(customerID: "a b", userID: "")))
        let refused = await kind {
            _ = try await sdk.session(for: Person(customerID: "a", userID: "b")).scheduling.availability()
        }
        XCTAssertEqual(refused, .tokenUnavailable)
    }

    func testATokenForSomeoneElseIsRefused() async throws {
        let sdk = try TraceSource(baseURL: "https://api.example.com", mode: .test, storage: folder) { _ in
            EndUserToken(token: "t", expiresAt: .distantFuture, mode: .test, customerID: "hotel-12", userID: "someone-else")
        }
        let session = try sdk.session(for: Person(customerID: "hotel-12", userID: "emp-101"))
        let failure = await kind { _ = try await session.scheduling.availability() }
        XCTAssertEqual(failure, .wrongPerson)
    }

    func testATestTokenInALiveAppIsRefused() async throws {
        let session = try session("emp-101", mode: .live)
        let failure = await kind { _ = try await session.scheduling.availability() }
        XCTAssertEqual(failure, .wrongMode)
    }

    func testSaysWhyATimeWasRefused() async throws {
        let client = try session(newPerson()).scheduling
        do {
            try await client.clockIn(at: Date().addingTimeInterval(3600))
            XCTFail("It should be refused")
        } catch let error as TraceSourceError {
            XCTAssertEqual(error.fields.map(\.code), ["TIME_IN_FUTURE"])
        }
        try await mock.tell("faults", #"{"operationId":"clockIn","status":503,"retryAfter":60}"#)
        try await client.clockIn(at: Date().addingTimeInterval(-73 * 3600))
        try await client.sendWaitingClocks()
        let status = await client.clockStatus.first { @Sendable _ in true }
        XCTAssertEqual(status?.unsent.map(\.refusal), [.tooOld])
    }

    func testSigningOutSaysWhatWaits() async throws {
        let session = try session(newPerson())
        try await mock.tell("faults", #"{"operationId":"clockIn","status":503,"retryAfter":60,"times":2}"#)
        try await session.scheduling.clockIn()
        let first = try await session.signOut()
        XCTAssertEqual(first, .waiting(taps: 1, refusedTaps: 0, photos: 0))
        _ = await kind { try await session.scheduling.sendWaitingClocks() } // the server is still busy
        try await session.scheduling.sendWaitingClocks()
        let second = try await session.signOut()
        XCTAssertEqual(second, .done)
    }

    func testCancelling() async throws {
        let sdk = try TraceSource(baseURL: "https://api.example.com", mode: .test, storage: folder) { _ in
            try await Task.sleep(nanoseconds: 5_000_000_000)
            throw CancellationError()
        }
        let client = try sdk.session(for: Person(customerID: "a", userID: "b")).scheduling
        for wait in [0, 1_000_000, 50_000_000] as [UInt64] {
            let work = Task { try await client.availability() }
            try await Task.sleep(nanoseconds: wait)
            work.cancel()
            let result = await work.result
            XCTAssertThrowsError(try result.get()) { XCTAssertTrue($0 is CancellationError, "\($0)") }
        }
    }

    func testManyCallsAtOnce() async throws {
        let client = try session(newPerson()).scheduling
        try await withThrowingTaskGroup(of: Void.self) { group in
            for _ in 0..<50 { group.addTask { _ = try await client.availability() } }
            try await group.waitForAll()
        }
    }

    @MainActor
    func testAScreenLeftOpenAfterSigningOut() async throws {
        let session = try session("emp-101")
        let model = MyShiftsModel(session.scheduling)
        model.refresh()
        try await wait(for: model) { !$0.days.isEmpty }
        let out = try await session.signOut()
        XCTAssertEqual(out, .done)
        model.refresh()
        try await wait(for: model) { $0.problem == .signInNeeded && $0.days.isEmpty }
        let failure = await kind { _ = try await session.scheduling.availability() }
        XCTAssertEqual(failure, .signedOut)
        XCTAssertFalse(MyShiftsModel(session.scheduling).state.isClocking)
    }

    /// The same place in the app, now for someone else: SwiftUI keeps a model unless it is told not to.
    @MainActor
    func testTheNextPersonNeverSeesTheLastOnesShifts() async throws {
        func screen(_ user: String) throws -> MyShiftsView { MyShiftsView(scheduling: try session(user).scheduling, showClock: false) }
        let next = newPerson()
        let empty = NSHostingView(rootView: try screen(next))
        let shared = NSHostingView(rootView: try screen("emp-101"))
        let windows = [window(with: empty), window(with: shared)]
        defer { windows.forEach { $0.contentView = nil } }
        try await Task.sleep(nanoseconds: 2_000_000_000)
        XCTAssertNotEqual(try picture(of: shared), try picture(of: empty))
        shared.rootView = try screen(next)
        for _ in 0..<100 where try picture(of: shared) != picture(of: empty) { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertEqual(try picture(of: shared), try picture(of: empty))
    }

    /// A partner who sets only light colours, on a phone in dark mode, and the other way round.
    func testTextStaysReadableOnThePartnersColours() throws {
        let light = TraceSourceTheme(background: .white, card: Color(rgb: 0xF0F5ED), accent: Color(rgb: 0xFFE066), notice: Color(rgb: 0xFFF3C4))
        let dark = TraceSourceTheme(background: .black, card: Color(rgb: 0x101820), accent: Color(rgb: 0x0B5C3B), notice: Color(rgb: 0x302000))
        for name in [NSAppearance.Name.aqua, .darkAqua] {
            for color in [light.text, light.quietText, light.onAccent, light.onNotice] { XCTAssertLessThan(try brightness(color, name), 0.4) }
            for color in [dark.text, dark.quietText, dark.onAccent, dark.onNotice] { XCTAssertGreaterThan(try brightness(color, name), 0.6) }
        }
        XCTAssertEqual(TraceSourceTheme(text: .red).text, .red)
        XCTAssertLessThan(try brightness(TraceSourceTheme().text, .aqua), 0.4)
        XCTAssertGreaterThan(try brightness(TraceSourceTheme().text, .darkAqua), 0.6)
    }

    private func brightness(_ color: Color, _ look: NSAppearance.Name) throws -> CGFloat {
        var seen: NSColor?
        try XCTUnwrap(NSAppearance(named: look)).performAsCurrentDrawingAppearance { seen = NSColor(color).usingColorSpace(.sRGB) }
        return try XCTUnwrap(seen).brightnessComponent
    }

    @MainActor
    func testTheScreenDrawsEveryState() async throws {
        let online = MyShiftsModel(try session("emp-101").scheduling)
        online.refresh()
        try await wait(for: online) { !$0.isLoading && $0.clockAction != nil }
        try await draw(online.state, "shifts")
        try await draw(online.state, "shifts-large-text", TraceSourceTheme().large, .accessibility2)

        let offline = MyShiftsModel(try await sameFolderOffline("emp-101"))
        offline.refresh()
        try await wait(for: offline) { $0.savedAt != nil && !$0.isLoading }
        offline.tapClock()
        try await wait(for: offline) { !$0.isClocking && $0.clock?.unsent.isEmpty == false }
        try await draw(offline.state, "offline")
        let own = TraceSourceTheme(
            background: .white, card: Color(red: 0.94, green: 0.96, blue: 0.93),
            accent: Color(red: 0.04, green: 0.36, blue: 0.23), cardRadius: 6, buttonRadius: 6,
            font: { .system($0, design: .rounded) }
        )
        try await draw(online.state, "own-theme", own)
        try await draw(online.state, "own-theme-dark", own, in: .dark)

        let empty = MyShiftsModel(try session(newPerson()).scheduling)
        empty.refresh()
        try await wait(for: empty) { !$0.isLoading }
        XCTAssertNil(empty.state.problem)
        try await draw(empty.state, "empty")

        let nothing = MyShiftsModel(try session(newPerson(), at: nobodyThere).scheduling)
        nothing.refresh()
        try await wait(for: nothing) { !$0.isLoading }
        XCTAssertEqual(nothing.state.problem, .offline)
        try await draw(nothing.state, "offline-nothing-saved")
    }

    /// The saved copy belongs to one address, so the mock itself must stop answering.
    @MainActor
    private func sameFolderOffline(_ user: String) async throws -> SchedulingClient {
        for operation in ["listMyShifts", "listMyTimeEntries", "clockIn"] {
            try await mock.tell("faults", #"{"operationId":"\#(operation)","status":503,"retryAfter":60,"times":1}"#)
        }
        return try session(user).scheduling
    }

    @MainActor
    private func wait(for model: MyShiftsModel, until ready: (MyShiftsState) -> Bool) async throws {
        for _ in 0..<400 where !ready(model.state) { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertTrue(ready(model.state), "\(model.state)")
    }

    /// Drawn by SwiftUI on the Mac at the size of an iPhone. It cannot draw the loading spinner. Set SDK_SHOTS to a folder to keep them.
    @MainActor
    private func draw(_ state: MyShiftsState, _ name: String, _ theme: TraceSourceTheme = TraceSourceTheme(), _ text: DynamicTypeSize = .large, in scheme: ColorScheme = .light) async throws {
        let names = ShiftNames { $0.replacingOccurrences(of: "-", with: " ").capitalizedFirst } site: {
            $0.replacingOccurrences(of: "-", with: " ").capitalized
        }
        let look = Look(theme: theme, names: names, texts: MyShiftsTexts())
        let size = CGSize(width: 393, height: 852)
        let view = MyShiftsContent(
            state: state, look: look, height: size.height,
            refresh: {}, loadMore: {}, tapClock: {}, dismissProblem: {}
        )
        .padding(16)
        .frame(width: size.width, height: size.height, alignment: .top)
        .clipped()
        .background(theme.background)
        .dynamicTypeSize(text)
        .environment(\.colorScheme, scheme)
        try await save(view, "swiftui-\(name)")
    }
}

private extension String {
    var capitalizedFirst: String { prefix(1).uppercased() + dropFirst() }
}
