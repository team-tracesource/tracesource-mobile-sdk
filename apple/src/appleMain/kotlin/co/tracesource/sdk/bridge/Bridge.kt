package co.tracesource.sdk.bridge

import co.tracesource.sdk.FieldProblem
import co.tracesource.sdk.TraceSourceException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

// Swift cannot catch a Kotlin exception: one that escapes ends the app. So nothing in this package
// throws. Every call hands Swift a BridgeResult, and the Swift package turns it into a Swift error.

/** A value, an error, or neither when a call that answers with nothing went well. */
public class BridgeResult<out T : Any> internal constructor(public val value: T?, public val error: BridgeError?)

public class BridgeError internal constructor(
    public val kind: Kind,
    public val status: Int = 0,
    public val code: String? = null,
    public val requestId: String? = null,
    public val serverMessage: String? = null,
    /** -1 when the server did not say. */
    public val retryAfterSeconds: Double = -1.0,
    public val fields: List<FieldProblem> = emptyList(),
) {
    public enum class Kind {
        Cancelled, ConnectionFailed, TokenUnavailable, WrongPerson, WrongMode, SignedOut, StorageFailed, UnexpectedAnswer,
        NotSignedIn, NotAllowed, NotFound, Conflict, Invalid, Busy, BadSetup, Internal,
    }
}

/** Something running that Swift can stop. */
public class BridgeTask internal constructor(private val job: Job) {
    public fun cancel() {
        job.cancel()
    }
}

/** The last net: without it, a mistake of ours in a coroutine would end the partner's app. */
private val quiet = CoroutineExceptionHandler { _, _ -> }

internal fun newBridgeScope(on: CoroutineDispatcher = Dispatchers.Default) = CoroutineScope(SupervisorJob() + on + quiet)

/** Never cancelled as a whole, so every call is certain to answer. */
internal val bridgeScope = newBridgeScope()

/** Runs [block] and calls [done] exactly once, also when it fails or is cancelled before it starts. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T : Any> answer(done: (BridgeResult<T>) -> Unit, block: suspend () -> T?): BridgeTask {
    val work = bridgeScope.async { block() }
    work.invokeOnCompletion { failure ->
        done(if (failure == null) BridgeResult(work.getCompleted(), null) else BridgeResult(null, failure.toBridge()))
    }
    return BridgeTask(work)
}

/** A flow that fails ends quietly: an exception here would end the app. */
internal fun <T> Flow<T>.watchIn(scope: CoroutineScope, each: (T) -> Unit): BridgeTask =
    BridgeTask(onEach { each(it) }.catch { }.launchIn(scope))

/** For the few things that do not wait. */
internal fun <T : Any> guarded(block: () -> T): BridgeResult<T> = try {
    BridgeResult(block(), null)
} catch (failure: Throwable) {
    BridgeResult(null, failure.toBridge())
}

internal fun Throwable.toBridge(): BridgeError = when (this) {
    is CancellationException -> BridgeError(BridgeError.Kind.Cancelled)
    is TraceSourceException.ConnectionFailed -> BridgeError(BridgeError.Kind.ConnectionFailed)
    is TraceSourceException.TokenUnavailable -> BridgeError(BridgeError.Kind.TokenUnavailable)
    is TraceSourceException.WrongPerson -> BridgeError(BridgeError.Kind.WrongPerson)
    is TraceSourceException.WrongMode -> BridgeError(BridgeError.Kind.WrongMode)
    is TraceSourceException.SignedOut -> BridgeError(BridgeError.Kind.SignedOut)
    is TraceSourceException.StorageFailed -> BridgeError(BridgeError.Kind.StorageFailed)
    is TraceSourceException.UnexpectedAnswer ->
        BridgeError(BridgeError.Kind.UnexpectedAnswer, status, requestId = requestId)
    is TraceSourceException.Refused -> toBridge()
    is IllegalArgumentException -> BridgeError(BridgeError.Kind.BadSetup, code = message)
    else -> BridgeError(BridgeError.Kind.Internal)
}

private fun TraceSourceException.Refused.toBridge(): BridgeError {
    val kind = when (this) {
        is TraceSourceException.NotSignedIn -> BridgeError.Kind.NotSignedIn
        is TraceSourceException.NotAllowed -> BridgeError.Kind.NotAllowed
        is TraceSourceException.NotFound -> BridgeError.Kind.NotFound
        is TraceSourceException.Conflict -> BridgeError.Kind.Conflict
        is TraceSourceException.Invalid -> BridgeError.Kind.Invalid
        is TraceSourceException.Busy -> BridgeError.Kind.Busy
    }
    return BridgeError(
        kind, status, code, requestId, serverMessage,
        retryAfterSeconds = (this as? TraceSourceException.Busy)?.retryAfter?.inWholeMilliseconds?.div(1000.0) ?: -1.0,
        fields = (this as? TraceSourceException.Invalid)?.fields.orEmpty(),
    )
}
