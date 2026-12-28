package co.tracesource.sdk.tracesight

import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.SignOut
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.picture.RetakeReason
import co.tracesource.sdk.tracesight.testing.DrawnItem
import co.tracesource.sdk.tracesight.testing.FakeRefusal
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class TraceSightClientTest : PictureTest() {
    // One clock for everything, so waiting takes no real time.
    private val time = StandardTestDispatcher()
    private val rig = Rig(time)
    private val sight = rig.phone()

    private suspend fun check(itemId: String?, on: TraceSightClient = sight) =
        on.check(PRODUCT, on.goodPhoto(on.camera(PRODUCT)), itemId)

    @Test
    fun readsTheLimitsAndTheGoodPhoto() = runTest(time) {
        val camera = sight.camera(PRODUCT)
        assertEquals(DrawnItem.LIMITS, camera.limits)
        assertEquals(DrawnItem.SIZE, camera.photoSize)
        assertTrue(assertNotNull(sight.outline(camera)).lines.isNotEmpty())
        rig.server.sendsGoodPhoto = false
        assertNull(sight.outline(sight.camera(PRODUCT)))
    }

    @Test
    fun asksForANewLinkWhenTheOldOneRanOut() = runTest(time) {
        val camera = sight.camera(PRODUCT)
        val check = check("test-pass").check()
        rig.clock.time += 6.minutes
        assertNotNull(sight.outline(camera))
        assertNotNull(sight.photoOf(check))
        rig.isOnline = false
        assertNull(sight.outline(camera))
    }

    @Test
    fun theFourResults() = runTest(time) {
        assertEquals(CheckResult.Pass to Decision.Pass, check("test-pass").check().let { it.result to it.finalResult })
        val fail = check("test-fail").check()
        assertEquals(Decision.Fail, fail.finalResult)
        assertEquals(listOf(RegionResult.Fail, RegionResult.Unsure), fail.notRight.map { it.result })
        assertEquals(RegionReason.NotFound, fail.notRight.first().reason)
        val review = check("test-review").check()
        assertTrue(review.needsPerson)
        assertNull(review.finalResult)
        val retake = check("test-retake").check()
        assertEquals(RetakeReason.Alignment, retake.retake)
        assertFalse(retake.needsPerson)
    }

    @Test
    fun refusesABadPhotoBeforeSending() = runTest(time) {
        val camera = sight.camera(PRODUCT)
        listOf(
            DrawnItem(light = 0.05) to RetakeReason.Exposure, DrawnItem(hasShine = true) to RetakeReason.Glare,
            DrawnItem(right = 0.35) to RetakeReason.Framing, DrawnItem(isBlurred = true) to RetakeReason.Blur,
        ).forEach { (item, reason) ->
            val prepared = sight.prepare(RawPhoto(item.jpeg(), turn = 0), camera)
            assertEquals(reason, assertIs<Prepared.Retake>(prepared, "$item").reason)
        }
        assertEquals(RetakeReason.Unreadable, assertIs<Prepared.Retake>(sight.prepare(RawPhoto(ByteArray(9)), camera)).reason)
        assertNull(rig.server.newestPhoto)
    }

    @Test
    fun deletesThePhotoOnceTheServerHasIt() = runTest(time) {
        val photo = sight.goodPhoto(sight.camera(PRODUCT))
        val kept = sight.keep(PRODUCT, photo)
        assertEquals(1, rig.photosOnDisk)
        assertEquals(1, sight.status().waiting)
        var onDiskWhenAccepted = -1
        sight.finish(kept) { onDiskWhenAccepted = rig.photosOnDisk }.check()
        assertEquals(0, onDiskWhenAccepted)
        assertEquals(0, sight.status().waiting)
        assertContentEquals(photo.jpeg, rig.server.newestPhoto)
        assertEquals(emptyList(), rig.filesWithToken)
    }

    @Test
    fun keepsThePhotoOfflineAndSendsItAfterARestart() = runTest(time) {
        val photo = sight.goodPhoto(sight.camera(PRODUCT))
        rig.isOnline = false
        sight.check(PRODUCT, photo, "test-pass").assertWaitsFor<TraceSourceException.ConnectionFailed>()
        assertEquals(1, rig.photosOnDisk)

        val restarted = rig.restarted()
        assertEquals(1, restarted.status().waiting)
        assertTrue(restarted.sendWaiting().checks.isEmpty())
        rig.isOnline = true
        assertEquals(CheckResult.Pass, restarted.sendWaiting().checks.single().result)
        assertEquals(0, rig.photosOnDisk)
    }

    @Test
    fun aLostAnswerDoesNotMakeASecondCheck() = runTest(time) {
        rig.losesNextCheckAnswer = true
        check("test-pass").assertWaitsFor<TraceSourceException.ConnectionFailed>()
        rig.isOnline = true
        assertEquals(CheckResult.Pass, sight.sendWaiting().checks.single().result)
        assertEquals(1, rig.server.checksMade)
    }

    @Test
    fun waitsWhileTheFirstTryStillRuns() = runTest(time) {
        repeat(2) { rig.nextCheckRefusals += HttpStatusCode.Conflict }
        assertEquals(CheckResult.Pass, check("test-pass").check().result)
        assertEquals(1, rig.server.checksMade)
    }

    @Test
    fun keepsThePhotoWhenTheFirstTryRunsForLong() = runTest(time) {
        repeat(3) { rig.nextCheckRefusals += HttpStatusCode.Conflict }
        check("test-pass").assertWaitsFor<TraceSourceException.Busy>()
        assertEquals(1, rig.photosOnDisk)
        assertEquals(CheckResult.Pass, rig.restarted().sendWaiting().checks.single().result)
        assertEquals(1, rig.server.checksMade)
        assertEquals(0, rig.photosOnDisk)
    }

    /** Such as a proxy that gave up: the server may have made the check. */
    @Test
    fun anUnknownAnswerDoesNotMakeASecondCheck() = runTest(time) {
        rig.nextCheckRefusals += HttpStatusCode.RequestTimeout
        check("test-pass").assertWaitsFor<TraceSourceException.UnexpectedAnswer>()
        assertEquals(CheckResult.Pass, sight.sendWaiting().checks.single().result)
        assertEquals(1, rig.server.checksMade)
    }

    /** Such as a hotel's Wi-Fi page: nobody at TraceSight said no. */
    @Test
    fun anAnswerFromSomethingElseNeverDeletesAPhoto() = runTest(time) {
        listOf(400, 403, 404, 409, 413, 422).forEach { rig.nextStrangers += HttpStatusCode.fromValue(it) }
        check("test-pass").assertWaitsFor<TraceSourceException.UnexpectedAnswer>()
        repeat(5) { assertTrue(sight.sendWaiting().let { it.refused.isEmpty() && it.checks.isEmpty() }) }
        assertEquals(1, rig.photosOnDisk)
        assertEquals(CheckResult.Pass, sight.sendWaiting().checks.single().result)
        assertEquals(1, rig.server.checksMade)
    }

    @Test
    fun asksForANewAddressWhenTheOldOneRanOut() = runTest(time) {
        val photo = sight.goodPhoto(sight.camera(PRODUCT))
        rig.server.nextLinkIsTooOld = true
        assertEquals(CheckResult.Pass, sight.check(PRODUCT, photo, "test-pass").check().result)
        assertEquals(1, rig.server.checksMade)
    }

    @Test
    fun waitsForASlowCheckAndKeepsItsPlaceWhenItTakesTooLong() = runTest(time) {
        rig.server.looksBeforeResult = 3
        assertEquals(CheckResult.Pass, check("test-pass").check().result)
        rig.server.looksBeforeResult = 40
        assertIs<CheckDelivery.StillChecking>(check("test-pass"))
        assertEquals(0, rig.photosOnDisk)
        assertEquals(CheckResult.Pass, rig.restarted().sendWaiting().checks.single().result)
        assertEquals(2, rig.server.checksMade)
    }

    @Test
    fun nobodySendsAnotherPersonsPhoto() = runTest(time) {
        rig.isBusy = true
        sight.check(PRODUCT, ReadyPhoto(GOOD_JPEG)).assertWaitsFor<TraceSourceException.Busy>()
        rig.isBusy = false
        listOf(rig.phone(userId = "person-2"), rig.phone(customerId = "customer-2")).forEach {
            assertEquals(0, it.status().waiting)
            assertTrue(it.sendWaiting().checks.isEmpty())
        }
        assertEquals(1, rig.photosOnDisk)
    }

    @Test
    fun signingOutDeletesWaitingPhotosAndStopsEverything() = runTest(time) {
        rig.isOnline = false
        sight.check(PRODUCT, ReadyPhoto(GOOD_JPEG)).assertWaitsFor<TraceSourceException.ConnectionFailed>()
        assertEquals(1, rig.photosOnDisk)
        assertEquals(1, assertIs<SignOut.Waiting>(rig.session().signOut()).photos)
        assertEquals(1, rig.photosOnDisk)
        assertEquals(SignOut.Done, rig.session().signOut(deleteUnsent = true))
        assertEquals(emptyList(), rig.files)
        assertEquals(0, sight.status().waiting)
        assertFailsWith<TraceSourceException.SignedOut> { sight.check(PRODUCT, ReadyPhoto(GOOD_JPEG)) }
        assertFailsWith<TraceSourceException.SignedOut> { sight.sendWaiting() }
        assertEquals(emptyList(), rig.files)
    }

    @Test
    fun sendsWaitingPhotosThenSignsOut() = runTest(time) {
        rig.isOnline = false
        sight.check(PRODUCT, ReadyPhoto(GOOD_JPEG)).assertWaitsFor<TraceSourceException.ConnectionFailed>()
        assertIs<SignOut.Waiting>(rig.session().signOut())
        rig.isOnline = true
        assertEquals(1, sight.sendWaiting().checks.size)
        assertEquals(SignOut.Done, rig.session().signOut())
    }

    @OptIn(ExperimentalCoroutinesApi::class) // the test clock
    @Test
    fun looksAgainWhenTheServerSays() = runTest(time) {
        rig.server.looksBeforeResult = 2
        rig.retryAfter = 7
        val before = testScheduler.currentTime
        check("test-pass").check()
        assertEquals(14_000, testScheduler.currentTime - before)
        rig.retryAfter = 600 // longer than anyone stands there
        assertIs<CheckDelivery.StillChecking>(check("test-pass"))
    }

    @Test
    fun anUploadMakesOneCheck() = runTest(time) {
        val first = check("test-fail").check()
        assertNull(first.earlierChecks)
        val second = check("test-fail").check()
        assertEquals(EarlierChecks(fail = 1, review = 0), second.earlierChecks)
        val upload = rig.server.run("createTraceSightUpload", "customer-1", "person-1", emptyMap(), JsonObject(emptyMap()))
        val id = upload.data.getValue("uploadId").jsonPrimitive.content
        rig.server.put(id, "image/jpeg", GOOD_JPEG)
        assertEquals(id, rig.server.again(upload).data.getValue("uploadId").jsonPrimitive.content)
        val photo = buildJsonObject { put("photo", id) }
        fun use(person: String) = rig.server.run("createTraceSightCheck", "customer-1", person, mapOf("productId" to PRODUCT), photo)
        assertEquals("photo" to "UPLOAD_NOT_FOUND", assertFailsWith<FakeRefusal> { use("person-2") }.field)
        use("person-1")
        assertEquals("photo" to "UPLOAD_NOT_FOUND", assertFailsWith<FakeRefusal> { use("person-1") }.field)
        assertFailsWith<FakeRefusal> { rig.server.again(upload) }
    }

    @Test
    fun oneClientForEachSession() {
        val session = rig.session()
        assertTrue(session.tracesight === session.tracesight)
    }

    @Test
    fun anotherCustomersProductAndCheckAreNotThere() = runTest(time) {
        val mine = check("test-review").check()
        rig.server.addProduct("customer-2", PRODUCT)
        assertFailsWith<TraceSourceException.NotFound> { rig.phone("customer-3").camera(PRODUCT) }
        assertFailsWith<TraceSourceException.NotFound> { rig.phone("customer-2").read(PRODUCT, mine.id) }
        assertTrue(rig.phone("customer-2").waitingForPerson(PRODUCT).items.isEmpty())
    }

    @Test
    fun aPhotoThatIsRefusedForGoodIsDeletedAndNamed() = runTest(time) {
        rig.isOnline = false
        sight.check("no-such-product", ReadyPhoto(GOOD_JPEG), "item-9").assertWaitsFor<TraceSourceException.ConnectionFailed>()
        sight.check(PRODUCT, ReadyPhoto(GOOD_JPEG), "test-pass")
        rig.isOnline = true
        val sent = sight.sendWaiting()
        assertEquals("item-9", sent.refused.single().itemId)
        assertIs<TraceSourceException.NotFound>(sent.refused.single().error)
        assertEquals(1, sent.checks.size)
        assertEquals(0, rig.photosOnDisk)
    }

    @Test
    fun thereIsRoomForFifty() = runTest(time) {
        rig.isOnline = false
        repeat(50) { sight.keep(PRODUCT, ReadyPhoto(ByteArray(1))) }
        assertFailsWith<TraceSourceException.StorageFailed> { sight.keep(PRODUCT, ReadyPhoto(ByteArray(1))) }
        assertEquals(50, rig.photosOnDisk)
    }

    @Test
    fun aPersonDecidesOnce() = runTest(time) {
        val check = check("test-review").check()
        assertEquals(check.id, sight.waitingForPerson(PRODUCT).items.single().id)
        val key = IdempotencyKey.random()
        val decided = sight.decide(PRODUCT, check.id, Decision.Pass, "Only a reflection", key)
        assertEquals(CheckResult.Review to Decision.Pass, decided.result to decided.finalResult)
        assertFalse(decided.needsPerson)
        assertEquals("person-1", decided.decision?.decidedBy)
        assertEquals(decided.finalResult, sight.decide(PRODUCT, check.id, Decision.Pass, "Only a reflection", key).finalResult)
        val late = assertFailsWith<TraceSourceException.Conflict> { sight.decide(PRODUCT, check.id, Decision.Fail) }
        assertEquals("CHECK_ALREADY_DECIDED", late.code)
        assertTrue(sight.waitingForPerson(PRODUCT).items.isEmpty())
    }

    @Test
    fun saysWhenNoVersionIsInUse() = runTest(time) {
        rig.server.addProduct("customer-1", "new-product", hasVersionInUse = false)
        assertEquals("NO_VERSION_IN_USE", assertFailsWith<TraceSourceException.Conflict> { sight.camera("new-product") }.code)
    }
}
