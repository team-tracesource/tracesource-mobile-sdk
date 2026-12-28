package co.tracesource.sdk.tracesight

import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.Page
import co.tracesource.sdk.Session
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.internal.ApiMethod
import co.tracesource.sdk.internal.ApiRequest
import co.tracesource.sdk.tracesight.internal.PhotoQueue
import co.tracesource.sdk.tracesight.internal.WireCamera
import co.tracesource.sdk.tracesight.internal.WireCheck
import co.tracesource.sdk.tracesight.internal.WireCheckPage
import co.tracesource.sdk.tracesight.internal.checksPath
import co.tracesource.sdk.tracesight.internal.productPath
import co.tracesource.sdk.tracesight.internal.word
import co.tracesource.sdk.tracesight.picture.Hint
import co.tracesource.sdk.tracesight.picture.Outline
import co.tracesource.sdk.tracesight.picture.Pixels
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.picture.RetakeReason
import co.tracesource.sdk.tracesight.picture.cameraHint
import co.tracesource.sdk.tracesight.picture.lightAndFraming
import co.tracesource.sdk.tracesight.picture.outlineOf
import co.tracesource.sdk.tracesight.picture.readUpright
import co.tracesource.sdk.tracesight.picture.retakeReason
import co.tracesource.sdk.tracesight.picture.withoutMetadata
import co.tracesource.sdk.tracesight.picture.writeJpeg
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * TraceSight for the person in this session. Read it when your app opens, also if no camera is shown: from then on,
 * photos that wait too long are deleted.
 */
public val Session.tracesight: TraceSightClient
    get() = part("tracesight") { TraceSightClient(it) }

/** A photo that is ready to send: upright, the right size, measured, and without place or phone details. */
public class ReadyPhoto internal constructor(public val jpeg: ByteArray)

public sealed interface Prepared {
    public class Ready internal constructor(public val photo: ReadyPhoto) : Prepared
    public class Retake internal constructor(public val reason: RetakeReason) : Prepared
}

/**
 * Compares a photo with a photo of a good item, at the regions that were set up. It says nothing about the rest.
 *
 * Every call throws [TraceSourceException] when it fails, and nothing else.
 */
public class TraceSightClient internal constructor(private val session: Session, private val work: CoroutineDispatcher = Dispatchers.Default) {
    private val api = session.api
    private val queue = PhotoQueue(session.store, api, session.clock)

    init {
        session.scope.launch {
            try {
                queue.keepClean()
            } catch (_: TraceSourceException) {
                // Signed out: nothing is left to clean.
            }
        }
    }

    internal suspend fun awaitSignOut() = session.awaitSignOut()

    /** Photos that wait on this phone, and photos that were deleted because they waited too long. */
    public val photoStatus: Flow<PhotoStatus> get() = queue.status

    // The camera

    /** The size and the limits. Read them each time the camera opens. */
    public suspend fun camera(productId: String): SightCamera =
        api.call(ApiRequest(ApiMethod.GET, productPath(productId) + "camera"), WireCamera.serializer()).read(productId)

    /** The good photo as faint lines, or null when it cannot be read now. */
    public suspend fun outline(camera: SightCamera): Outline? {
        val bytes = photoAt(camera.goodPhotoUrl) { camera(camera.productId).goodPhotoUrl } ?: return null
        return withContext(work) { readUpright(RawPhoto(bytes), camera.photoSize.scaledTo(OUTLINE_WIDTH))?.let(::outlineOf) }
    }

    /** One thing to change now, or null. For your own camera screen; `CheckFlow` already does this. */
    public fun hint(frame: Pixels, camera: SightCamera): Hint? = cameraHint(lightAndFraming(frame, camera.limits), camera.limits)

    /** Turns, cuts, scales and measures a photo. The server measures again and has the last word. */
    public suspend fun prepare(photo: RawPhoto, camera: SightCamera): Prepared = withContext(work) {
        val pixels = readUpright(photo, camera.photoSize) ?: return@withContext Prepared.Retake(RetakeReason.Unreadable)
        retakeReason(pixels, camera.limits)?.let { return@withContext Prepared.Retake(it) }
        val jpeg = QUALITIES.firstNotNullOfOrNull { quality -> withoutMetadata(writeJpeg(pixels, quality))?.takeIf { it.size <= MOST_BYTES } }
        if (jpeg == null) Prepared.Retake(RetakeReason.Unreadable) else Prepared.Ready(ReadyPhoto(jpeg))
    }

    // Checks

    /**
     * Saves the photo on this phone, sends it and waits for the result. When it does not get through, it stays on the
     * phone for [sendWaiting]. It never makes a second check.
     *
     * @param itemId your id for the item, such as a serial number. Never a person. At most 100 letters (A to Z), digits and `. _ : -`; the server refuses others.
     * @param replaces the check this one replaces, after a repair or a retake.
     */
    public suspend fun check(productId: String, photo: ReadyPhoto, itemId: String? = null, replaces: String? = null): CheckDelivery =
        finish(keep(productId, photo, itemId, replaces))

    internal suspend fun keep(productId: String, photo: ReadyPhoto, itemId: String? = null, replaces: String? = null): String =
        queue.keep(photo.jpeg, productId, itemId, replaces)

    /** [onAccepted] is called, on any thread, when the server has the photo. */
    internal suspend fun finish(id: String, onAccepted: () -> Unit = {}): CheckDelivery = queue.finish(id, onAccepted)

    /**
     * Sends what waits, oldest first. Call it when your app opens and when the network is back; nothing is sent in the
     * background. It stops when nothing gets through, and keeps the rest.
     */
    public suspend fun sendWaiting(): SentPhotos {
        queue.deleteExpired()
        val checks = mutableListOf<Check>()
        val refused = mutableListOf<RefusedPhoto>()
        for (photo in queue.all()) {
            val delivery = try {
                finish(photo.id)
            } catch (signedOut: TraceSourceException.SignedOut) {
                throw signedOut
            } catch (failure: TraceSourceException) {
                refused += RefusedPhoto(photo.productId, photo.itemId, failure)
                continue
            }
            if (delivery is CheckDelivery.Done) checks += delivery.check
            if (delivery is CheckDelivery.Waiting && delivery.reason.stopsAll()) break
        }
        return SentPhotos(checks, refused)
    }

    private fun TraceSourceException.stopsAll() = this is TraceSourceException.ConnectionFailed || this is TraceSourceException.Busy ||
        this is TraceSourceException.TokenUnavailable || this is TraceSourceException.NotSignedIn || this is TraceSourceException.WrongPerson ||
        this is TraceSourceException.WrongMode

    /**
     * Deletes photos taken [DAYS_KEPT] days ago or more. The SDK does this itself when the session opens and every hour.
     * A closed app cannot, so then it happens when the app opens.
     */
    public suspend fun deleteExpired(): Unit = queue.deleteExpired()

    /** The person knows, so [PhotoStatus.expired] starts again at 0. */
    public suspend fun dismissExpired(): Unit = queue.dismissExpired()

    public suspend fun read(productId: String, checkId: String): Check = queue.check(productId, checkId).read()

    // Decisions

    /** Checks that need a person. The token needs `tracesight:review`. */
    public suspend fun waitingForPerson(productId: String, cursor: String? = null): Page<CheckSummary> = api.call(
        ApiRequest(ApiMethod.GET, checksPath(productId), query = mapOf("waiting" to "true", "cursor" to cursor)),
        WireCheckPage.serializer(),
    ).read()

    /** The photo of a check, or null once it is deleted. Do not save it. */
    public suspend fun photoOf(check: Check): ByteArray? = photoAt(check.photoUrl) { read(check.summary.productId, check.id).photoUrl }

    /**
     * Saves what a person decided, for the whole item. A check takes one decision: if someone else was first, you get a
     * `Conflict` with the code `CHECK_ALREADY_DECIDED`. To try again after a lost connection, use the same [key].
     */
    public suspend fun decide(
        productId: String, checkId: String, decision: Decision, note: String? = null, key: IdempotencyKey = IdempotencyKey.random(),
    ): Check = api.call(
        ApiRequest(
            ApiMethod.POST, checksPath(productId) + listOf(checkId, "decision"), key = key,
            // Who decided is left out: the token already names the person.
            body = buildJsonObject { put("decision", decision.word); note?.let { put("note", it.take(MOST_NOTE)) } },
        ),
        WireCheck.serializer(),
    ).read()

    /** A link works for a short time only, so an old one is asked for again, once. */
    private suspend fun photoAt(url: String?, newUrl: suspend () -> String?): ByteArray? = try {
        url?.let { file(it) ?: newUrl()?.let { again -> file(again) } }
    } catch (_: TraceSourceException) {
        null
    }

    private suspend fun file(url: String) = api.file(url).takeIf { it.status in 200..299 }?.bytes

    public companion object {
        /** How long an unsent photo may stay on the phone. */
        public const val DAYS_KEPT: Int = 7

        private const val OUTLINE_WIDTH = 480
        private const val MOST_BYTES = 10 * 1024 * 1024
        private const val MOST_NOTE = 200

        /** The first is what Beaver uses. The others are only for a photo over 10 MB. */
        private val QUALITIES = listOf(92, 80, 60)
    }
}
