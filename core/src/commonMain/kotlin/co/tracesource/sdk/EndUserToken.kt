package co.tracesource.sdk

import kotlin.time.Instant

/**
 * What `POST /developer/end-user-tokens` answered to your server. Pass all five values on, so the
 * SDK can refuse a token that belongs to someone else, or a live one in a test app.
 */
public class EndUserToken(
    public val token: String,
    public val expiresAt: Instant,
    /** `test` or `live` in the answer. */
    public val mode: DataMode,
    public val customerId: String,
    public val userId: String,
) {
    /** Never prints the token. */
    override fun toString(): String = "EndUserToken(hidden)"
}

/**
 * Asks **your** server for a new token. Send only your own sign-in: your server knows who that is.
 * [Person] is here to tell sessions apart on the phone, not to be sent. The SDK calls it when it needs one, never twice at once.
 * Throw anything if you cannot get one, for example when the person must sign in again.
 */
public fun interface TokenProvider {
    public suspend fun fetchToken(person: Person): EndUserToken
}
