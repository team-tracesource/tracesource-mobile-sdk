package co.tracesource.sdk.help.internal

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

internal actual fun newHelpHttpClient(): HttpClient = HttpClient(OkHttp) {
    helpHttpDefaults()
    engine { config { followRedirects(false).followSslRedirects(false) } }
}
