package co.tracesource.sdk.tracesight

import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.tracesight.flow.CameraOpening
import co.tracesource.sdk.tracesight.flow.CheckEvent
import co.tracesource.sdk.tracesight.flow.CheckFlow
import co.tracesource.sdk.tracesight.flow.CheckState
import co.tracesource.sdk.tracesight.flow.Holding
import co.tracesource.sdk.tracesight.flow.SightProblem
import co.tracesource.sdk.tracesight.flow.after
import co.tracesource.sdk.tracesight.picture.Hint
import co.tracesource.sdk.tracesight.picture.RetakeReason
import co.tracesource.sdk.tracesight.testing.DrawnItem
import co.tracesource.sdk.tracesight.testing.FakeCamera
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class CheckFlowTest : PictureTest() {
    private val time = StandardTestDispatcher()
    private val rig = Rig(time)
    private val sight = rig.phone()
    private val camera = FakeCamera()

    private fun flowTest(holding: Holding = Holding.HandHeld, test: suspend TestScope.(CheckFlow) -> Unit) = runTest(time) {
        val scope = CoroutineScope(time)
        val flow = CheckFlow(sight, camera, PRODUCT, scope, holding, time)
        try { test(flow) } finally { flow.close(); scope.cancel() }
        assertFalse(camera.isOpen)
    }

    private suspend inline fun <reified T : CheckState> CheckFlow.wait(crossinline until: (T) -> Boolean = { true }): T =
        state.first { it is T && until(it) } as T

    private suspend fun CheckFlow.takeWhenReady() { wait<CheckState.Aiming> { it.isReady }; take() }

    @Test
    fun fromCameraToResultAndOn() = flowTest { flow ->
        flow.start()
        flow.itemId = "test-pass"
        flow.takeWhenReady()
        assertEquals(CheckResult.Pass, flow.wait<CheckState.Finished>().check.result)
        flow.next("test-fail")
        flow.takeWhenReady()
        val wrong = flow.wait<CheckState.Finished> { it.check.result == CheckResult.Fail }
        flow.checkAgain()
        flow.takeWhenReady()
        assertEquals(wrong.check.id, flow.wait<CheckState.Finished> { it.check.id != wrong.check.id }.check.replaces)
    }

    @Test
    fun saysWhatToChangeAndLocksWhenRight() = flowTest { flow ->
        camera.item = DrawnItem(light = 0.05)
        flow.start()
        assertEquals(Hint.TooDark, flow.wait<CheckState.Aiming> { it.hint != null }.hint)
        assertFalse(camera.isLocked)
        camera.item = DrawnItem()
        flow.wait<CheckState.Aiming> { it.isLocked }
        assertTrue(camera.isLocked)
        camera.item = DrawnItem(right = 0.3)
        flow.wait<CheckState.Aiming> { !it.isLocked }
        assertFalse(camera.isLocked)
    }

    @Test
    fun aFixedCameraStaysLockedBetweenItems() = flowTest(Holding.Fixed) { flow ->
        flow.start()
        flow.wait<CheckState.Aiming> { it.isLocked }
        camera.item = DrawnItem(right = 0.3)
        flow.wait<CheckState.Aiming> { it.hint != null }
        assertTrue(camera.isLocked)
        flow.focusAgain()
        flow.wait<CheckState.Aiming> { !it.isLocked }
        assertFalse(camera.isLocked)
    }

    @Test
    fun aPhoneThatCannotLockStillWorks() = flowTest { flow ->
        camera.canLock = false
        flow.itemId = "test-pass"
        flow.start()
        flow.takeWhenReady()
        flow.wait<CheckState.Finished>()
    }

    @Test
    fun thePhoneRefusesABlurredPhotoBeforeSending() = flowTest { flow ->
        camera.item = DrawnItem(isBlurred = true)
        flow.start()
        flow.wait<CheckState.Aiming>()
        flow.take()
        val retake = flow.wait<CheckState.Retake>()
        assertEquals(RetakeReason.Blur, retake.reason)
        assertNull(retake.check)
        assertEquals(0, rig.server.checksMade)
    }

    @Test
    fun aServerRetakeIsReplacedByTheNextPhoto() = flowTest { flow ->
        flow.itemId = "test-retake"
        flow.start()
        flow.takeWhenReady()
        val refused = assertNotNull(flow.wait<CheckState.Retake>().check)
        flow.checkAgain()
        flow.itemId = "test-pass"
        flow.takeWhenReady()
        assertEquals(refused.id, flow.wait<CheckState.Finished>().check.replaces)
    }

    @Test
    fun offlineNeverShowsAResultAndSendsTheSamePhotoLater() = flowTest { flow ->
        flow.itemId = "test-pass"
        flow.start()
        flow.wait<CheckState.Aiming> { it.isReady }
        rig.isOnline = false
        flow.take()
        assertEquals(SightProblem.Offline, flow.wait<CheckState.NotThrough>().problem)
        rig.isOnline = true
        // Someone else's "send what waits" gets there first; this screen still shows the result.
        assertEquals(1, sight.sendWaiting().checks.size)
        flow.sendAgain()
        assertEquals(CheckResult.Pass, flow.wait<CheckState.Finished>().check.result)
        assertEquals(1, rig.server.checksMade)
    }

    @Test
    fun saysWhenThePhotoWaitedTooLong() = flowTest(Holding.Fixed) { flow ->
        flow.start()
        flow.wait<CheckState.Aiming>()
        rig.isOnline = false
        flow.take()
        flow.wait<CheckState.NotThrough>()
        rig.clock.time += 7.days
        sight.deleteExpired()
        assertEquals(1, flow.photoStatus.first { it.expired > 0 }.expired)
        assertEquals(0, rig.photosOnDisk)
        flow.sendAgain()
        assertEquals(SightProblem.Expired, flow.wait<CheckState.NotThrough>().problem)
    }

    @Test
    fun savesADecisionAndTriesAgainWithTheSameKey() = flowTest { flow ->
        flow.itemId = "test-review"
        flow.start()
        flow.takeWhenReady()
        flow.wait<CheckState.Finished> { it.check.needsPerson }
        rig.isOnline = false
        flow.decide(Decision.Pass)
        assertEquals(SightProblem.Offline, flow.wait<CheckState.Finished> { it.problem != null }.problem)
        rig.isOnline = true
        flow.decide(Decision.Pass)
        assertEquals(Decision.Pass, flow.wait<CheckState.Finished> { it.check.decision != null }.check.finalResult)
    }

    @Test
    fun showsWhatSomeoneElseDecided() = flowTest { flow ->
        flow.itemId = "test-review"
        flow.start()
        flow.takeWhenReady()
        val check = flow.wait<CheckState.Finished>().check
        rig.phone(userId = "person-2").decide(PRODUCT, check.id, Decision.Fail)
        flow.decide(Decision.Pass)
        assertEquals("person-2" to Decision.Fail, flow.wait<CheckState.Finished> { it.check.decision != null }.check.decision!!.let { it.decidedBy to it.decision })
    }

    @Test
    fun opensAWaitingCheckWithItsPhotoAndThenTheCamera() = flowTest { flow ->
        val id = sight.check(PRODUCT, ReadyPhoto(GOOD_JPEG), "test-review").check().id
        flow.show(id)
        assertNotNull(flow.wait<CheckState.Finished>().photo)
        assertFalse(camera.isOpen)
        flow.next()
        flow.wait<CheckState.Aiming>()
    }

    @Test
    fun saysWhyItCannotStart() = flowTest { flow ->
        camera.opening = CameraOpening.NoPermission
        flow.start()
        assertTrue(flow.wait<CheckState.NoCamera>().needsPermission)
        camera.opening = CameraOpening.NoCamera
        flow.start()
        assertFalse(flow.wait<CheckState.NoCamera> { !it.needsPermission }.needsPermission)
        rig.isOnline = false
        flow.start()
        assertEquals(SightProblem.Offline, flow.wait<CheckState.CannotStart>().problem)
    }

    /** On a shared phone the next person must not see it. */
    @Test
    fun signingOutTakesThePhotoOffTheScreen() = flowTest { flow ->
        flow.itemId = "test-pass"
        flow.start()
        flow.takeWhenReady()
        assertNotNull(flow.wait<CheckState.Finished>().photo)
        rig.session().signOut()
        assertEquals(SightProblem.SignInNeeded, flow.wait<CheckState.CannotStart>().problem)
        assertFalse(camera.isOpen)
        flow.start()
        assertEquals(SightProblem.SignInNeeded, flow.wait<CheckState.CannotStart>().problem)
    }

    @Test
    fun aProductIdThatFitsNoAddressIsNotFound() = runTest(time) {
        val flow = CheckFlow(sight, camera, "", this, Holding.Fixed, time)
        flow.start()
        assertEquals(SightProblem.NotFound, flow.wait<CheckState.CannotStart>().problem)
        flow.close()
        assertFailsWith<TraceSourceException.NotFound> { sight.check("..", ReadyPhoto(GOOD_JPEG)) }
        // It must not stay and stop every photo behind it.
        assertEquals(0, sight.status().waiting)
        coroutineContext.cancelChildren()
    }

    @Test
    fun aLateEventChangesNothing() = runTest(time) {
        val check = sight.check(PRODUCT, ReadyPhoto(GOOD_JPEG), "test-pass").check()
        val aiming = CheckState.Opening.after(CheckEvent.Opened(sight.camera(PRODUCT), null))
        listOf(
            CheckEvent.Answered(check, null), CheckEvent.Accepted, CheckEvent.PhotoRefused(RetakeReason.Blur), CheckEvent.SentAgain,
            CheckEvent.Deciding(Decision.Pass), CheckEvent.CameraRefused(true), CheckEvent.NoResult(SightProblem.Busy, true),
        ).forEach { assertSame(aiming, aiming.after(it)) }
        assertSame(CheckState.Opening, CheckState.Opening.after(CheckEvent.Pressed))
        val saving = CheckState.Finished(check, null, saving = Decision.Fail)
        assertSame(saving, saving.after(CheckEvent.Deciding(Decision.Pass)))
        assertIs<CheckState.Taking>(aiming.after(CheckEvent.Pressed))
    }
}
