package co.tracesource.sdk

import kotlinx.io.files.Path

/** The folder for offline copies. Each person at each customer gets their own folder in it. */
public class StorageFolder(private val path: String) {

    /** Names are hex, so an id can never step out of its folder or meet another id's folder. */
    internal fun folderFor(config: TraceSourceConfig, person: Person): Path {
        val parts = listOf(config.mode.name.lowercase(), config.baseUrl, person.customerId, person.userId)
        val folders = parts.flatMap { it.encodeToByteArray().toHexString().chunked(MAX_NAME) + SEPARATOR }
        return Path(path, *folders.toTypedArray())
    }

    private companion object {
        const val MAX_NAME = 200
        const val SEPARATOR = "_"
    }
}
