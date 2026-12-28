package co.tracesource.sdk.sample

import android.content.Context
import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.Person
import co.tracesource.sdk.Session
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Instant

/** 10.0.2.2 is this computer, seen from the emulator. On a phone: `adb reverse` and 127.0.0.1. */
private const val MOCK = "http://10.0.2.2:8787"

/** One [TraceSource] for the whole app, and your own sign-in. */
object SampleApp {
    private var instance: TraceSource? = null

    /** What your own server gave each person at sign-in. A real app keeps this safely on the phone. */
    private val logins = ConcurrentHashMap<Person, String>()

    private fun sdk(context: Context): TraceSource = instance ?: TraceSource(
        context,
        TraceSourceConfig("$MOCK/api/v1", DataMode.Test),
        ::fetchToken,
    ).also { instance = it }

    /** Your own sign-in. Your server says who this is. */
    suspend fun signIn(context: Context, name: String): Session {
        val answer = askServer("sign-in", body = JSONObject(mapOf("name" to name)).toString())
        val person = Person(answer.getString("customerId"), answer.getString("userId"))
        logins[person] = answer.getString("session")
        return sdk(context).session(person)
    }

    /** Sends only the sign-in, never an id: your server knows who that is, and holds the key. */
    private suspend fun fetchToken(person: Person): EndUserToken {
        val answer = askServer("token", login = logins.getValue(person))
        return EndUserToken(
            token = answer.getString("token"),
            expiresAt = Instant.parse(answer.getString("expiresAt")),
            mode = DataMode.valueOf(answer.getString("mode").replaceFirstChar(Char::uppercase)),
            customerId = answer.getString("customerId"),
            userId = answer.getString("userId"),
        )
    }

    private suspend fun askServer(path: String, login: String? = null, body: String = ""): JSONObject = withContext(Dispatchers.IO) {
        val call = URL("$MOCK/partner/$path").openConnection() as HttpURLConnection
        call.requestMethod = "POST"
        call.doOutput = true
        login?.let { call.setRequestProperty("Session", it) }
        call.outputStream.use { it.write(body.toByteArray()) }
        JSONObject(call.inputStream.bufferedReader().readText()).getJSONObject("data")
    }
}
