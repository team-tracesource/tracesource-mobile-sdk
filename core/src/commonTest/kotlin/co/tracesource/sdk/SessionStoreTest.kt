package co.tracesource.sdk

import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SessionStoreTest {
    private val type = String.serializer()
    private val path = Path(SystemTemporaryDirectory, "sdk-${IdempotencyKey.random()}")
    private val folder = StorageFolder(path.toString())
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
        // Not even a folder is left: its name is the person's id.
        assertEquals(listOf(NOOR.userId), foldersNamedLike("emp-"))
        open(NOOR).signOut()
        assertEquals(emptyList(), foldersNamedLike("hotel-"))
        assertTrue(SystemFileSystem.exists(path))
    }

    private fun foldersNamedLike(start: String): List<String> {
        fun all(at: Path): List<Path> = SystemFileSystem.list(at)
            .flatMap { if (SystemFileSystem.metadataOrNull(it)?.isDirectory == true) all(it) + it else emptyList() }
        return all(path).map { it.name }.filter { it != "_" }.map { it.hexToByteArray().decodeToString() }.filter { it.startsWith(start) }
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
