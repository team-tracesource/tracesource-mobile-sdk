package co.tracesource.sdk

/** One page of a list. Pass [nextCursor] to get the next one; `null` means the end. */
public class Page<out T : Any> @InternalTraceSourceApi constructor(
    public val items: List<T>,
    public val nextCursor: String?,
)

/** Reads every page. Stops if a server repeats a cursor, so it can never loop for ever. */
@InternalTraceSourceApi
public suspend fun <T : Any> readAllPages(read: suspend (cursor: String?) -> Page<T>): List<T> {
    val items = mutableListOf<T>()
    val seen = mutableSetOf<String>()
    var cursor: String? = null
    do {
        val page = read(cursor)
        items += page.items
        cursor = page.nextCursor?.also { if (!seen.add(it)) throw TraceSourceException.UnexpectedAnswer(200, null) }
    } while (cursor != null)
    return items
}
