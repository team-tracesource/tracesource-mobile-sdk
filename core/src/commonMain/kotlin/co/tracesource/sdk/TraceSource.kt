package co.tracesource.sdk

import co.tracesource.sdk.internal.ApiClient
import co.tracesource.sdk.internal.SessionStore
import co.tracesource.sdk.internal.TokenSource
import co.tracesource.sdk.internal.newHttpClient
import io.ktor.client.HttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Clock

/**
 * The start of the SDK. Make one per app and keep it.
 *
 * On Android use `TraceSource(context, config, tokenProvider)`.
 */
public class TraceSource @InternalTraceSourceApi constructor(
    private val config: TraceSourceConfig,
    private val tokenProvider: TokenProvider,
    private val storage: StorageFolder,
    private val clock: Clock,
    private val http: HttpClient,
) {
    /** @param storage a private folder of your app that is not backed up. */
    public constructor(config: TraceSourceConfig, storage: StorageFolder, tokenProvider: TokenProvider) :
        this(config, tokenProvider, storage, Clock.System, newHttpClient())

    private val sessions = MutableStateFlow<Map<Person, Session>>(emptyMap())

    /**
     * Opens the session for someone your app has already signed in. It makes no call, so it works
     * offline. Asking again for the same person gives the same session.
     */
    public fun session(person: Person): Session {
        sessions.update { if (person in it) it else it + (person to newSession(person)) }
        return sessions.value[person] ?: session(person)
    }

    private fun newSession(person: Person): Session {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tokens = TokenSource(person, config.mode, tokenProvider, scope, clock)
        return Session(
            person = person,
            clock = clock,
            store = storage.storeFor(config, person),
            api = ApiClient(config.baseUrl, http, tokens, clock),
            scope = scope,
            onSignedOut = { ended -> sessions.update { all -> all.filterValues { it !== ended } } },
        )
    }
}

/** Everything for one person at one customer. */
public class Session internal constructor(
    public val person: Person,
    @property:InternalTraceSourceApi public val clock: Clock,
    @property:InternalTraceSourceApi public val store: SessionStore,
    @property:InternalTraceSourceApi public val api: ApiClient,
    /** Ends when the person signs out. */
    @property:InternalTraceSourceApi public val scope: CoroutineScope,
    private val onSignedOut: (Session) -> Unit,
) {
    private val parts = MutableStateFlow<Map<String, Any>>(emptyMap())
    private val signedOut = CompletableDeferred<Unit>()

    /** Different for each sign-in, so a screen can tell that it is for someone else now. It names nobody. */
    @InternalTraceSourceApi
    public val id: String = IdempotencyKey.random().value

    /** Returns when the person signs out, so an open screen can let go of what it shows. */
    @InternalTraceSourceApi
    public suspend fun awaitSignOut(): Unit = signedOut.await()

    /**
     * Forgets the token and deletes this person's copy on the phone. Calls still running end with
     * [TraceSourceException.SignedOut].
     *
     * If clock times or photos were not sent yet, it changes nothing and answers [SignOut.Waiting]: the
     * person is **still signed in**. Send them and sign out again, or pass [deleteUnsent] to drop them.
     */
    public suspend fun signOut(deleteUnsent: Boolean = false): SignOut {
        try {
            return store.close(deleteUnsent) ?: SignOut.Done
        } finally {
            if (store.isClosed) end() // also when a file could not be deleted
        }
    }

    private fun end() {
        api.close()
        scope.cancel()
        onSignedOut(this)
        signedOut.complete(Unit)
    }

    /** One instance of each product per session, so two screens share one clock-in queue. */
    @InternalTraceSourceApi
    @Suppress("UNCHECKED_CAST")
    public fun <T : Any> part(name: String, create: (Session) -> T): T {
        parts.update { if (name in it) it else it + (name to create(this)) }
        return parts.value.getValue(name) as T
    }
}
