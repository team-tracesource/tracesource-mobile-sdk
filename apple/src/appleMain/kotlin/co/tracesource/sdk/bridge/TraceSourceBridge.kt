package co.tracesource.sdk.bridge

import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.Person
import co.tracesource.sdk.Session
import co.tracesource.sdk.SignOut
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TokenProvider
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.appStorageFolder
import kotlinx.coroutines.CompletableDeferred
import kotlin.time.Instant

/** Swift answers with [token] or [failed]. A second answer is ignored. */
public class BridgeTokenReply internal constructor() {
    internal val token = CompletableDeferred<EndUserToken>()

    public fun token(token: String, expiresAt: Double, isLive: Boolean, customerId: String, userId: String) {
        this.token.complete(EndUserToken(token, instant(expiresAt), modeOf(isLive), customerId, userId))
    }

    public fun failed() {
        token.completeExceptionally(IllegalStateException("The token function failed."))
    }
}

public class TraceSourceBridge private constructor(private val sdk: TraceSource) {

    public fun session(customerId: String, userId: String): BridgeResult<SessionBridge> =
        guarded { SessionBridge(sdk.session(Person(customerId, userId))) }

    public companion object {
        /** @param folder where offline copies go, or `null` for the usual place. */
        public fun start(
            baseUrl: String,
            isLive: Boolean,
            folder: String?,
            fetchToken: (customerId: String, userId: String, reply: BridgeTokenReply) -> Unit,
        ): BridgeResult<TraceSourceBridge> = guarded {
            val config = TraceSourceConfig(baseUrl, modeOf(isLive))
            val tokens = TokenProvider { person ->
                BridgeTokenReply().also { fetchToken(person.customerId, person.userId, it) }.token.await()
            }
            TraceSourceBridge(TraceSource(config, appStorageFolder(folder), tokens))
        }
    }
}

public class SessionBridge internal constructor(internal val session: Session) {
    /** Different for each sign-in: see [Session.id]. */
    public val id: String get() = session.id

    public fun signOut(deleteUnsent: Boolean, done: (BridgeResult<SignOut>) -> Unit): BridgeTask =
        answer(done) { session.signOut(deleteUnsent) }
}

private fun modeOf(isLive: Boolean) = if (isLive) DataMode.Live else DataMode.Test

/** Seconds since 1970, as Swift's `Date` counts them. */
internal fun instant(seconds: Double): Instant = Instant.fromEpochMilliseconds((seconds * 1000).toLong())
