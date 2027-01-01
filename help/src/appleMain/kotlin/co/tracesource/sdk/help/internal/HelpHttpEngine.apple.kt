package co.tracesource.sdk.help.internal

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData

internal actual fun newHelpHttpClient(): HttpClient = HttpClient(Darwin) {
    helpHttpDefaults()
    engine {
        configureSession {
            URLCache = null
            requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
            HTTPCookieStorage = null
            HTTPShouldSetCookies = false
        }
    }
}
