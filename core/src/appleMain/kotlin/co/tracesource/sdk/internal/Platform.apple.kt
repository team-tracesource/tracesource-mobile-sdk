package co.tracesource.sdk.internal

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData

internal actual val PLATFORM_NAME: String = "apple"
internal actual val fileDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun newHttpClient(): HttpClient = HttpClient(Darwin) {
    sdkDefaults()
    engine {
        configureSession {
            // iOS would otherwise keep answers on disk, where signing out does not reach them.
            URLCache = null
            requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
            HTTPCookieStorage = null
            HTTPShouldSetCookies = false
        }
    }
}
