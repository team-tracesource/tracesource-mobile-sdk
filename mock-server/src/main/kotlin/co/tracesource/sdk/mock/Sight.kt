package co.tracesource.sdk.mock

import co.tracesource.sdk.tracesight.testing.DrawnItem
import co.tracesource.sdk.tracesight.testing.FakeRefusal
import co.tracesource.sdk.tracesight.testing.FakeTraceSight
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.Clock
import kotlin.time.toKotlinInstant

/** Puts [FakeTraceSight] behind the same address as the staff. It inspects nothing. */
class Sight(photoAddress: () -> String, clock: Clock) {
    val fake = FakeTraceSight(photoAddress, object : kotlin.time.Clock { override fun now() = clock.instant().toKotlinInstant() }).apply {
        addProduct(Staff.HOTEL, PRODUCT)
        addProduct(Staff.HOTEL, NOT_READY, hasVersionInUse = false)
    }

    fun run(operation: String, who: Who, path: Map<String, String>, body: JsonObject): Pair<Int, JsonElement> = try {
        fake.run(operation, who.customerId, who.userId, path, body).let { it.status to it.data }
    } catch (no: FakeRefusal) {
        throw Refusal(no.status, no.code, "The mock said no.", listOfNotNull(no.field?.let { (at, code) -> Problem(at, code, "This value is not allowed.") }))
    }

    /** A camera picture of the drawn item, for a phone or a Mac without a camera. */
    fun drawing(how: Map<String, String>): ByteArray =
        DrawnItem(light = how["light"]?.toDouble() ?: 1.0, right = how["right"]?.toDouble() ?: 0.0).jpeg()

    companion object {
        const val PRODUCT = "box-a"

        /** Nobody has turned on a version of this one. */
        const val NOT_READY = "box-b"

        /** The rest of the file has no behaviour for a person's token. */
        val CALLS = setOf(
            "createTraceSightUpload", "getTraceSightCamera", "createTraceSightCheck", "listTraceSightChecks", "getTraceSightCheck", "decideTraceSightCheck",
        )
    }
}
