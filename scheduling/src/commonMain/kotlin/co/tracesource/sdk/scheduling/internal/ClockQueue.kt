package co.tracesource.sdk.scheduling.internal

import co.tracesource.sdk.FieldProblem
import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.internal.ApiClient
import co.tracesource.sdk.internal.ApiMethod
import co.tracesource.sdk.internal.ApiRequest
import co.tracesource.sdk.internal.SessionStore
import co.tracesource.sdk.internal.Unsent
import co.tracesource.sdk.internal.UnsentFile
import co.tracesource.sdk.scheduling.ClockDelivery
import co.tracesource.sdk.scheduling.ClockDirection
import co.tracesource.sdk.scheduling.ClockStatus
import co.tracesource.sdk.scheduling.UnsentClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

@Serializable
internal data class SavedClock(
    val key: String,
    val direction: ClockDirection,
    val at: Instant,
    val shiftId: String? = null,
    val refusal: Refusal? = null,
) {
    @Serializable
    data class Refusal(
        val status: Int,
        val code: String? = null,
        val requestId: String? = null,
        val fields: List<Field> = emptyList(),
    ) {
        constructor(refused: TraceSourceException.Refused) : this(
            refused.status, refused.code, refused.requestId,
            (refused as? TraceSourceException.Invalid)?.fields.orEmpty().map { Field(it.path, it.code) },
        )

        fun toException(): TraceSourceException.Refused = when (status) {
            404 -> TraceSourceException.NotFound(code, requestId, null)
            409 -> TraceSourceException.Conflict(code, requestId, null)
            else -> TraceSourceException.Invalid(status, code, requestId, null, fields.map { FieldProblem(it.path, it.code, "") })
        }
    }

    @Serializable
    data class Field(val path: String, val code: String)

    fun toUnsent() = UnsentClock(key, direction, at, shiftId, refusal?.toException()?.exactCode)
}

/** The open time entry the server last told us about, plus every tap it has not seen. */
@Serializable
internal data class SavedClocks(
    val open: WireTimeEntry? = null,
    val taps: List<SavedClock> = emptyList(),
) {
    /** For signing out, which must not lose a tap. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val unsent: Unsent = Unsent(waiting = taps.count { it.refusal == null }, refused = taps.count { it.refusal != null })

    fun toStatus(): ClockStatus {
        var since = open?.clockedInAt
        var shiftId = open?.shiftId
        taps.filter { it.refusal == null }.forEach { tap ->
            val isIn = tap.direction == ClockDirection.In
            since = if (isIn) tap.at else null
            shiftId = if (isIn) tap.shiftId else null
        }
        return ClockStatus(since, shiftId, taps.map { it.toUnsent() })
    }
}

/**
 * Taps are written down before they are sent, and sent one by one, oldest first. Each keeps its
 * key until the server has answered, so a lost answer never becomes a second clock-in.
 */
internal class ClockQueue(private val store: SessionStore, private val api: ApiClient) {
    private val sending = Mutex()
    private val latest = MutableStateFlow<ClockStatus?>(null)

    val status: Flow<ClockStatus> = flow {
        try {
            read()
        } catch (_: TraceSourceException.SignedOut) {
            publish(null) // a screen that is still open must not crash after signing out
        }
        emitAll(latest.filterNotNull())
    }

    suspend fun read(): ClockStatus = publish(store.read(NAME, SavedClocks.serializer()))

    /** @throws TraceSourceException when the server refused this very tap. */
    suspend fun add(tap: SavedClock): ClockDelivery {
        change { it.copy(taps = it.taps + tap) }
        return sending.withLock {
            try {
                drain()
            } catch (ended: TraceSourceException.SignedOut) {
                throw ended
            } catch (failed: TraceSourceException.StorageFailed) {
                throw failed
            } catch (_: TraceSourceException) {
                // Still on the phone; the next sendWaiting() tries again.
            }
            val left = saved().taps.firstOrNull { it.key == tap.key } ?: return ClockDelivery.Sent
            val refusal = left.refusal ?: return ClockDelivery.Waiting
            dismiss(tap.key) // the caller hears it now, so it is not reported twice
            throw refusal.toException()
        }
    }

    /** Sends what waits. Throws the reason if something still waits afterwards. */
    suspend fun sendWaiting() = sending.withLock { drain() }

    /** Sends what waits, then lets [read] fetch the truth, with no tap in between. */
    suspend fun refresh(read: suspend () -> WireTimeEntry?): ClockStatus = sending.withLock {
        drain()
        val open = read()
        change { it.copy(open = open) }
    }

    suspend fun dismiss(key: String) {
        change { all -> all.copy(taps = all.taps.filterNot { it.key == key && it.refusal != null }) }
    }

    private suspend fun drain() {
        while (true) {
            val tap = saved().taps.firstOrNull { it.refusal == null } ?: return
            try {
                val entry = api.call(tap.toRequest(), WireTimeEntry.serializer())
                change { all ->
                    all.copy(
                        open = entry.takeIf { it.isAtWork },
                        taps = all.taps.filterNot { it.key == tap.key },
                    )
                }
            } catch (refused: TraceSourceException.Refused) {
                if (!refused.isFinal()) throw refused
                val refusal = SavedClock.Refusal(refused)
                change { all ->
                    all.copy(taps = all.taps.map { if (it.key == tap.key) it.copy(refusal = refusal) else it })
                }
            }
        }
    }

    /** Sending the same tap again would get the same answer. */
    private fun TraceSourceException.Refused.isFinal() = this is TraceSourceException.Conflict ||
        this is TraceSourceException.Invalid || this is TraceSourceException.NotFound

    private fun SavedClock.toRequest() = ApiRequest(
        method = ApiMethod.POST,
        path = listOf("scheduling", "me", if (direction == ClockDirection.In) "clock-in" else "clock-out"),
        body = buildJsonObject {
            put("at", at.toString())
            if (direction == ClockDirection.In && shiftId != null) put("shiftId", shiftId)
        },
        key = IdempotencyKey(key),
        retryConnection = false,
    )

    private suspend fun saved() = store.read(NAME, SavedClocks.serializer()) ?: SavedClocks()

    private suspend fun change(edit: (SavedClocks) -> SavedClocks): ClockStatus =
        publish(store.update(NAME, SavedClocks.serializer()) { edit(it ?: SavedClocks()) })

    private fun publish(saved: SavedClocks?): ClockStatus =
        (saved ?: SavedClocks()).toStatus().also { latest.value = it }

    private companion object {
        val NAME = UnsentFile.Clock.title
    }
}

/** The most exact word the server gave: a field's own code says more than `VALIDATION_FAILED`. */
internal val TraceSourceException.Refused.exactCode: String
    get() = (this as? TraceSourceException.Invalid)?.fields?.firstOrNull()?.code ?: code ?: status.toString()
