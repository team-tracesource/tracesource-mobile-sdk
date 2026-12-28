import SwiftUI
@testable import TraceSightUI
import TraceSourceScheduling
import XCTest

/// The whole photo check from Swift. `StillCamera` shows one drawn photo; no real camera is used.
final class TraceSightTests: MockTestCase {
    private let product = "test-product"

    override func tearDown() async throws { try await mock.tell("online") }

    @MainActor
    private func drawing(_ how: String = "") async throws -> Data {
        let url = try XCTUnwrap(URL(string: "\(mock.address)/mock/item.jpg?\(how)"))
        return try await URLSession.shared.data(from: url).0
    }

    @MainActor
    private func readyPhoto(_ sight: TraceSightClient) async throws -> ReadyPhoto {
        guard case .ready(let photo) = try await sight.prepare(try await drawing(), for: sight.camera(productID: product)) else {
            XCTFail("The drawn photo was refused")
            throw URLError(.cannotDecodeContentData)
        }
        return photo
    }

    @MainActor
    func testAnswersBecomeSwiftValues() async throws {
        let sight = try session("emp-101").tracesight
        let camera = try await sight.camera(productID: product)
        XCTAssertEqual(camera.photoSize, PhotoSize(width: 1600, height: 1200))
        let outline = try await sight.outline(for: camera)
        XCTAssertFalse(try XCTUnwrap(outline).lines.isEmpty)
        let photo = try await readyPhoto(sight)
        guard case .done(let check) = try await sight.check(productID: product, photo: photo, itemID: "test-fail") else {
            return XCTFail("No answer")
        }
        XCTAssertEqual(check.result, .fail)
        XCTAssertEqual(check.notRight.map(\.result), [.fail, .unsure])
        XCTAssertEqual(check.notRight.first?.reason, .notFound)
        XCTAssertEqual(check.summary.createdAt.timeIntervalSinceNow, 0, accuracy: 60)
        let kept = try await sight.photo(of: check)
        XCTAssertEqual(kept, photo.jpeg)

        guard case .retake(.exposure) = try await sight.prepare(try await drawing("light=0.05"), for: camera) else {
            return XCTFail("A dark photo is refused before it is sent")
        }
    }

    @MainActor
    func testOfflineThenOnlineAndSigningOut() async throws {
        let session = try session("emp-\(UUID().uuidString)")
        let sight = session.tracesight
        let photo = try await readyPhoto(sight)
        try await mock.tell("offline")
        guard case .waiting(let why) = try await sight.check(productID: product, photo: photo, itemID: "test-pass") else {
            return XCTFail("It should wait")
        }
        XCTAssertEqual(why.kind, .connectionFailed)
        let waiting = await sight.photoStatus.first { @Sendable _ in true }
        XCTAssertEqual(waiting?.waiting, 1)
        try await mock.tell("online")
        let sent = try await sight.sendWaiting()
        XCTAssertEqual(sent.checks.map(\.result), [.pass])

        try await mock.tell("offline")
        _ = try await sight.check(productID: product, photo: photo)
        XCTAssertEqual(try photosOnDisk(), 1)
        let waits = try await session.signOut()
        XCTAssertEqual(waits, .waiting(taps: 0, refusedTaps: 0, photos: 1))
        XCTAssertEqual(try photosOnDisk(), 1)
        let out = try await session.signOut(deleteUnsent: true)
        XCTAssertEqual(out, .done)
        XCTAssertEqual(try photosOnDisk(), 0)
        let failure = await kind { _ = try await sight.sendWaiting() }
        XCTAssertEqual(failure, .signedOut)
    }

    /// The first try still runs on the server, so the photo waits and is not refused.
    @MainActor
    func testAPhotoTheServerIsStillBusyWithIsKept() async throws {
        let sight = try session("emp-\(UUID().uuidString)").tracesight
        let photo = try await readyPhoto(sight)
        try await mock.tell("faults", #"{"operationId":"createTraceSightCheck","status":409,"retryAfter":0,"times":3}"#)
        guard case .waiting(let why) = try await sight.check(productID: product, photo: photo, itemID: "test-pass") else {
            return XCTFail("It should wait")
        }
        XCTAssertEqual(why.kind, .busy)
        XCTAssertEqual(try photosOnDisk(), 1)
        let sent = try await sight.sendWaiting()
        XCTAssertEqual(sent.checks.map(\.result), [.pass])
        XCTAssertEqual(try photosOnDisk(), 0)
    }

    /// The clean-up itself is tested in Kotlin with a clock it can set. Here the saved note is made older instead.
    @MainActor
    func testSaysHowManyOldPhotosWereDeletedWhileTheAppWasClosed() async throws {
        let item = try await drawing()
        let person = "emp-\(UUID().uuidString)"
        let before = try session(person).tracesight
        let photo = try await readyPhoto(before)
        try await mock.tell("offline")
        _ = try await before.check(productID: product, photo: photo)
        try await mock.tell("online")
        try makePhotosOld()

        let sight = try session(person).tracesight
        let model = CheckModel(sight, productID: product, camera: StillCamera(photo: item))
        model.start()
        try await wait(for: model) { if case .aiming(let now) = $0 { now.isReady && now.outline != nil } else { false } }
        for _ in 0..<100 where model.photoStatus.expired == 0 { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertEqual([model.photoStatus.waiting, model.photoStatus.expired], [0, 1])
        XCTAssertEqual(try photosOnDisk(), 0)
        try await draw(model, "19-photos-deleted", item)
        try await sight.dismissExpired()
        let after = await sight.photoStatus.first { @Sendable _ in true }
        XCTAssertEqual(after?.expired, 0)
        model.close()
    }

    private func makePhotosOld() throws {
        var changed = 0
        for path in try FileManager.default.subpathsOfDirectory(atPath: folder.path) {
            let file = folder.appendingPathComponent(path)
            guard let note = try? String(contentsOf: file, encoding: .utf8), note.contains("\"takenAt\"") else { continue }
            let old = note.replacingOccurrences(of: #""takenAt":"[^"]*""#, with: #""takenAt":"2020-01-01T00:00:00Z""#, options: .regularExpression)
            try old.write(to: file, atomically: true, encoding: .utf8)
            changed += 1
        }
        XCTAssertEqual(changed, 1)
    }

    private func photosOnDisk() throws -> Int {
        try FileManager.default.subpathsOfDirectory(atPath: folder.path).filter { $0.hasSuffix(".jpg") }.count
    }

    /// Swift cannot catch a Kotlin exception: one that escapes ends the app.
    @MainActor
    func testStrangeNumbersDoNotEndTheApp() async throws {
        let session = try session("emp-101")
        let camera = StillCamera(photo: try await drawing())
        for size in [PhotoSize(width: 0, height: 0), PhotoSize(width: 0, height: 9), PhotoSize(width: -1, height: 9)] {
            let seen = await camera.look(size: size)
            XCTAssertEqual(seen, Data())
        }
        _ = MyShiftsModel(session.scheduling, clockInOpens: .nan)
        for product in ["", ".."] {
            let failure = await kind { _ = try await session.tracesight.camera(productID: product) }
            XCTAssertEqual(failure, .notFound)
        }
    }

    @MainActor
    func testABackupNeverHoldsThePhotos() async throws {
        let sight = try session("emp-101").tracesight
        _ = sight
        XCTAssertEqual(try folder.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
    }

    @MainActor
    func testAPersonDecidesOnce() async throws {
        let sight = try session("emp-101").tracesight
        guard case .done(let check) = try await sight.check(productID: product, photo: try await readyPhoto(sight), itemID: "test-review") else {
            return XCTFail("No answer")
        }
        let waiting = try await sight.waitingForPerson(productID: product).items
        XCTAssertTrue(waiting.contains { $0.id == check.id })
        let decided = try await sight.decide(productID: product, checkID: check.id, .pass, note: "Only a reflection")
        XCTAssertEqual(decided.finalResult, .pass)
        XCTAssertEqual(decided.decision?.decidedBy, "emp-101")
        let second = await kind { [product] in try await sight.decide(productID: product, checkID: check.id, .fail) }
        XCTAssertEqual(second, .conflict)
    }

    @MainActor
    func testTheScreenDrawsEveryState() async throws {
        let item = try await drawing()
        let sight = try session("emp-101").tracesight
        let camera = StillCamera(photo: item)
        let model = CheckModel(sight, productID: product, camera: camera)
        try await draw(model, "01-opening", item)
        model.start()
        try await wait(for: model) { if case .aiming(let now) = $0 { now.isReady && now.isLocked && now.outline != nil } else { false } }
        try await draw(model, "03-guide-ready", item)
        try await draw(model, "17-guide-landscape", item, size: CGSize(width: 852, height: 393))
        try await draw(model, "18-guide-small-large-text", item, size: CGSize(width: 320, height: 568), text: .accessibility2)

        // The SDK waits as long as the server asks, so there is time to look.
        try await mock.tell("faults", #"{"operationId":"createTraceSightCheck","status":503,"retryAfter":1}"#)
        model.take()
        try await wait(for: model) { if case .sending = $0 { true } else { false } }
        try await draw(model, "04-sending", item)
        try await wait(for: model) { if case .finished = $0 { true } else { false } }

        try await photograph(model, "test-pass")
        try await draw(model, "05-passed", item)
        try await draw(model, "05-passed-dark", item, dark: true)
        try await photograph(model, "test-fail")
        try await draw(model, "06-not-right", item)
        try await draw(model, "06-not-right-dark", item, dark: true)
        try await draw(model, "06-not-right-large-text", item, size: CGSize(width: 320, height: 568), text: .accessibility2)
        try await draw(model, "06-not-right-own-theme", item, theme: TraceSourceTheme(
            background: .white, accent: Color(red: 0.11, green: 0.31, blue: 0.85), cardRadius: 4, buttonRadius: 28,
            font: { .system($0, design: .rounded) }
        ))
        try await photograph(model, "test-retake")
        try await draw(model, "11-retake-line-up", item)
        try await photograph(model, "test-review")
        try await draw(model, "07-person-must-look", item, canDecide: false)
        try await draw(model, "08-decision", item)
        model.decide(.pass)
        try await wait(for: model) { if case .finished(let now) = $0 { now.check.decision != nil } else { false } }
        try await draw(model, "10-decided", item)

        model.next(itemID: "test-pass")
        try await wait(for: model) { if case .aiming(let now) = $0 { now.isReady } else { false } }
        try await mock.tell("offline")
        model.take()
        try await wait(for: model) { if case .notThrough(.offline, _, true) = $0 { true } else { false } }
        try await draw(model, "13-offline", item)
        try await mock.tell("online")
        model.sendAgain()
        try await wait(for: model) { if case .finished(let now) = $0 { now.check.result == .pass } else { false } }
        model.close()
    }

    @MainActor
    func testSaysWhyItCannotStart() async throws {
        let item = try await drawing()
        let sight = try session("emp-101").tracesight
        for (opening, name) in [(CameraOpening.noPermission, "14-camera-off"), (.noCamera, "15-no-camera")] {
            let model = CheckModel(sight, productID: product, camera: ClosedCamera(opening))
            model.start()
            try await wait(for: model) { if case .noCamera(let needs) = $0 { needs == (opening == .noPermission) } else { false } }
            try await draw(model, name, item)
        }
        let notReady = CheckModel(sight, productID: "product-without-version", camera: StillCamera(photo: item))
        notReady.start()
        try await wait(for: notReady) { if case .cannotStart(.notReady) = $0 { true } else { false } }
        try await draw(notReady, "16-not-ready", item)
    }

    @MainActor
    func testAScreenLeftOpenAfterSigningOut() async throws {
        let session = try session("emp-101")
        let model = CheckModel(session.tracesight, productID: product, camera: StillCamera(photo: try await drawing()))
        model.start()
        try await wait(for: model) { if case .aiming(let now) = $0 { now.isReady } else { false } }
        model.setItem("test-pass")
        model.take()
        try await wait(for: model) { if case .finished(let now) = $0 { now.photo != nil } else { false } }
        // The next person must not see the photo.
        let out = try await session.signOut()
        XCTAssertEqual(out, .done)
        try await wait(for: model) { if case .cannotStart(.signInNeeded) = $0 { true } else { false } }
        model.start()
        model.take()
        try await wait(for: model) { if case .cannotStart(.signInNeeded) = $0 { true } else { false } }
    }

    @MainActor
    private func photograph(_ model: CheckModel, _ item: String) async throws {
        model.next(itemID: item)
        model.setItem(item)
        try await wait(for: model) { if case .aiming(let now) = $0 { now.isReady } else { false } }
        model.take()
        try await wait(for: model) { state in
            switch state {
            case .finished, .retake: true
            default: false
            }
        }
    }

    @MainActor
    private func wait(for model: CheckModel, until ready: (CheckState) -> Bool) async throws {
        for _ in 0..<400 where !ready(model.state) { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertTrue(ready(model.state), "\(model.state)")
    }

    @MainActor
    private func draw(
        _ model: CheckModel, _ name: String, _ item: Data, theme: TraceSourceTheme = TraceSourceTheme(), dark: Bool = false,
        canDecide: Bool = true, size: CGSize = CGSize(width: 393, height: 852), text: DynamicTypeSize = .large
    ) async throws {
        let options = TraceSightOptions(title: "Box A", canDecide: canDecide, onNext: {}, onClose: {})
        let picture = try XCTUnwrap(NSImage(data: item))
        let view = TraceSightContent(model: model, options: options, theme: text.isAccessibilitySize ? theme.large : theme) { Image(nsImage: picture).resizable().scaledToFill() }
            .dynamicTypeSize(text)
            .environment(\.colorScheme, dark ? .dark : .light)
        try await save(view, "swiftui-sight-\(name)", size: size)
    }
}

private final class ClosedCamera: CameraSource {
    private let answer: CameraOpening
    init(_ answer: CameraOpening) { self.answer = answer }
    func open() async -> CameraOpening { answer }
    func look(size: PhotoSize) async -> Data? { nil }
    func take() async -> Data? { nil }
    func lock() async -> Bool { false }
    func unlock() async {}
    func close() {}
}
