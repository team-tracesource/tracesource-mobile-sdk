import Foundation
package import TraceSourceKit

/// Kotlin objects here never change after they are made, or lock inside.
package struct Unchecked<Value>: @unchecked Sendable {
    package let value: Value
    package init(_ value: Value) { self.value = value }
}

/// Lets a Swift task stop the Kotlin work, also when it is cancelled before the work has started.
package final class TaskBox: @unchecked Sendable {
    private let lock = NSLock()
    private var task: BridgeTask?
    private var isCancelled = false

    package init() {}

    package func hold(_ task: BridgeTask) {
        lock.lock()
        self.task = task
        let cancelNow = isCancelled
        lock.unlock()
        if cancelNow { task.cancel() }
    }

    package func cancel() {
        lock.lock()
        isCancelled = true
        let task = task
        lock.unlock()
        task?.cancel()
    }
}

private func swiftError(_ error: BridgeError) -> any Error {
    if error.kind == .cancelled { return CancellationError() }
    return TraceSourceError(error)
}

/// For the few things that do not wait.
func unwrap<T: AnyObject>(_ result: BridgeResult<T>) throws -> T {
    if let error = result.error { throw swiftError(error) }
    guard let value = result.value else { throw TraceSourceError.noAnswer }
    return value
}

/// Runs a Kotlin call that may answer with nothing.
package func answerIfAny<T: AnyObject>(
    _ start: (@escaping (BridgeResult<T>) -> Void) -> BridgeTask
) async throws -> T? {
    let box = TaskBox()
    let answer: Unchecked<T?> = try await withTaskCancellationHandler {
        try await withCheckedThrowingContinuation { continuation in
            box.hold(start { result in
                if let error = result.error {
                    continuation.resume(throwing: swiftError(error))
                } else {
                    continuation.resume(returning: Unchecked(result.value))
                }
            })
        }
    } onCancel: {
        box.cancel()
    }
    return answer.value
}

/// Runs a Kotlin call that always has an answer.
package func answer<T: AnyObject>(
    _ start: (@escaping (BridgeResult<T>) -> Void) -> BridgeTask
) async throws -> T {
    guard let value = try await answerIfAny(start) else { throw TraceSourceError.noAnswer }
    return value
}

/// Runs a Kotlin call that answers with nothing.
package func finish(_ start: (@escaping (BridgeResult<AnyObject>) -> Void) -> BridgeTask) async throws {
    _ = try await answerIfAny(start)
}
