import SwiftUI
import TraceSourceScheduling

/// A screen of your own, straight on the calls.
struct SwapsView: View {
    let scheduling: SchedulingClient
    @State private var offers: [SwapOffer] = []
    @State private var message: String?

    var body: some View {
        List {
            if let message { Text(message) }
            if offers.isEmpty && message == nil { Text("No swaps") }
            ForEach(offers) { offer in
                HStack {
                    VStack(alignment: .leading) {
                        Text("\(offer.shift.day.description) · \(names.role(offer.shift.roleID))")
                        if let name = offer.offeredByName { Text(name).foregroundColor(.secondary) }
                    }
                    Spacer()
                    Button("Take") {
                        Task { await run { try await scheduling.takeSwapOffer(id: offer.id) } }
                    }
                }
            }
        }
        .task { await run {} }
    }

    private func run(_ work: () async throws -> Void) async {
        do {
            try await work()
            offers = try await scheduling.swapOffers().items
            message = nil
        } catch let error as TraceSourceError where error.kind == .conflict {
            message = "Someone was faster"
        } catch {
            message = "Could not reach the server"
        }
    }
}
