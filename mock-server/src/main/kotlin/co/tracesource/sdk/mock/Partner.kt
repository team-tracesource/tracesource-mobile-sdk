package co.tracesource.sdk.mock

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The sign-in on a partner's own server. It alone knows who someone is: ids that come from the phone
 * are refused, or anyone could ask for a colleague's token.
 */
class Partner {
    private val signedIn = ConcurrentHashMap<String, Who>()

    /** Gives the app a session of the partner's, not a token of ours. */
    fun signIn(who: Who): String = UUID.randomUUID().toString().also { signedIn[it] = who }

    /** @param sent everything else in the request. */
    fun whoIs(session: String?, sent: String): Who {
        if (IDS.any { it in sent }) throw Refusal(400, "IDS_NOT_ALLOWED", "Send only your sign-in, no ids.")
        return session?.let(signedIn::get) ?: throw Refusal(401, "UNAUTHORIZED", "Sign in first.")
    }

    companion object {
        const val SESSION = "Session"
        private val IDS = listOf("customerId", "userId")
    }
}
