import Foundation
package import TraceSourceKit

/// One page of a list. Pass ``nextCursor`` to get the next one; `nil` means the end.
public struct Page<Item: Sendable>: Sendable {
    public let items: [Item]
    public let nextCursor: String?

    package init(items: [Item], nextCursor: String?) {
        self.items = items
        self.nextCursor = nextCursor
    }
}

/// Marks one action, so sending it twice does it once. If a call fails and the person taps again,
/// pass the same key. The server remembers a phone's keys for 8 days.
public struct IdempotencyKey: Hashable, Sendable {
    public let value: String

    public init(_ value: String = UUID().uuidString) { self.value = value }
}

package extension Date {
    init(_ instant: KotlinInstant) {
        self.init(timeIntervalSince1970: Double(instant.epochSeconds) + Double(instant.nanosecondsOfSecond) / 1e9)
    }
}
