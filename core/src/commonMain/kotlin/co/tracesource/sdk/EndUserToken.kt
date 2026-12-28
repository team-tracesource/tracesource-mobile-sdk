package co.tracesource.sdk

import kotlin.time.Instant

/**
 * What `POST /developer/end-user-tokens` answered to your server. Pass all four values on, so the
 * SDK can refuse a token that belongs to someone else.
 */
public class EndUserToken(
    public val token: String,
    public val expiresAt: Instant,
    public val customerId: String,
    public val userId: String,
) {
    /** Never prints the token. */
    override fun toString(): String = "EndUserToken(hidden)"
}

/**
 * Asks **your** server for a new token. The SDK calls it when it needs one, never twice at once.
 * Throw anything if you cannot get one, for example when the person must sign in again.
 */
public fun interface TokenProvider {
    public suspend fun fetchToken(person: Person): EndUserToken
}
