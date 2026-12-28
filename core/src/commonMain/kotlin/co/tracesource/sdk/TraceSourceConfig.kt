package co.tracesource.sdk

import io.ktor.http.URLProtocol
import io.ktor.http.Url

/** Test and live data never mix, so each has its own offline copy too. */
public enum class DataMode { Test, Live }

/**
 * Where the API is.
 *
 * @param baseUrl for example `https://api.example.com/api/v1`. Plain `http` is refused, except for
 * a mock server on this computer: a token must not cross a network unprotected.
 * @param mode must match the server key that issues the tokens.
 */
public class TraceSourceConfig(baseUrl: String, public val mode: DataMode) {
    public val baseUrl: String = baseUrl.trimEnd('/')

    init {
        val url = runCatching { Url(this.baseUrl) }.getOrNull()
        require(url != null && this.baseUrl.contains("://") && url.host.isNotEmpty()) {
            "baseUrl must be a full address."
        }
        require(url.protocol == URLProtocol.HTTPS || (url.protocol == URLProtocol.HTTP && url.host in LOCAL_HOSTS)) {
            "baseUrl must use https."
        }
        require(url.user == null && url.encodedQuery.isEmpty() && url.fragment.isEmpty()) {
            "baseUrl must not hold a user, a query or a fragment."
        }
    }

    private companion object {
        // 10.0.2.2 is the Android emulator's name for the computer it runs on.
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")
    }
}

/** One person at one of your customers, with your own ids. */
public class Person(public val customerId: String, public val userId: String) {
    init {
        require(ID.matches(customerId)) { "customerId has 1 to 100 letters, digits, '.', '_', ':' or '-'." }
        require(ID.matches(userId)) { "userId has 1 to 100 letters, digits, '.', '_', ':' or '-'." }
    }

    override fun equals(other: Any?): Boolean =
        other is Person && other.customerId == customerId && other.userId == userId

    override fun hashCode(): Int = 31 * customerId.hashCode() + userId.hashCode()

    /** Never prints the ids: they are personal data. */
    override fun toString(): String = "Person(hidden)"

    private companion object {
        val ID = Regex("[A-Za-z0-9._:-]{1,100}")
    }
}
