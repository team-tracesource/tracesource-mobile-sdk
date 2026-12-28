package co.tracesource.sdk

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class SessionStoreTest {
    private val type = String.serializer()
    private val folder = newFolder()
    private fun open(person: Person, mode: DataMode = DataMode.Test, url: String = "https://a.example.com") =
        TraceSource(TraceSourceConfig(url, mode), folder) { error("no call here") }.session(person)

    @Test
    fun keepsPeopleCustomersAndModesApart() = runTest {
        open(ANNA).store.update("x", type) { "anna" }
        assertEquals("anna", open(ANNA).store.read("x", type))
        listOf(
            open(NOOR),
            open(Person("hotel-13", ANNA.userId)),
            // Ids that would meet if they were simply joined together.
            open(Person("hotel-12-emp", "101")),
            open(ANNA, DataMode.Live),
            open(ANNA, url = "https://b.example.com"),
        ).forEach { assertNull(it.store.read("x", type)) }
    }

    @Test
    fun idsThatDifferOnlyInCaseStayApart() = runTest {
        open(Person("h", "Emp")).store.update("x", type) { "upper" }
        assertNull(open(Person("h", "emp")).store.read("x", type))
        val dots = open(Person("..", ".."))
        dots.store.update("x", type) { "dots" }
        assertEquals("dots", dots.store.read("x", type))
    }

    @Test
    fun signingOutDeletesOnlyThisPerson() = runTest {
        val anna = open(ANNA)
        anna.store.update("x", type) { "anna" }
        open(NOOR).store.update("x", type) { "noor" }
        anna.signOut()
        assertFailsWith<TraceSourceException.SignedOut> { anna.store.update("x", type) { "late" } }
        assertNull(open(ANNA).store.read("x", type))
        assertEquals("noor", open(NOOR).store.read("x", type))
    }

    @Test
    fun aFileThatCannotBeReadCountsAsNothing() = runTest {
        val store = open(ANNA).store
        store.update("x", type) { "text" }
        assertNull(store.read("x", Int.serializer()))
    }

    @Test
    fun oneSessionPerPerson() {
        val sdk = TraceSource(TraceSourceConfig("https://a.example.com", DataMode.Test), folder) { error("no call") }
        assertSame(sdk.session(ANNA), sdk.session(Person("hotel-12", "emp-101")))
    }
}
