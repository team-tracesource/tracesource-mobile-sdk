package co.tracesource.sdk.tracesight.internal

import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.internal.ApiClient
import co.tracesource.sdk.internal.ApiMethod
import co.tracesource.sdk.internal.ApiRequest
import co.tracesource.sdk.internal.Reply
import co.tracesource.sdk.internal.SessionStore
import co.tracesource.sdk.internal.Unsent
import co.tracesource.sdk.internal.UnsentFile
import co.tracesource.sdk.tracesight.CheckDelivery
import co.tracesource.sdk.tracesight.CheckStatus
import co.tracesource.sdk.tracesight.PhotoStatus
import co.tracesource.sdk.tracesight.TraceSightClient
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A photo on its way, with its keys, so sending again never makes a second check. */
@Serializable
internal data class SavedPhoto(
    val id: String,
    val takenAt: Instant,
    val productId: String,
    val itemId: String?,
    val replaces: String?,
    val uploadKey: String = newKey(),
    val checkKey: String = newKey(),
    val uploadId: String? = null,
    /** Set when the server has taken it. The photo is gone from the phone by then. */
    val checkId: String? = null,
) {
    val isUnsent get() = checkId == null
}

@Serializable
internal data class SavedPhotos(val photos: List<SavedPhoto> = emptyList(), val expired: Int = 0) {
    /** For signing out, which must not lose a photo. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val unsent: Unsent = Unsent(waiting = photos.count { it.isUnsent })

    fun with(photo: SavedPhoto) = copy(photos = photos.map { if (it.id == photo.id) photo else it })
    fun without(id: String) = copy(photos = photos.filterNot { it.id == id })
    fun toStatus() = PhotoStatus(unsent.waiting, expired)
}

private fun newKey() = IdempotencyKey.random().value

/**
 * Photos are saved before they are sent, and sent one by one, oldest first: ask for an address, send the
 * file, start the check, wait. Any step can be done again.
 */
internal class PhotoQueue(private val store: SessionStore, private val api: ApiClient, private val clock: Clock) {
    /** One at a time, so the camera and "send what waits" never send the same photo twice. */
    private val sending = Mutex()
    private val latest = MutableStateFlow<PhotoStatus?>(null)

    /** How the last photos ended, for a screen that still waits for one that [sendWaiting][TraceSightClient.sendWaiting] sent. */
    private val ended = LinkedHashMap<String, Result<CheckDelivery>>()

    val status: Flow<PhotoStatus> = flow {
        try {
            store.update(NAME, SavedPhotos.serializer(), ::publish) { it }
        } catch (_: TraceSourceException) {
            publish(null) // a screen that is still open must not crash after signing out
        }
        emitAll(latest.filterNotNull())
    }

    suspend fun keep(jpeg: ByteArray, productId: String, itemId: String?, replaces: String?): String {
        val now = clock.now()
        // The file's name says when it was taken, so anyone's clean-up can read it.
        val photo = SavedPhoto("${now.toEpochMilliseconds()}-${newKey()}", now, productId, itemId, replaces)
        // The note first: a photo without one would never be found, nor deleted.
        change {
            if (it.toStatus().waiting >= MOST_WAITING) throw TraceSourceException.StorageFailed()
            it.copy(photos = it.photos + photo)
        }
        try {
            store.saveBytes(fileOf(photo.id), jpeg)
        } catch (full: TraceSourceException.StorageFailed) {
            remove(photo.id)
            throw full
        }
        return photo.id
    }

    suspend fun all(): List<SavedPhoto> = saved().photos

    /** @throws TraceSourceException when the server will never take this photo. */
    suspend fun finish(id: String, onAccepted: () -> Unit): CheckDelivery = try {
        val first = sending.withLock {
            ended[id]?.let { return it.getOrThrow() }
            clean()
            val photo = saved().photos.firstOrNull { it.id == id } ?: return CheckDelivery.Expired
            start(photo)
        }
        onAccepted()
        waitFor(first).also { if (it !is CheckDelivery.StillChecking) end(id, Result.success(it)) }
    } catch (failure: TraceSourceException) {
        when {
            failure is TraceSourceException.SignedOut -> throw failure
            failure.isFinal() -> { end(id, Result.failure(failure)); throw failure }
            else -> CheckDelivery.Waiting(failure)
        }
    }

    /** Deletes what is too old. It waits for a photo that is being sent. */
    suspend fun deleteExpired() = sending.withLock {
        clean()
        // Their note stays, so they are still told if they come back.
        val now = clock.now()
        store.deleteEveryonesFiles { name -> takenAt(name)?.let { isTooOld(it, now) } == true }
    }

    /** For as long as the person is signed in: a camera on a stand can stay open for weeks. */
    suspend fun keepClean() {
        while (true) {
            try {
                deleteExpired()
            } catch (_: TraceSourceException.StorageFailed) {
                // The next round tries again.
            }
            delay(CLEAN_EVERY)
        }
    }

    suspend fun dismissExpired() { change { it.copy(expired = 0) } }

    private suspend fun clean() {
        val now = clock.now()
        val saved = saved()
        val old = saved.photos.filter { it.isUnsent && isTooOld(it.takenAt, now) }.map { it.id }.toSet()
        // A crash can leave the file of a photo that the server already has.
        val files = saved.photos.filter { it.id in old || !it.isUnsent }.map { fileOf(it.id) }
        // The files first: they must go also when the note cannot be saved.
        if (files.isNotEmpty()) store.deleteFiles { name -> files.any(name::startsWith) }
        if (old.isNotEmpty()) change { all -> all.copy(photos = all.photos.filterNot { it.id in old }, expired = all.expired + old.size) }
    }

    private suspend fun end(id: String, result: Result<CheckDelivery>) = sending.withLock {
        ended[id] = result
        if (ended.size > MOST_WAITING) ended.remove(ended.keys.first())
        remove(id)
    }

    private suspend fun remove(id: String) {
        store.deleteFiles { it.startsWith(fileOf(id)) }
        change { it.without(id) }
    }

    private suspend fun start(photo: SavedPhoto): Reply<WireCheck> {
        photo.checkId?.let { return look(photo.productId, it) }
        val sent = if (photo.uploadId != null) photo else uploaded(photo)
        return try {
            send(sent)
        } catch (failure: TraceSourceException.Invalid) {
            // Only this answer says that no check was made. After any other, a new key could make a second one.
            if (!failure.isUploadGone()) throw failure
            send(uploaded(renewed(sent)))
        }
    }

    private suspend fun uploaded(photo: SavedPhoto): SavedPhoto {
        val (from, uploadId) = try {
            photo to upload(photo)
        } catch (failure: TraceSourceException) {
            // The address ran out. No check was asked for yet, so new keys are safe.
            if (!failure.isUploadGone() && !failure.isAddressRefused()) throw failure
            renewed(photo).let { it to upload(it) }
        }
        return from.copy(uploadId = uploadId).also { save(it) }
    }

    private suspend fun renewed(photo: SavedPhoto) =
        photo.copy(uploadId = null, uploadKey = newKey(), checkKey = newKey()).also { save(it) }

    private suspend fun send(sent: SavedPhoto): Reply<WireCheck> {
        val check = api.reply(
            ApiRequest(
                ApiMethod.POST, checksPath(sent.productId), key = IdempotencyKey(sent.checkKey),
                body = buildJsonObject {
                    put("photo", sent.uploadId)
                    sent.itemId?.let { put("itemId", it) }
                    sent.replaces?.let { put("replaces", it) }
                },
            ),
            WireCheck.serializer(),
        )
        // The server has the photo now, so ours goes. The note stays until the result is read.
        save(sent.copy(checkId = check.data.checkId))
        store.deleteFiles { it.startsWith(fileOf(sent.id)) }
        return check
    }

    private suspend fun upload(photo: SavedPhoto): String {
        val jpeg = store.readBytes(fileOf(photo.id)) ?: throw TraceSourceException.Invalid(0, "PHOTO_NOT_ON_PHONE", null, null, emptyList())
        val address = api.call(
            ApiRequest(
                ApiMethod.POST, listOf("tracesight", "uploads"), key = IdempotencyKey(photo.uploadKey),
                body = buildJsonObject { put("contentType", "image/jpeg"); put("sizeBytes", jpeg.size) },
            ),
            WireUpload.serializer(),
        )
        when (val status = api.file(address.url, address.headers, jpeg).status) {
            in 200..299 -> return address.uploadId
            408, 429, in 500..599 -> throw TraceSourceException.Busy(status, null, null, null, null)
            else -> throw TraceSourceException.UnexpectedAnswer(status, null)
        }
    }

    /** Looks again as often as the server asks. */
    private suspend fun waitFor(first: Reply<WireCheck>): CheckDelivery {
        var last = first
        var wait = first.retryAfter ?: LOOK_AGAIN
        var waited = Duration.ZERO
        while (true) {
            val now = last.data.read()
            when (now.summary.status) {
                CheckStatus.Completed -> return if (now.result == null) CheckDelivery.Failed else CheckDelivery.Done(now)
                CheckStatus.Failed -> return CheckDelivery.Failed
                CheckStatus.Running -> {
                    val pause = maxOf(wait, SHORTEST_WAIT)
                    waited += pause
                    if (waited > LONGEST_WAIT) return CheckDelivery.StillChecking
                    delay(pause)
                }
            }
            try {
                last = look(last.data.productId, last.data.checkId)
                wait = last.retryAfter ?: wait
            } catch (busy: TraceSourceException.Busy) {
                wait = busy.retryAfter ?: wait
            }
        }
    }

    suspend fun check(productId: String, checkId: String): WireCheck = look(productId, checkId).data

    private suspend fun look(productId: String, checkId: String): Reply<WireCheck> =
        api.reply(ApiRequest(ApiMethod.GET, checksPath(productId) + checkId), WireCheck.serializer())

    /** Sending the same photo again would get the same answer. */
    private fun TraceSourceException.isFinal() = this is TraceSourceException.Conflict ||
        this is TraceSourceException.Invalid || this is TraceSourceException.NotFound

    private fun TraceSourceException.isUploadGone() =
        this is TraceSourceException.Invalid && (code == UPLOAD_GONE || fields.any { it.code == UPLOAD_GONE })

    private fun TraceSourceException.isAddressRefused() = this is TraceSourceException.UnexpectedAnswer && status in 400..499

    private suspend fun saved() = store.read(NAME, SavedPhotos.serializer()) ?: SavedPhotos()
    private suspend fun save(photo: SavedPhoto) = change { it.with(photo) }

    private suspend fun change(edit: (SavedPhotos) -> SavedPhotos) {
        store.update(NAME, SavedPhotos.serializer(), ::publish) { edit(it ?: SavedPhotos()) }
    }

    private fun publish(saved: SavedPhotos?) { latest.value = (saved ?: SavedPhotos()).toStatus() }

    private companion object {
        val NAME = UnsentFile.Photos.title
        const val PHOTO = "photo-"
        const val MOST_WAITING = 50
        const val UPLOAD_GONE = "UPLOAD_NOT_FOUND" // too old, or already used for a check
        val LOOK_AGAIN = 2.seconds
        val SHORTEST_WAIT = 1.seconds
        val LONGEST_WAIT = 60.seconds
        val CLEAN_EVERY = 1.hours

        val FILE = Regex("$PHOTO(\\d{1,15})-.+\\.jpg.*") // also one that a crash left half written

        fun fileOf(id: String) = "$PHOTO$id.jpg"
        fun takenAt(file: String) = FILE.matchEntire(file)?.let { Instant.fromEpochMilliseconds(it.groupValues[1].toLong()) }
        fun isTooOld(takenAt: Instant, now: Instant) = now - takenAt >= TraceSightClient.DAYS_KEPT.days
    }
}

internal fun productPath(productId: String) = listOf("tracesight", "products", productId)
internal fun checksPath(productId: String) = productPath(productId) + "checks"
