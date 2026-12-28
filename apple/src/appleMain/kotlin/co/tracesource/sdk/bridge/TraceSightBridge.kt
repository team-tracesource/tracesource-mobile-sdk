package co.tracesource.sdk.bridge

import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.Page
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.tracesight.Check
import co.tracesource.sdk.tracesight.CheckDelivery
import co.tracesource.sdk.tracesight.CheckSummary
import co.tracesource.sdk.tracesight.Decision
import co.tracesource.sdk.tracesight.PhotoStatus
import co.tracesource.sdk.tracesight.Prepared
import co.tracesource.sdk.tracesight.ReadyPhoto
import co.tracesource.sdk.tracesight.SentPhotos
import co.tracesource.sdk.tracesight.SightCamera
import co.tracesource.sdk.tracesight.flow.CameraOpening
import co.tracesource.sdk.tracesight.flow.CameraSource
import co.tracesource.sdk.tracesight.flow.CheckFlow
import co.tracesource.sdk.tracesight.flow.CheckState
import co.tracesource.sdk.tracesight.flow.Holding
import co.tracesource.sdk.tracesight.picture.Outline
import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.Pixels
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.picture.bytesOf
import co.tracesource.sdk.tracesight.picture.dataOf
import co.tracesource.sdk.tracesight.tracesight
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData

/** TraceSightClient for Swift: the same calls, with plain values in and a BridgeResult out. */
public class TraceSightBridge(session: SessionBridge) {
    private val client = session.session.tracesight

    public fun camera(productId: String, done: (BridgeResult<SightCamera>) -> Unit): BridgeTask =
        answer(done) { client.camera(productId) }

    public fun outline(camera: SightCamera, done: (BridgeResult<Outline>) -> Unit): BridgeTask =
        answer(done) { client.outline(camera) }

    public fun prepare(photo: NSData, camera: SightCamera, done: (BridgeResult<Prepared>) -> Unit): BridgeTask =
        answer(done) { client.prepare(RawPhoto(bytesOf(photo)), camera) }

    public fun check(
        productId: String, photo: ReadyPhoto, itemId: String?, replaces: String?, done: (BridgeResult<CheckDelivery>) -> Unit,
    ): BridgeTask = answer(done) { client.check(productId, photo, itemId, replaces) }

    public fun sendWaiting(done: (BridgeResult<SentPhotos>) -> Unit): BridgeTask = answer(done) { client.sendWaiting() }

    public fun deleteExpired(done: (BridgeResult<Any>) -> Unit): BridgeTask = answer(done) {
        client.deleteExpired()
        null
    }

    public fun dismissExpired(done: (BridgeResult<Any>) -> Unit): BridgeTask = answer(done) {
        client.dismissExpired()
        null
    }

    public fun read(productId: String, checkId: String, done: (BridgeResult<Check>) -> Unit): BridgeTask =
        answer(done) { client.read(productId, checkId) }

    public fun waitingForPerson(productId: String, cursor: String?, done: (BridgeResult<Page<CheckSummary>>) -> Unit): BridgeTask =
        answer(done) { client.waitingForPerson(productId, cursor) }

    public fun photoOf(check: Check, done: (BridgeResult<NSData>) -> Unit): BridgeTask =
        answer(done) { client.photoOf(check)?.let(::dataOf) }

    public fun decide(
        productId: String, checkId: String, decision: Decision, note: String?, key: String, done: (BridgeResult<Check>) -> Unit,
    ): BridgeTask = answer(done) { client.decide(productId, checkId, decision, note, IdempotencyKey(key)) }

    public fun watchPhotoStatus(each: (PhotoStatus) -> Unit): BridgeTask = client.photoStatus.watchIn(bridgeScope, each)

    /** Everything in it runs on the main thread, and so must every call to it. */
    public fun checkFlow(camera: BridgeCamera, productId: String, holding: Holding): CheckFlowBridge {
        val scope = newBridgeScope(Dispatchers.Main)
        return CheckFlowBridge(CheckFlow(client, SwiftCamera(camera), productId, scope, holding), scope)
    }
}

/** CheckFlow for Swift. [close] it at the end. */
public class CheckFlowBridge internal constructor(private val flow: CheckFlow, private val scope: CoroutineScope) {
    public fun watch(each: (CheckState) -> Unit): BridgeTask = flow.state.watchIn(scope, each)
    public fun setItem(id: String?) { flow.itemId = id }
    public fun start(): Unit = flow.start()
    public fun focusAgain(): Unit = flow.focusAgain()
    public fun take(): Unit = flow.take()
    public fun sendAgain(): Unit = flow.sendAgain()
    public fun next(itemId: String?): Unit = flow.next(itemId)
    public fun checkAgain(): Unit = flow.checkAgain()
    public fun decide(decision: Decision, note: String?): Unit = flow.decide(decision, note)
    public fun show(checkId: String): Unit = flow.show(checkId)

    public fun close() {
        flow.close()
        scope.cancel()
    }
}

/** A camera written in Swift. Each `done` is called once, on any thread. */
public interface BridgeCamera {
    public fun open(done: (CameraOpening) -> Unit)

    /** RGBA in exactly this size, or null. */
    public fun look(size: PhotoSize, done: (NSData?) -> Unit)

    /** A photo that says itself how to turn it, or null. */
    public fun take(done: (NSData?) -> Unit)
    public fun lock(done: (Boolean) -> Unit)
    public fun unlock(done: () -> Unit)
    public fun close()
}

private class SwiftCamera(private val camera: BridgeCamera) : CameraSource {
    override suspend fun open(): CameraOpening = wait { camera.open(it) }

    // A frame of the wrong size is a mistake in someone's camera. It is skipped, not a crash.
    override suspend fun look(size: PhotoSize): Pixels? = wait { camera.look(size, it) }
        ?.takeIf { it.length.toLong() == size.width * size.height * 4L }?.let { Pixels(bytesOf(it), size.width, size.height) }

    override suspend fun take(): RawPhoto? = wait { camera.take(it) }?.let { RawPhoto(bytesOf(it)) }
    override suspend fun lock(): Boolean = wait { camera.lock(it) }
    override suspend fun unlock(): Unit = wait { done -> camera.unlock { done(Unit) } }
    override fun close(): Unit = camera.close()

    private suspend fun <T> wait(ask: ((T) -> Unit) -> Unit): T = suspendCancellableCoroutine { waiting ->
        ask { if (waiting.isActive) waiting.resume(it) }
    }
}

/** Why one photo of [SentPhotos] was refused, or why one waits. */
public fun errorOf(failure: TraceSourceException): BridgeError = failure.toBridge()
