package co.tracesource.sdk.internal

import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.Person
import co.tracesource.sdk.TokenProvider
import co.tracesource.sdk.TraceSourceException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** Holds the token in memory only. Many callers that need a new one share one request for it. */
internal class TokenSource(
    private val person: Person,
    private val mode: DataMode,
    private val provider: TokenProvider,
    private val scope: CoroutineScope,
    private val clock: Clock,
) {
    private class Held(val token: EndUserToken, val trustExpiry: Boolean)

    private val lock = Mutex()
    private val held = MutableStateFlow<Held?>(null)
    private var fetching: Deferred<Result<EndUserToken>>? = null

    /** @param refused the token the server just answered 401 to. */
    suspend fun token(refused: EndUserToken?): EndUserToken {
        val fetch = lock.withLock {
            held.value?.takeIf { it.token.token != refused?.token && !it.isEnding() }?.let { return it.token }
            // It runs in the session, so one cancelled caller does not cancel it for the others.
            fetching?.takeIf { it.isActive } ?: scope.async { runCatching { fetch() } }.also { fetching = it }
        }
        return try {
            // A Result, because coroutines may swap an exception for a copy when it crosses over.
            fetch.await().getOrThrow()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw TraceSourceException.SignedOut()
        }
    }

    fun forget() {
        held.value = null
    }

    private suspend fun fetch(): EndUserToken {
        val token = try {
            withTimeout(PROVIDER_TIMEOUT) { provider.fetchToken(person) }
        } catch (_: TimeoutCancellationException) {
            throw TraceSourceException.TokenUnavailable()
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw TraceSourceException.TokenUnavailable(cancelled)
        } catch (failure: Exception) {
            throw TraceSourceException.TokenUnavailable(failure)
        }
        if (token.customerId != person.customerId || token.userId != person.userId) {
            throw TraceSourceException.WrongPerson()
        }
        if (token.mode != mode) throw TraceSourceException.WrongMode()
        currentCoroutineContext().ensureActive()
        // A new token that looks old means the phone's clock is wrong. Then wait for a 401 instead.
        held.value = Held(token, trustExpiry = token.expiresAt - clock.now() > EARLY)
        return token
    }

    private fun Held.isEnding() = trustExpiry && token.expiresAt - clock.now() <= EARLY

    private companion object {
        val EARLY = 60.seconds
        val PROVIDER_TIMEOUT = 30.seconds
    }
}
