import SwiftUI
import TraceSight
import TraceSourceScheduling
import TraceSourceSchedulingUI

@main
struct ShiftsSampleApp: App {
    private let server = PartnerServer()
    private let sdk: TraceSource
    @State private var session: Session?

    init() {
        do {
            // One TraceSource for the whole app.
            sdk = try TraceSource(baseURL: "\(mock)/api/v1", mode: .test) { [server] in try await server.token(for: $0) }
        } catch {
            fatalError("The settings above are wrong: \(error)")
        }
    }

    var body: some Scene {
        WindowGroup {
            if let session {
                Tabs(session: session) { self.session = nil }
            } else {
                SignInView { session = try sdk.session(for: try await server.signIn(name: $0)) }
            }
        }
    }
}

private struct SignInView: View {
    let signIn: (String) async throws -> Void
    @State private var message: String?

    var body: some View {
        List {
            ForEach(["Anna", "Noor"], id: \.self) { name in
                Button("Sign in as \(name)") {
                    Task {
                        do { try await signIn(name.lowercased()) } catch { message = "Could not reach the server" }
                    }
                }
            }
            if let message { Text(message) }
        }
    }
}

private struct Tabs: View {
    let session: Session
    let onSignedOut: () -> Void

    var body: some View {
        TabView {
            NavigationView {
                MyShiftsView(scheduling: session.scheduling, names: names)
                    .navigationTitle("My shifts")
                    .toolbar { SignOutButton(session: session, onSignedOut: onSignedOut) }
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

/// Never drops what was not sent without asking.
private struct SignOutButton: View {
    let session: Session
    let onSignedOut: () -> Void
    @State private var isAsking = false
    @State private var waits = ""

    var body: some View {
        Button("Sign out") { signOut() }
            .alert("Not sent yet", isPresented: $isAsking) {
                Button("Send and sign out") { signOut(sendFirst: true) }
                Button("Delete", role: .destructive) { signOut(delete: true) }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text(waits)
            }
    }

    private func signOut(sendFirst: Bool = false, delete: Bool = false) {
        Task {
            if sendFirst {
                // Without a connection it still waits, so we ask again.
                try? await session.scheduling.sendWaitingClocks()
                _ = try? await session.tracesight.sendWaiting()
            }
            // An error means still signed in: the person can press again.
            switch try? await session.signOut(deleteUnsent: delete) {
            case .done: onSignedOut()
            case let .waiting(taps, refusedTaps, photos):
                waits = "Clock times: \(taps + refusedTaps), photos: \(photos)"
                isAsking = true
            case nil: break
            }
        }
    }
}

/// Your own names for your own ids.
let names = ShiftNames(
    role: { ["front-desk": "Front desk", "night-porter": "Night porter", "breakfast": "Breakfast"][$0] ?? $0 },
    site: { ["stockholm-city": "Stockholm City", "helsinki-harbour": "Helsinki Harbour"][$0] ?? $0 }
)
