package co.tracesource.sdk

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Marks one action, so sending it twice does it once.
 *
 * The SDK keeps the same key across its own retries. If a call fails and the person taps again,
 * pass the same key to be sure it is not done twice. The server remembers a phone's keys for 8 days.
 */
public class IdempotencyKey(public val value: String) {
    init {
        require(value.length in 8..100 && value.all { it in '!'..'~' }) { "A key has 8 to 100 plain characters." }
    }

    override fun equals(other: Any?): Boolean = other is IdempotencyKey && other.value == value
    override fun hashCode(): Int = value.hashCode()
    override fun toString(): String = value

    public companion object {
        @OptIn(ExperimentalUuidApi::class)
        public fun random(): IdempotencyKey = IdempotencyKey(Uuid.random().toString())
    }
}
