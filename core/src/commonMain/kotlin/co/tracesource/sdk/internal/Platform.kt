package co.tracesource.sdk.internal

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineDispatcher

internal const val SDK_VERSION = "0.1.0"
internal expect val PLATFORM_NAME: String
internal expect val fileDispatcher: CoroutineDispatcher

/** The platform's own network stack, with no cache and no cookies. */
internal expect fun newHttpClient(): HttpClient

internal fun HttpClientConfig<*>.sdkDefaults() {
    expectSuccess = false
    followRedirects = false // a redirect must not carry the token to another address
    install(HttpTimeout) {
        connectTimeoutMillis = 10_000
        requestTimeoutMillis = 30_000
        socketTimeoutMillis = 30_000
    }
}
