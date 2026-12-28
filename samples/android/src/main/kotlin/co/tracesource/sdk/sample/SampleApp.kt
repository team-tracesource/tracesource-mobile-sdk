package co.tracesource.sdk.sample

import android.content.Context
import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.Person
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import kotlin.time.Instant

/** 10.0.2.2 is this computer, seen from the emulator. On a phone: `adb reverse` and 127.0.0.1. */
private const val MOCK = "http://10.0.2.2:8787"

/** One [TraceSource] for the whole app. */
object SampleApp {
    private var instance: TraceSource? = null

    fun sdk(context: Context): TraceSource = instance ?: TraceSource(
        context,
        TraceSourceConfig("$MOCK/api/v1", DataMode.Test),
        ::fetchToken,
    ).also { instance = it }

    /** In a real app this asks your own server, which knows who is signed in and holds the key. */
    private suspend fun fetchToken(person: Person): EndUserToken = withContext(Dispatchers.IO) {
        val url = URL("$MOCK/partner/token?customerId=${person.customerId}&userId=${person.userId}")
        val answer = JSONObject(url.readText())
        EndUserToken(
            token = answer.getString("token"),
            expiresAt = Instant.parse(answer.getString("expiresAt")),
            customerId = answer.getString("customerId"),
            userId = answer.getString("userId"),
        )
    }
}
