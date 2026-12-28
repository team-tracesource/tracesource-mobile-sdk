package co.tracesource.sdk

import co.tracesource.sdk.internal.SessionStore
import kotlinx.io.files.Path

/** The folder for offline copies. Each person at each customer gets their own folder in it. */
public class StorageFolder(private val path: String) {

    internal fun storeFor(config: TraceSourceConfig, person: Person) =
        SessionStore(folderFor(config, person), root = Path(path))

    /** Names are hex, so an id can never step out of its folder or meet another id's folder. */
    private fun folderFor(config: TraceSourceConfig, person: Person): Path {
        val parts = listOf(config.mode.name.lowercase(), config.baseUrl, person.customerId, person.userId)
        val folders = parts.flatMap { it.encodeToByteArray().toHexString().chunked(MAX_NAME) + SEPARATOR }
        return Path(path, *folders.toTypedArray())
    }

    internal companion object {
        private const val MAX_NAME = 200
        private const val SEPARATOR = "_"
        private val NAME = Regex("_|([0-9a-f]{2})+")

        internal fun isOurs(folder: String) = NAME.matches(folder)
    }
}
