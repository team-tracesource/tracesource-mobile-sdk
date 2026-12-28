import SwiftUI
import TraceSourceCore
import TraceSourceUI
import XCTest

/// The Swift package on the real Kotlin binary and the mock server. Run it with
/// scripts/test-swift.sh, which starts the mock.
class MockTestCase: XCTestCase {
    private(set) var mock = Mock(address: URL(string: "http://127.0.0.1")!)
    private(set) var folder = FileManager.default.temporaryDirectory

    override func setUpWithError() throws {
        let address = try XCTUnwrap(ProcessInfo.processInfo.environment["TRACESOURCE_MOCK"], "Run scripts/test-swift.sh")
        mock = Mock(address: try XCTUnwrap(URL(string: address)))
        folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    }

    override func tearDown() { try? FileManager.default.removeItem(at: folder) }

    private struct Answer<Content: Decodable>: Decodable { let data: Content }
    private struct SignedIn: Decodable { let session: String }
    private struct Token: Decodable { let token, expiresAt, mode, customerId, userId: String }

    /// The partner's own server.
    private static func partner<Content: Decodable>(_ mock: URL, _ path: String, login: String? = nil, body: String = "") async throws -> Content {
        var request = URLRequest(url: mock.appendingPathComponent("partner/\(path)"))
        request.httpMethod = "POST"
        request.httpBody = Data(body.utf8)
        request.setValue(login, forHTTPHeaderField: "Session")
        return try JSONDecoder().decode(Answer<Content>.self, from: try await URLSession.shared.data(for: request).0).data
    }

    func session(_ user: String, at address: URL? = nil, mode: DataMode = .test) throws -> Session {
        let mock = mock.address
        let sdk = try TraceSource(
            baseURL: (address ?? mock).appendingPathComponent("api/v1").absoluteString, mode: mode, storage: folder
        ) { _ in
            let login: SignedIn = try await Self.partner(mock, "sign-in", body: #"{"name":"\#(user)"}"#)
            let token: Token = try await Self.partner(mock, "token", login: login.session)
            return EndUserToken(
                token: token.token, expiresAt: try XCTUnwrap(ISO8601DateFormatter().date(from: token.expiresAt)),
                mode: try XCTUnwrap(DataMode(rawValue: token.mode)),
                customerID: token.customerId, userID: token.userId
            )
        }
        return try sdk.session(for: Person(customerID: "hotel-12", userID: user))
    }

    /// Draws with SwiftUI on the Mac, at the size of an iPhone. Set SDK_SHOTS to a folder to keep the pictures.
    @MainActor
    func save(_ view: some View, _ name: String, size: CGSize = CGSize(width: 393, height: 852)) async throws {
        let host = NSHostingView(rootView: view.frame(width: size.width, height: size.height))
        let window = window(with: host, size)
        defer { window.contentView = nil }
        try await Task.sleep(nanoseconds: 200_000_000) // photos are read away from the main thread
        let png = try picture(of: host)
        XCTAssertGreaterThan(png.count, 5_000, "\(name) is empty")
        guard let shots = ProcessInfo.processInfo.environment["SDK_SHOTS"] else { return }
        try FileManager.default.createDirectory(atPath: shots, withIntermediateDirectories: true)
        try png.write(to: URL(fileURLWithPath: shots).appendingPathComponent("\(name).png"))
    }

    @MainActor
    func window(with host: NSView, _ size: CGSize = CGSize(width: 393, height: 852)) -> NSWindow {
        host.frame = CGRect(origin: .zero, size: size)
        let window = NSWindow(contentRect: host.frame, styleMask: .borderless, backing: .buffered, defer: false)
        window.isReleasedWhenClosed = false
        window.contentView = host
        host.layoutSubtreeIfNeeded()
        return window
    }

    /// A PNG of what it shows now.
    @MainActor
    func picture(of host: NSView) throws -> Data {
        let size = host.bounds.size
        let picture = try XCTUnwrap(NSBitmapImageRep(
            bitmapDataPlanes: nil, pixelsWide: Int(size.width) * 2, pixelsHigh: Int(size.height) * 2, bitsPerSample: 8,
            samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0
        ))
        picture.size = size
        host.cacheDisplay(in: host.bounds, to: picture)
        return try XCTUnwrap(picture.representation(using: .png, properties: [:]))
    }
}

/// Asks the mock itself for something, such as `offline`.
struct Mock: Sendable {
    let address: URL

    func tell(_ what: String, _ body: String = "") async throws {
        var request = URLRequest(url: address.appendingPathComponent("mock/\(what)"))
        request.httpMethod = "POST"
        request.httpBody = Data(body.utf8)
        _ = try await URLSession.shared.data(for: request)
    }
}

func kind(of work: @Sendable () async throws -> Void) async -> TraceSourceError.Kind? {
    do {
        try await work()
        return nil
    } catch {
        return (error as? TraceSourceError)?.kind
    }
}

extension TraceSourceTheme {
    /// The font sizes an iPhone uses at `.accessibility2`. A Mac never scales its fonts, so a large picture must set them.
    var large: TraceSourceTheme {
        var theme = self
        theme.font = { .system(size: [.title2: 39, .headline: 33, .body: 33, .subheadline: 30, .caption: 27][$0] ?? 33, weight: $0 == .headline ? .semibold : .regular) }
        return theme
    }
}
