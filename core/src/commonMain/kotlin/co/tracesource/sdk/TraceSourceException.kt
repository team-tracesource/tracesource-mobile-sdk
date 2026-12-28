package co.tracesource.sdk

import kotlin.time.Duration

/**
 * Everything a call can fail with, apart from being cancelled. We may add kinds, so keep an `else`.
 *
 * [message] is safe to log: it never holds a key, a token, an id of a person or the server's text.
 */
public sealed class TraceSourceException(message: String, cause: Throwable? = null) : Exception(message, cause) {

    /** The server could not be reached, or did not answer in time. */
    public class ConnectionFailed : TraceSourceException("The server could not be reached.")

    /** Your server did not give a usable token. [cause] is what your own code threw. */
    public class TokenUnavailable(cause: Throwable? = null) :
        TraceSourceException("Your server did not give a token.", cause)

    /** Your server gave a token for a different person or customer. It was not used. */
    public class WrongPerson : TraceSourceException("The token belongs to another person or customer.")

    /** Your server gave a test token to a live app, or the other way round. It was not used. */
    public class WrongMode : TraceSourceException("The token is for the other mode, test or live.")

    /** This session has been signed out. */
    public class SignedOut : TraceSourceException("This session is signed out.")

    /** The phone could not save or remove its offline copy. */
    public class StorageFailed : TraceSourceException("The offline copy could not be changed.")

    /** The answer could not be understood. */
    public class UnexpectedAnswer(public val status: Int, public val requestId: String?) :
        TraceSourceException("Unexpected answer: ${facts(status, null, requestId)}.")

    /** The server said no. Use [code] in your code, and give [requestId] when you ask us for help. */
    public sealed class Refused(
        public val status: Int,
        public val code: String?,
        public val requestId: String?,
        /** Plain English from the server. Show it if you like, but do not log it. */
        public val serverMessage: String?,
    ) : TraceSourceException("Refused: ${facts(status, code, requestId)}.")

    /** 401, also after a new token. */
    public class NotSignedIn(code: String?, requestId: String?, serverMessage: String?) :
        Refused(401, code, requestId, serverMessage)

    /** 403. */
    public class NotAllowed(code: String?, requestId: String?, serverMessage: String?) :
        Refused(403, code, requestId, serverMessage)

    /** 404: it does not exist, or it belongs to someone else. */
    public class NotFound(code: String?, requestId: String?, serverMessage: String?) :
        Refused(404, code, requestId, serverMessage)

    /** 409: it clashes with something that already happened. */
    public class Conflict(code: String?, requestId: String?, serverMessage: String?) :
        Refused(409, code, requestId, serverMessage)

    /** 400, 413 or 422: something in the request is wrong. */
    public class Invalid(
        status: Int,
        code: String?,
        requestId: String?,
        serverMessage: String?,
        public val fields: List<FieldProblem>,
    ) : Refused(status, code, requestId, serverMessage)

    /**
     * 429, 5xx, or a 409 while the first try still runs, after the SDK's own retries. Wait
     * [retryAfter] if the server gave one, and use the same [IdempotencyKey].
     */
    public class Busy(
        status: Int,
        code: String?,
        requestId: String?,
        serverMessage: String?,
        public val retryAfter: Duration?,
    ) : Refused(status, code, requestId, serverMessage)
}

/** One wrong field. */
public class FieldProblem(public val path: String, public val code: String, public val message: String) {
    override fun toString(): String = "$path: $code"
}

private fun facts(status: Int, code: String?, requestId: String?): String =
    listOfNotNull("status $status", code, requestId?.let { "request $it" }).joinToString(", ")
