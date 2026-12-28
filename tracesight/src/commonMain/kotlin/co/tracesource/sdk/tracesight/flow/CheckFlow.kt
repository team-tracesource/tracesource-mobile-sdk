package co.tracesource.sdk.tracesight.flow

import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.tracesight.Check
import co.tracesource.sdk.tracesight.CheckDelivery
import co.tracesource.sdk.tracesight.Decision
import co.tracesource.sdk.tracesight.PhotoStatus
import co.tracesource.sdk.tracesight.Prepared
import co.tracesource.sdk.tracesight.ReadyPhoto
import co.tracesource.sdk.tracesight.TraceSightClient
import co.tracesource.sdk.tracesight.picture.LiveHints
import co.tracesource.sdk.tracesight.picture.RetakeReason
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

public enum class Holding {
    /** A stand or frame. Focus and exposure lock once and stay locked between items, until [CheckFlow.focusAgain]. */
    Fixed,

    /**
     * **Experimental.** The engine finds each landmark only within about 24 pixels, so a photo from the hand can look
     * right and still need a retake. It says "hold still", and locks focus and exposure only while the picture is right.
     */
    HandHeld,
}

/**
 * Takes one item after another from camera to result. It lives as long as [scope], which must run on the main thread.
 * Call everything from there too, and [close] at the end.
 */
public class CheckFlow internal constructor(
    private val client: TraceSightClient,
    private val camera: CameraSource,
    private val productId: String,
    private val scope: CoroutineScope,
    /** A fixed camera is the way to use TraceSight today. */
    public val holding: Holding,
    private val work: CoroutineDispatcher,
) {
    public constructor(
        client: TraceSightClient, camera: CameraSource, productId: String, scope: CoroutineScope, holding: Holding = Holding.Fixed,
    ) : this(client, camera, productId, scope, holding, Dispatchers.Default)

    /** Your id for the item in front of the camera, such as a serial number. Never a person. */
    public var itemId: String? = null

    private val now = MutableStateFlow<CheckState>(CheckState.Opening)
    public val state: StateFlow<CheckState> = now.asStateFlow()

    /** Photos that wait, and photos that were deleted because they waited too long. */
    public val photoStatus: Flow<PhotoStatus> get() = client.photoStatus

    /** The person knows about the deleted photos. */
    public fun dismissExpired() { scope.launch { attempt({ }) { client.dismissExpired() } } }

    /** Reading the limits, then watching. */
    private var opening: Job? = null

    /** The camera is open, with these. */
    private var opened: CheckEvent.Opened? = null
    private var isLocked = false

    /** The check the next photo replaces, after a repair or a retake. */
    private var replaces: String? = null

    /** What [sendAgain] sends. */
    private var kept: String? = null

    /** The same decision keeps its key, so trying again never saves it twice. */
    private val decisionKeys = mutableMapOf<Triple<String, Decision, String?>, IdempotencyKey>()

    /** The photo and its result then go from the screen: the next person must not see them. */
    private val signingOut = scope.launch {
        client.awaitSignOut()
        opened = null
        on(CheckEvent.SignedOut)
        letGo()
    }

    private fun on(event: CheckEvent) { now.value = now.value.after(event) }

    private suspend fun attempt(failed: (SightProblem) -> Unit, block: suspend () -> Unit) = try {
        block()
    } catch (failure: TraceSourceException) {
        failed(failure.toProblem())
    }

    /** Opens the camera. Call it again after the person allowed the camera, or to try again. */
    public fun start() {
        restart()
        opening = scope.launch {
            attempt({ on(CheckEvent.CouldNotStart(it)) }) {
                val limits = client.camera(productId)
                when (camera.open()) {
                    CameraOpening.Open -> {
                        on(CheckEvent.Opened(limits, outline = null).also { opened = it })
                        // The camera never waits for the outline.
                        launch { client.outline(limits)?.let { opened = CheckEvent.Opened(limits, it); on(CheckEvent.Outlined(it)) } }
                        watch()
                    }
                    CameraOpening.NoPermission -> on(CheckEvent.CameraRefused(needsPermission = true))
                    CameraOpening.NoCamera -> on(CheckEvent.CameraRefused(needsPermission = false))
                }
            }
        }
    }

    private fun restart() {
        opening?.cancel()
        opened = null
        isLocked = false
        on(CheckEvent.Restarted)
    }

    private suspend fun watch() {
        var hints: LiveHints? = null
        while (true) {
            delay(LOOK_EVERY)
            val aiming = now.value as? CheckState.Aiming
            // Each photo starts with fresh hints.
            if (aiming == null) { hints = null; continue }
            val live = hints ?: LiveHints(aiming.camera.limits, holding == Holding.Fixed).also { hints = it }
            val frame = camera.look(aiming.camera.photoSize.scaledTo(LIVE_WIDTH)) ?: continue
            val hint = withContext(work) { live.look(frame) }
            holdStill(live.isReady, hint != null)
            on(CheckEvent.Looked(hint, live.isReady, isLocked))
        }
    }

    private suspend fun holdStill(isReady: Boolean, isWrong: Boolean) {
        if (!isLocked && isReady) isLocked = camera.lock()
        else if (isLocked && isWrong && holding == Holding.HandHeld) unlock()
    }

    private suspend fun unlock() { camera.unlock(); isLocked = false }

    /** Lets the camera focus and measure light again, e.g. after the stand or the lamp moved. */
    public fun focusAgain() { scope.launch { unlock() } }

    /** Takes the photo. A hint never stops it: the person decides, and the photo is measured after. */
    public fun take() {
        val limits = (now.value as? CheckState.Aiming)?.camera ?: return
        on(CheckEvent.Pressed)
        scope.launch {
            val raw = camera.take() ?: return@launch on(CheckEvent.PhotoRefused(RetakeReason.Unreadable))
            when (val prepared = client.prepare(raw, limits)) {
                is Prepared.Retake -> on(CheckEvent.PhotoRefused(prepared.reason))
                is Prepared.Ready -> { on(CheckEvent.PhotoReady(prepared.photo)); send(prepared.photo) }
            }
        }
    }

    private suspend fun send(photo: ReadyPhoto) = attempt({ on(CheckEvent.NoResult(it, canSendAgain = false)) }) {
        kept = client.keep(productId, photo, itemId, replaces)
        replaces = null
        finish(photo)
    }

    private suspend fun finish(photo: ReadyPhoto) = attempt({ on(CheckEvent.NoResult(it, canSendAgain = false)) }) {
        val id = kept ?: return@attempt
        val event = when (val delivery = client.finish(id) { scope.launch { on(CheckEvent.Accepted) } }) {
            is CheckDelivery.Done -> CheckEvent.Answered(delivery.check, photo.jpeg)
            is CheckDelivery.Waiting -> CheckEvent.NoResult(delivery.reason.toProblem(), canSendAgain = true)
            CheckDelivery.StillChecking -> CheckEvent.NoResult(SightProblem.StillChecking, canSendAgain = true)
            CheckDelivery.Expired -> CheckEvent.NoResult(SightProblem.Expired, canSendAgain = false)
            CheckDelivery.Failed -> CheckEvent.NoResult(SightProblem.Other, canSendAgain = false)
        }
        on(event)
    }

    /** Sends the photo that did not get through, with the same keys. */
    public fun sendAgain() {
        val photo = (now.value as? CheckState.NotThrough)?.takeIf { it.canSendAgain }?.photo ?: return
        on(CheckEvent.SentAgain)
        scope.launch { finish(photo) }
    }

    /** Back to the camera for the next item. A photo that did not get through stays, for [TraceSightClient.sendWaiting]. */
    public fun next(itemId: String? = null) {
        if (!now.value.isDone) return
        this.itemId = itemId
        aim(replaces = null)
    }

    /** The same item again, after a retake or a repair. The new check says which one it replaces. */
    public fun checkAgain() {
        if (!now.value.isDone) return
        when (val state = now.value) {
            is CheckState.Retake -> aim(state.check?.id ?: replaces)
            is CheckState.Finished -> aim(state.check.id)
            else -> Unit
        }
    }

    private fun aim(replaces: String?) {
        this.replaces = replaces
        kept = null
        opened?.let { on(CheckEvent.Aimed(it.camera, it.outline)) } ?: start()
    }

    /** Saves what the person decided about the whole item. */
    public fun decide(decision: Decision, note: String? = null) {
        val finished = (now.value as? CheckState.Finished)?.takeIf { it.saving == null } ?: return
        val check = finished.check
        on(CheckEvent.Deciding(decision))
        scope.launch {
            val key = decisionKeys.getOrPut(Triple(check.id, decision, note)) { IdempotencyKey.random() }
            attempt({ on(CheckEvent.NotDecided(it)) }) {
                val decided = try {
                    client.decide(productId, check.id, decision, note, key)
                } catch (conflict: TraceSourceException.Conflict) {
                    // Someone else was first: show what they said.
                    if (conflict.code == "CHECK_ALREADY_DECIDED") client.read(productId, check.id) else throw conflict
                }
                on(CheckEvent.Answered(decided, finished.photo))
            }
        }
    }

    /** Shows a check that waits for a person, from [TraceSightClient.waitingForPerson]. */
    public fun show(checkId: String) {
        restart()
        opening = scope.launch {
            attempt({ on(CheckEvent.CouldNotStart(it)) }) {
                val check = client.read(productId, checkId)
                on(CheckEvent.Answered(check, client.photoOf(check)))
            }
        }
    }

    /** Lets go of the camera. */
    public fun close() {
        signingOut.cancel()
        letGo()
    }

    private fun letGo() {
        opening?.cancel()
        camera.close()
    }

    private companion object {
        /** The same as Beaver's camera. */
        val LOOK_EVERY = 400.milliseconds
        const val LIVE_WIDTH = 240
    }
}
