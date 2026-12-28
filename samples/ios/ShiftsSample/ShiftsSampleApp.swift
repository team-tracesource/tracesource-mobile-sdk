import SwiftUI
import TraceSight
import TraceSourceScheduling
import TraceSourceSchedulingUI

/// The mock server on this Mac: `./gradlew :mock-server:run`.
let mock = "http://127.0.0.1:8787"

@main
struct ShiftsSampleApp: App {
    private let session: Session

    init() {
        do {
            // One TraceSource for the whole app.
            let sdk = try TraceSource(baseURL: "\(mock)/api/v1", mode: .test, tokenProvider: fetchToken)
            session = try sdk.session(for: Person(customerID: "hotel-12", userID: "emp-101"))
        } catch {
            fatalError("The settings above are wrong: \(error)")
        }
    }

    var body: some Scene {
        WindowGroup {
            TabView {
                NavigationView {
                    MyShiftsView(scheduling: session.scheduling, names: names).navigationTitle("My shifts")
                }
                .navigationViewStyle(.stack)
                .tabItem { Label("Shifts", systemImage: "calendar") }

                NavigationView {
                    SwapsView(scheduling: session.scheduling).navigationTitle("Swaps")
                }
                .navigationViewStyle(.stack)
                .tabItem { Label("Swaps", systemImage: "arrow.left.arrow.right") }

                ChecksView(sight: session.tracesight)
                    .tabItem { Label("Checks", systemImage: "camera") }
            }
        }
    }
}

/// Your own names for your own ids.
let names = ShiftNames(
    role: { ["front-desk": "Front desk", "night-porter": "Night porter", "breakfast": "Breakfast"][$0] ?? $0 },
    site: { ["stockholm-city": "Stockholm City", "helsinki-harbour": "Helsinki Harbour"][$0] ?? $0 }
)

/// In a real app this asks your own server, which knows who is signed in and holds the key.
@Sendable private func fetchToken(for person: Person) async throws -> EndUserToken {
    struct Answer: Decodable {
        let token, expiresAt, customerId, userId: String
    }
    let url = URL(string: "\(mock)/partner/token?customerId=\(person.customerID)&userId=\(person.userID)")!
    let answer = try JSONDecoder().decode(Answer.self, from: try await URLSession.shared.data(from: url).0)
    let dates = ISO8601DateFormatter()
    dates.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    guard let expiresAt = dates.date(from: answer.expiresAt) else { throw URLError(.cannotParseResponse) }
    return EndUserToken(
        token: answer.token, expiresAt: expiresAt, customerID: answer.customerId, userID: answer.userId
    )
}
