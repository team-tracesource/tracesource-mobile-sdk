package co.tracesource.sdk.internal

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val fileDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun newHttpClient(): HttpClient = HttpClient(OkHttp) {
    sdkDefaults()
    engine { config { followRedirects(false).followSslRedirects(false) } }
}
