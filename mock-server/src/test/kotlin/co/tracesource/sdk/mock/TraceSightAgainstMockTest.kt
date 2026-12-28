package co.tracesource.sdk.mock

import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.Person
import co.tracesource.sdk.Session
import co.tracesource.sdk.SignOut
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.scheduling.ClockDelivery
import co.tracesource.sdk.scheduling.scheduling
import co.tracesource.sdk.tracesight.CheckDelivery
import co.tracesource.sdk.tracesight.CheckResult
import co.tracesource.sdk.tracesight.Decision
import co.tracesource.sdk.tracesight.Prepared
import co.tracesource.sdk.tracesight.TraceSightClient
import co.tracesource.sdk.tracesight.flow.CheckFlow
import co.tracesource.sdk.tracesight.flow.CheckState
import co.tracesource.sdk.tracesight.flow.SightProblem
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.testing.FakeCamera
import co.tracesource.sdk.tracesight.tracesight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The whole check over real HTTP. The mock checks both sides against openapi/tracesight.yaml. */
class TraceSightAgainstMockTest {
    private val mock = MockServer()
    private val folder = Files.createTempDirectory("sdk").toFile()
    private var scopes = MockServer.SCOPES
    private val sdk = newSdk()
    private val session = person()
    private val sight = session.tracesight
    private val camera = FakeCamera()

    private fun newSdk() = TraceSource(TraceSourceConfig(mock.apiAddress, DataMode.Test), StorageFolder(folder.path)) { person ->
        val token = mock.issueToken(person.customerId, person.userId, scopes)
        EndUserToken(token.token, Instant.parse(token.expiresAt), DataMode.Test, token.customerId, token.userId)
    }

    private fun person(id: String = "emp-101", sdk: TraceSource = this.sdk): Session = sdk.session(Person(Staff.HOTEL, id))
    private fun photosOnDisk() = folder.walk().count { it.extension == "jpg" }
    private fun calls(operation: String) = mock.calls.filter { it.operationId == operation }

    @AfterTest
    fun stop() {
        assertTrue(mock.calls.none { "customerId" in it.sent || "userId" in it.sent }) // the token says who and where
        mock.close()
        folder.deleteRecursively()
    }

    private fun flowTest(client: TraceSightClient = sight, test: suspend (CheckFlow) -> Unit) = runBlocking<Unit> {
        val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
        val flow = CheckFlow(client, camera, Sight.PRODUCT, scope)
        try { withTimeout(60.seconds) { test(flow) } } finally { flow.close(); scope.cancel() }
    }

    private suspend inline fun <reified T : CheckState> CheckFlow.wait(crossinline until: (T) -> Boolean = { true }): T =
        state.first { it is T && until(it) } as T

    private suspend fun CheckFlow.photograph(itemId: String) {
        this.itemId = itemId
        wait<CheckState.Aiming> { it.isReady }
        take()
    }

    private suspend fun check(itemId: String, on: TraceSightClient = sight): CheckDelivery {
        camera.open()
        val prepared = on.prepare(assertNotNull(camera.take()), on.camera(Sight.PRODUCT))
        return on.check(Sight.PRODUCT, assertIs<Prepared.Ready>(prepared).photo, itemId)
    }

    @Test
    fun `from the camera to a result, a repair and a decision`() = flowTest { flow ->
        mock.sight.fake.looksBeforeResult = 1
        flow.start()
        assertTrue(flow.wait<CheckState.Aiming> { it.outline != null }.outline!!.lines.isNotEmpty())
        flow.photograph("test-fail")
        val wrong = flow.wait<CheckState.Finished>().check
        assertEquals(CheckResult.Fail, wrong.result)
        assertEquals(202, calls("createTraceSightCheck").single().status)

        flow.checkAgain()
        flow.photograph("test-review")
        val unsure = flow.wait<CheckState.Finished> { it.check.id != wrong.id }.check
        assertEquals(wrong.id, unsure.replaces)
        assertTrue(unsure.needsPerson)
        assertEquals(unsure.id, sight.waitingForPerson(Sight.PRODUCT).items.single().id)
        flow.decide(Decision.Pass, "Only a reflection")
        assertEquals("emp-101", flow.wait<CheckState.Finished> { it.check.decision != null }.check.decision?.decidedBy)
        assertTrue(sight.waitingForPerson(Sight.PRODUCT).items.isEmpty())
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `a good photo link that ran out is asked for again`() = runBlocking<Unit> {
        mock.faults += Fault("getTraceSightCamera", oldLink = true)
        val old = sight.camera(Sight.PRODUCT)
        assertNotNull(sight.outline(old))
        assertEquals(2, calls("getTraceSightCamera").size)

        mock.faults += Fault("getTraceSightCamera", oldLink = true, times = 2)
        assertNull(sight.outline(sight.camera(Sight.PRODUCT)))
    }

    @Test
    fun `an upload address that ran out is asked for again`() = runBlocking<Unit> {
        mock.faults += Fault("createTraceSightUpload", oldLink = true)
        assertEquals(CheckResult.Pass, assertIs<CheckDelivery.Done>(check("test-pass")).check.result)
        assertEquals(2, calls("createTraceSightUpload").size)
        assertEquals(1, calls("createTraceSightCheck").size)
    }

    @Test
    fun `offline, then online after the app was closed`() = flowTest { flow ->
        flow.start()
        flow.itemId = "test-pass"
        flow.wait<CheckState.Aiming> { it.isReady }
        mock.isOffline = true
        flow.take()
        val stuck = flow.wait<CheckState.NotThrough>()
        assertEquals(SightProblem.Offline, stuck.problem)
        assertTrue(stuck.canSendAgain)
        assertEquals(1, photosOnDisk())

        val reopened = person(sdk = newSdk()).tracesight
        assertEquals(1, reopened.photoStatus.first().waiting)
        mock.isOffline = false
        assertEquals(CheckResult.Pass, reopened.sendWaiting().checks.single().result)
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `a check with a lost answer is made once`() = runBlocking<Unit> {
        mock.faults += Fault("createTraceSightCheck", loseAnswer = true)
        val check = when (val first = check("test-pass")) {
            is CheckDelivery.Done -> first.check
            else -> sight.sendWaiting().checks.single()
        }
        assertEquals(CheckResult.Pass, check.result)
        assertEquals(1, calls("createTraceSightCheck").map { it.key }.distinct().size)
    }

    @Test
    fun `a lost answer never does the same work twice, for photos and for clock times`() = runBlocking<Unit> {
        // After the lost answer, the server is still busy with the first try.
        listOf("createTraceSightUpload", "createTraceSightCheck", "clockIn").forEach {
            mock.faults += Fault(it, loseAnswer = true)
            mock.faults += Fault(it, status = 409, retryAfter = 1, times = 3)
        }
        check("test-pass")
        session.scheduling.clockIn()
        withTimeout(60.seconds) {
            while (sight.photoStatus.first().waiting > 0) sight.sendWaiting()
            while (session.scheduling.clockStatus.first().unsent.isNotEmpty()) {
                try { session.scheduling.sendWaitingClocks() } catch (_: TraceSourceException) { }
            }
        }
        listOf("createTraceSightUpload", "createTraceSightCheck", "clockIn").forEach { operation ->
            assertTrue(calls(operation).size > 2, operation)
            assertEquals(1, calls(operation).map { it.key }.distinct().size, operation)
        }
        assertEquals(1, mock.sight.fake.checksMade)
        assertEquals(1, session.scheduling.timeEntries().items.count { it.clockedOutAt == null })
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `a decision with a lost answer is saved once`() = runBlocking<Unit> {
        val check = assertIs<CheckDelivery.Done>(check("test-review")).check
        mock.faults += Fault("decideTraceSightCheck", loseAnswer = true)
        mock.faults += Fault("decideTraceSightCheck", status = 409, retryAfter = 1)
        assertEquals(Decision.Pass, sight.decide(Sight.PRODUCT, check.id, Decision.Pass).finalResult)
        assertEquals(1, calls("decideTraceSightCheck").map { it.key }.distinct().size)
    }

    @Test
    fun `signing out says what waits, and deletes it only when told to`() = runBlocking<Unit> {
        val camera = sight.camera(Sight.PRODUCT)
        this@TraceSightAgainstMockTest.camera.open()
        val photo = assertIs<Prepared.Ready>(sight.prepare(assertNotNull(this@TraceSightAgainstMockTest.camera.take()), camera)).photo
        mock.isOffline = true
        assertIs<CheckDelivery.Waiting>(sight.check(Sight.PRODUCT, photo, "test-pass"))
        assertEquals(ClockDelivery.Waiting, session.scheduling.clockIn())
        assertEquals(1, photosOnDisk())
        val waiting = assertIs<SignOut.Waiting>(session.signOut())
        assertEquals(listOf(1, 0, 1), listOf(waiting.taps, waiting.refusedTaps, waiting.photos))
        assertEquals(1, photosOnDisk())

        // Someone else on this phone neither sees nor sends it.
        mock.isOffline = false
        val next = person("emp-102")
        assertEquals(0, next.tracesight.photoStatus.first().waiting)
        assertTrue(next.tracesight.sendWaiting().checks.isEmpty())
        next.scheduling.sendWaitingClocks()
        assertEquals(SignOut.Done, next.signOut())
        assertTrue(calls("createTraceSightCheck").isEmpty() && calls("clockIn").none { it.status == 201 })
        assertEquals(1, photosOnDisk())
        mock.isOffline = true

        assertEquals(SignOut.Done, session.signOut(deleteUnsent = true))
        assertEquals(emptyList(), folder.walk().filter { it.isFile }.toList())
        mock.isOffline = false
        val back = person(sdk = newSdk())
        assertTrue(back.tracesight.sendWaiting().checks.isEmpty())
        back.scheduling.sendWaitingClocks()
        assertFailsWith<TraceSourceException.SignedOut> { sight.sendWaiting() }
        assertTrue(calls("createTraceSightCheck").isEmpty() && calls("clockIn").isEmpty())
    }

    @Test
    fun `sends what waits, then signs out`() = runBlocking<Unit> {
        mock.faults += Fault("createTraceSightUpload", status = 503, retryAfter = 60)
        mock.faults += Fault("clockIn", status = 503, retryAfter = 60)
        assertIs<CheckDelivery.Waiting>(check("test-pass"))
        assertEquals(ClockDelivery.Waiting, session.scheduling.clockIn())
        assertIs<SignOut.Waiting>(session.signOut())
        session.scheduling.sendWaitingClocks()
        assertEquals(1, sight.sendWaiting().checks.size)
        assertEquals(SignOut.Done, session.signOut())
        assertEquals(1, person().scheduling.timeEntries().items.size)
    }

    @Test
    fun `a token without the scope is told no`() = runBlocking<Unit> {
        scopes = listOf("scheduling:self")
        assertFailsWith<TraceSourceException.NotAllowed> { sight.camera(Sight.PRODUCT) }
        scopes = listOf("tracesight:capture")
        val capture = person("emp-102").tracesight
        assertIs<CheckDelivery.Done>(check("test-pass", capture))
        assertFailsWith<TraceSourceException.NotAllowed> { capture.waitingForPerson(Sight.PRODUCT) }
    }

    @Test
    fun `says when no version is in use`() = runBlocking<Unit> {
        assertEquals("NO_VERSION_IN_USE", assertFailsWith<TraceSourceException.Conflict> { sight.camera(Sight.NOT_READY) }.code)
    }

    @Test
    fun `a bad photo never leaves the phone`() = runBlocking<Unit> {
        assertIs<Prepared.Retake>(sight.prepare(RawPhoto(Sight({ "" }, java.time.Clock.systemUTC()).drawing(mapOf("light" to "0.05"))), sight.camera(Sight.PRODUCT)))
        assertTrue(calls("createTraceSightUpload").isEmpty())
    }
}
