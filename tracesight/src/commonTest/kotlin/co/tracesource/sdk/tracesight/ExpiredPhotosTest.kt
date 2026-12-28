package co.tracesource.sdk.tracesight

import co.tracesource.sdk.tracesight.internal.PhotoQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

/** An unsent photo goes 7 days after it was taken. */
class ExpiredPhotosTest : PictureTest() {
    private val time = StandardTestDispatcher()
    private val rig = Rig(time)
    private val sight = rig.phone()
    private val photo = ReadyPhoto(GOOD_JPEG)

    private suspend fun TraceSightClient.keepOne() = keep(PRODUCT, photo, "test-pass")

    @Test
    fun staysUntilTheVeryEndOfDaySeven() = runTest(time) {
        sight.keepOne()
        rig.clock.time += 7.days - 1.milliseconds
        sight.deleteExpired()
        assertEquals(PhotoStatus(1, 0), sight.status())
        rig.clock.time += 1.milliseconds
        sight.deleteExpired()
        assertEquals(PhotoStatus(0, 1), sight.status())
        assertEquals(0, rig.photosOnDisk)
    }

    @Test
    fun goesWhenTheAppOpensAgainAndCountsUntilThePersonKnows() = runTest(time) {
        sight.keepOne()
        rig.clock.time += 1.days
        sight.keepOne()
        rig.clock.time += 1.days
        sight.keepOne()
        rig.clock.time += 6.days
        assertEquals(PhotoStatus(1, 2), rig.restarted().also { it.deleteExpired() }.status())
        assertEquals(1, rig.photosOnDisk)
        // Closed before the person saw it: the number is still there.
        val restarted = rig.restarted()
        assertEquals(2, restarted.status().expired)
        restarted.dismissExpired()
        assertEquals(0, restarted.status().expired)
        assertEquals(PhotoStatus(1, 0), rig.restarted().also { it.deleteExpired() }.status())
    }

    @Test
    fun isNeverSentAnyMore() = runTest(time) {
        val kept = sight.keepOne()
        rig.clock.time += 8.days
        assertIs<CheckDelivery.Expired>(sight.finish(kept))
        val sent = sight.sendWaiting()
        assertTrue(sent.checks.isEmpty() && sent.refused.isEmpty())
        assertEquals(1, sight.status().expired)
        assertEquals(0, rig.server.checksMade)
    }

    @Test
    fun aPhotoTheServerHasIsNotCounted() = runTest(time) {
        rig.server.looksBeforeResult = 40
        assertIs<CheckDelivery.StillChecking>(sight.check(PRODUCT, photo, "test-pass"))
        rig.clock.time += 8.days
        val restarted = rig.restarted()
        restarted.deleteExpired()
        assertEquals(0, restarted.status().expired)
        assertEquals(1, restarted.sendWaiting().checks.size)
    }

    @Test
    fun aSessionLeftOpenCleansUpByItself() = runTest(time) {
        val queue = PhotoQueue(rig.session().store, rig.session().api, rig.clock)
        queue.keep(GOOD_JPEG, PRODUCT, null, null)
        val cleaning = launch { queue.keepClean() }
        rig.clock.time += 7.days
        assertEquals(1, queue.status.first { it.expired > 0 }.expired)
        assertEquals(0, rig.photosOnDisk)
        cleaning.cancel()
    }

    @Test
    fun cleansWhenTheSessionOpens() = runTest(time) {
        sight.keepOne()
        rig.clock.time += 7.days
        // Only opening it: no camera and no call.
        assertEquals(PhotoStatus(0, 1), rig.restarted().photoStatus.first { it.expired > 0 })
        assertEquals(0, rig.photosOnDisk)
    }

    /** On a shared phone, someone may never come back. */
    @Test
    fun alsoGoesWhenSomeoneElseOpensTheApp() = runTest(time) {
        sight.keepOne()
        rig.clock.time += 7.days - 1.milliseconds
        val colleague = rig.phone(userId = "person-2")
        colleague.deleteExpired()
        assertEquals(1, rig.photosOnDisk)
        rig.clock.time += 1.milliseconds
        colleague.deleteExpired()
        assertEquals(0, rig.photosOnDisk)
        assertEquals(PhotoStatus(0, 0), colleague.status())
        // The first person is still told.
        assertEquals(PhotoStatus(0, 1), rig.restarted().also { it.deleteExpired() }.status())
    }
}
