package co.tracesource.sdk

import co.tracesource.sdk.internal.Unsent
import co.tracesource.sdk.internal.UnsentFile
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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

    @Test
    fun signingOutStopsWhenSomethingWaits() = runTest {
        val anna = open(ANNA)
        // Written by the products, which need not be open.
        UnsentFile.entries.forEach { file -> anna.store.update(file.title, Saved.serializer()) { Saved(Unsent(waiting = 2, refused = 1)) } }
        val waiting = assertIs<SignOut.Waiting>(open(ANNA).signOut())
        assertEquals(listOf(2, 1, 2), listOf(waiting.taps, waiting.refusedTaps, waiting.photos))
        assertIs<SignOut.Waiting>(anna.signOut())
        assertNotNull(anna.store.read("photos", Saved.serializer()))

        assertEquals(SignOut.Done, anna.signOut(deleteUnsent = true))
        assertEquals(SignOut.Done, anna.signOut())
        assertEquals(emptyList(), foldersNamedLike("emp-"))
    }

    /** Two quick taps on "Sign out", or an old session that is kept too long. */
    @Test
    fun signingOutAgainLeavesTheNextSignInAlone() = runTest {
        val old = open(ANNA)
        assertEquals(SignOut.Done, old.signOut())
        val next = open(ANNA)
        next.store.update("x", type) { "new" }
        assertEquals(SignOut.Done, old.signOut(deleteUnsent = true))
        assertEquals("new", next.store.read("x", type))
    }

    @Serializable
    private class Saved(val unsent: Unsent)

    private fun foldersNamedLike(start: String): List<String> {
        fun all(at: Path): List<Path> = SystemFileSystem.list(at)
            .flatMap { if (SystemFileSystem.metadataOrNull(it)?.isDirectory == true) all(it) + it else emptyList() }
        return all(path).map { it.name }.filter { it != "_" }.map { it.hexToByteArray().decodeToString() }.filter { it.startsWith(start) }
    }

    @Test
    fun cleansEveryonesFoldersButNotTheAppsOwn() = runTest {
        val path = Path(SystemTemporaryDirectory, "sdk-${IdempotencyKey.random()}")
        fun session(person: Person) = TraceSource(TraceSourceConfig("https://a.example.com", DataMode.Test), StorageFolder("$path")) { error("no call here") }.session(person)
        session(ANNA).store.saveBytes("old", ByteArray(3))
        session(ANNA).store.saveBytes("new", ByteArray(3))
        val own = Path(Path(path, "app-files"), "old")
        SystemFileSystem.createDirectories(own.parent!!)
        SystemFileSystem.sink(own).close()
        session(NOOR).store.deleteEveryonesFiles { it == "old" }
        assertNull(session(ANNA).store.readBytes("old"))
        assertEquals(3, session(ANNA).store.readBytes("new")?.size)
        assertTrue(SystemFileSystem.exists(own))
    }

    @Test
    fun aFileThatCannotBeReadCountsAsNothing() = runTest {
        val store = open(ANNA).store
        store.update("x", type) { "text" }
        assertNull(store.read("x", Int.serializer()))
    }

    /** Counting it as nothing would write over clock times that are only here. */
    @Test
    fun aFileThePhoneWillNotOpenIsAnErrorAndStays() = runTest {
        val store = open(ANNA).store
        store.update("y", type) { "text" }
        // A folder in its place, as the plainest thing that cannot be read.
        SystemFileSystem.createDirectories(Path(fileOf("y.json").parent!!, "x.json"))
        assertFailsWith<TraceSourceException.StorageFailed> { store.read("x", type) }
        var asked = false
        assertFailsWith<TraceSourceException.StorageFailed> { store.update("x", type) { asked = true; "new" } }
        assertTrue(!asked)
    }

    private fun fileOf(name: String, at: Path = path): Path = SystemFileSystem.list(at).firstNotNullOf {
        when {
            it.name == name -> it
            SystemFileSystem.metadataOrNull(it)?.isDirectory == true -> runCatching { fileOf(name, it) }.getOrNull()
            else -> null
        }
    }

    @Test
    fun oneSessionPerPerson() {
        val sdk = TraceSource(TraceSourceConfig("https://a.example.com", DataMode.Test), folder) { error("no call") }
        assertSame(sdk.session(ANNA), sdk.session(Person("hotel-12", "emp-101")))
    }
}
