package co.tracesource.sdk.internal

import co.tracesource.sdk.InternalTraceSourceApi
import co.tracesource.sdk.SignOut
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TraceSourceException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.Sink
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.KSerializer

/** Small JSON files, and photos, for one person at one customer. */
@InternalTraceSourceApi
public class SessionStore internal constructor(private val folder: Path, private val root: Path) {
    internal var isClosed = false
        private set
    private var isEmptied = false

    /**
     * A file that is missing or makes no sense counts as nothing saved. One that the phone will not open now is an
     * error: taken for nothing, it would be written over.
     */
    public suspend fun <T : Any> read(name: String, type: KSerializer<T>): T? = locked { load(name, type) }

    /**
     * Reads, changes and writes in one step. Returning `null` from [change] deletes the file. [onSaved] is called
     * inside that step, so whoever follows the file sees the changes in order.
     */
    public suspend fun <T : Any> update(
        name: String, type: KSerializer<T>, onSaved: (T?) -> Unit = {}, change: (T?) -> T?,
    ): T? = locked {
        val old = load(name, type)
        val new = change(old)
        when {
            new == null -> SystemFileSystem.delete(file(name), mustExist = false)
            new != old -> write("$name.json") { it.writeString(ApiClient.json.encodeToString(type, new)) }
        }
        onSaved(new)
        new
    }

    public suspend fun readBytes(name: String): ByteArray? = locked {
        try {
            SystemFileSystem.source(Path(folder, name)).buffered().use { it.readByteArray() }
        } catch (_: IOException) {
            null
        }
    }

    public suspend fun saveBytes(name: String, bytes: ByteArray): Unit = locked { write(name) { it.write(bytes) } }

    /** Also sees files that a crash left half written. */
    public suspend fun deleteFiles(which: (name: String) -> Boolean): Unit = locked {
        if (SystemFileSystem.exists(folder)) {
            SystemFileSystem.list(folder).filter { which(it.name) }.forEach { SystemFileSystem.delete(it, mustExist = false) }
        }
    }

    /** The same in the folder of everyone who ever signed in on this phone: they may never come back. */
    public suspend fun deleteEveryonesFiles(which: (name: String) -> Boolean): Unit = locked { deleteBelow(root, which) }

    /** Only goes into folders with names like ours: the app may keep its own files beside them. */
    private fun deleteBelow(path: Path, which: (String) -> Boolean) {
        if (!SystemFileSystem.exists(path)) return
        SystemFileSystem.list(path).forEach {
            when {
                SystemFileSystem.metadataOrNull(it)?.isDirectory == true -> if (StorageFolder.isOurs(it.name)) deleteBelow(it, which)
                which(it.name) -> SystemFileSystem.delete(it, mustExist = false)
            }
        }
    }

    /**
     * Closes for good and deletes everything, unless something was not sent. One step, so no tap can slip in between.
     * It deletes only once: the same person may have signed in again since.
     */
    internal suspend fun close(evenIfUnsent: Boolean): SignOut.Waiting? = locked(evenIfClosed = true) {
        val waiting = if (isClosed || evenIfUnsent) null else waiting()
        if (waiting == null) {
            isClosed = true
            if (!isEmptied) deleteAll()
            isEmptied = true
        }
        waiting
    }

    private fun waiting(): SignOut.Waiting? {
        val (clock, photos) = UnsentFile.entries.map { parse(readText(it.title), HasUnsent.serializer())?.unsent ?: Unsent() }
        return if (clock == Unsent() && photos == Unsent()) null else SignOut.Waiting(clock.waiting, clock.refused, photos.waiting)
    }

    private fun deleteAll() {
        deleteTree(folder)
        // The folders above are named after the person's id, so they go too, unless someone else is in them.
        var above = folder.parent
        while (above != null && above != root && SystemFileSystem.exists(above) && SystemFileSystem.list(above).isEmpty()) {
            SystemFileSystem.delete(above)
            above = above.parent
        }
    }

    private fun <T : Any> load(name: String, type: KSerializer<T>): T? = parse(readText(name), type)

    private fun readText(name: String): String? =
        if (SystemFileSystem.exists(file(name))) SystemFileSystem.source(file(name)).buffered().use { it.readString() } else null

    private fun <T : Any> parse(text: String?, type: KSerializer<T>): T? = try {
        text?.let { ApiClient.json.decodeFromString(type, it) }
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Writes beside the old file and swaps, so a crash half-way keeps the old one. */
    private fun write(name: String, content: (Sink) -> Unit) {
        SystemFileSystem.createDirectories(folder)
        val draft = Path(folder, "$name.new")
        SystemFileSystem.sink(draft).buffered().use(content)
        SystemFileSystem.atomicMove(draft, Path(folder, name))
    }

    private fun deleteTree(path: Path) {
        if (!SystemFileSystem.exists(path)) return
        if (SystemFileSystem.metadataOrNull(path)?.isDirectory == true) {
            SystemFileSystem.list(path).forEach(::deleteTree)
        }
        SystemFileSystem.delete(path, mustExist = false)
    }

    private fun file(name: String) = Path(folder, "$name.json")

    /** Not cancellable: a saved clock-in must not depend on the screen staying open. */
    private suspend fun <T> locked(evenIfClosed: Boolean = false, block: () -> T): T =
        withContext(NonCancellable + fileDispatcher) {
            LOCK.withLock {
                if (isClosed && !evenIfClosed) throw TraceSourceException.SignedOut()
                try {
                    block()
                } catch (_: IOException) {
                    throw TraceSourceException.StorageFailed()
                }
            }
        }

    private companion object {
        // One for the whole app: two TraceSource objects may point at the same files.
        val LOCK = Mutex()
    }
}
