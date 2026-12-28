package co.tracesource.sdk.tracesight.testing

import co.tracesource.sdk.tracesight.picture.Box
import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.picture.RetakeReason
import co.tracesource.sdk.tracesight.picture.readUpright
import co.tracesource.sdk.tracesight.picture.retakeReason
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

public class FakeAnswer(public val status: Int, public val data: JsonObject)

/** [field] is the part of the request that is wrong, with its own code. */
public class FakeRefusal(public val status: Int, public val code: String, public val field: Pair<String, String>? = null) : Exception(code)

/**
 * The calls of openapi/tracesight.yaml and its photo storage, in memory. **It inspects nothing.** The item ids `test-pass`,
 * `test-fail`, `test-review` and `test-retake` give that result, as in the contract, and on [TEST_PRODUCT] every other
 * one gives a review. Any other photo is measured for light, shine, place and blur, and then always needs a person,
 * because there is no engine here to judge it.
 *
 * It has no lock: call it from one thread at a time.
 *
 * @param address where [put] and [get] can be reached; an id is added to it.
 */
public class FakeTraceSight(private val address: () -> String, private val clock: Clock = Clock.System) {
    /** How many times a new check is read before it is finished. 0: at once. */
    public var looksBeforeResult: Int = 0

    /** False: the camera answer has no good photo. */
    public var sendsGoodPhoto: Boolean = true

    /** The next link or upload address has already run out. */
    public var nextLinkIsTooOld: Boolean = false

    /** The newest photo that reached storage. */
    public var newestPhoto: ByteArray? = null
        private set
    public val checksMade: Int get() = checks.size

    private data class Product(val customerId: String, val id: String)
    private class Made(
        val id: String, val product: Product, val itemId: String?, val replaces: String?, val result: String, val reason: String?,
        val photo: ByteArray, val at: Instant, var looksLeft: Int, var decision: JsonObject? = null,
    )
    private class Link(val until: Instant, val photo: () -> ByteArray?)
    private class Upload(val customerId: String, val userId: String, var jpeg: ByteArray? = null, var isUsed: Boolean = false)

    private val products = mutableMapOf<Product, Boolean>()
    private val checks = mutableListOf<Made>()
    private val uploads = mutableMapOf<String, Upload>()
    private val links = mutableMapOf<String, Link>()
    private var numbers = 0

    private val goodPhoto by lazy { DrawnItem().jpeg() }

    public fun addProduct(customerId: String, productId: String, hasVersionInUse: Boolean = true) {
        products[Product(customerId, productId)] = hasVersionInUse
    }

    /** Runs one call by its `operationId`. @throws FakeRefusal when the server would say no. */
    public fun run(operation: String, customerId: String, userId: String, path: Map<String, String>, body: JsonObject): FakeAnswer {
        if (operation == "createTraceSightUpload") return FakeAnswer(201, newUpload(customerId, userId))
        val product = Product(customerId, path.getValue("productId"))
        val hasVersion = products[product] ?: missing()
        fun check() = checks.find { it.id == path["checkId"] && it.product == product } ?: missing()
        return when (operation) {
            "getTraceSightCamera" -> if (hasVersion) FakeAnswer(200, camera()) else throw FakeRefusal(409, "NO_VERSION_IN_USE")
            "createTraceSightCheck" -> made(newCheck(product, userId, body))
            "listTraceSightChecks" -> FakeAnswer(200, waiting(product))
            "getTraceSightCheck" -> check().let { if (it.looksLeft > 0) it.looksLeft--; FakeAnswer(200, json(it)) }
            "decideTraceSightCheck" -> check().let { decide(it, userId, body); FakeAnswer(200, json(it)) }
            else -> throw FakeRefusal(500, "FAKE_GAP")
        }
    }

    /** For a key that was used before, with its [first] answer: the same upload with a new address, or the check as it is now. */
    public fun again(first: FakeAnswer): FakeAnswer {
        first.data.text("uploadId")?.let { id ->
            if (uploads[id]?.isUsed != false) uploadIsGone()
            return FakeAnswer(first.status, json(id))
        }
        val check = checks.find { it.id == first.data.text("checkId") } ?: return first
        return if (first.status == 200) FakeAnswer(200, json(check)) else made(check)
    }

    private fun made(check: Made) = FakeAnswer(if (check.looksLeft > 0) 202 else 201, json(check))

    /** Photo storage. Answers with a status. */
    public fun put(id: String, contentType: String?, bytes: ByteArray): Int {
        val upload = uploads[id]
        if (upload == null || !works(id) || contentType != JPEG) return 403
        upload.jpeg = bytes
        newestPhoto = bytes
        return 200
    }

    /** Null when the link is unknown or has run out. */
    public fun get(id: String): ByteArray? = links[id]?.takeIf { works(id) }?.photo()

    private fun works(id: String) = links[id]?.let { clock.now() < it.until } == true

    private fun newLink(id: String, photo: () -> ByteArray?): JsonObject {
        val until = if (nextLinkIsTooOld) clock.now() else clock.now() + LINK_WORKS
        nextLinkIsTooOld = false
        links[id] = Link(until, photo)
        return buildJsonObject { put("url", address() + id); put("expiresAt", until.toString()) }
    }

    private fun newId(kind: String) = "${kind}_${++numbers}"
    private fun missing(): Nothing = throw FakeRefusal(404, "NOT_FOUND")

    private fun newUpload(customerId: String, userId: String): JsonObject {
        val id = newId("upl")
        uploads[id] = Upload(customerId, userId)
        return json(id)
    }

    private fun json(uploadId: String) = JsonObject(
        newLink(uploadId) { null } + buildJsonObject {
            put("uploadId", uploadId)
            put("method", "PUT")
            putJsonObject("headers") { put("Content-Type", JPEG) }
        },
    )

    private fun uploadIsGone(): Nothing = throw FakeRefusal(422, "VALIDATION_FAILED", "photo" to "UPLOAD_NOT_FOUND")

    /** One upload makes one check, for the person who sent it. */
    private fun take(upload: Upload?, product: Product, userId: String): ByteArray {
        if (upload == null || upload.isUsed || upload.customerId != product.customerId || upload.userId != userId) uploadIsGone()
        val jpeg = upload.jpeg ?: uploadIsGone()
        upload.isUsed = true
        upload.jpeg = null
        return jpeg
    }

    private fun newCheck(product: Product, userId: String, body: JsonObject): Made {
        val jpeg = take(uploads[body.text("photo")], product, userId)
        val itemId = body.text("itemId")
        val fixed = itemId?.takeIf { it in FIXED }?.removePrefix("test-") ?: "review".takeIf { product.id == TEST_PRODUCT }
        val reason = if (fixed == null) whyNot(jpeg) else "alignment".takeIf { fixed == "retake" }
        val result = fixed ?: if (reason == null) "review" else "retake"
        return Made(newId("chk"), product, itemId, body.text("replaces"), result, reason, jpeg, clock.now(), looksBeforeResult).also { checks += it }
    }

    private fun whyNot(jpeg: ByteArray): String? {
        if (sizeOf(jpeg) != DrawnItem.SIZE) return "wrong_size"
        val pixels = readUpright(RawPhoto(jpeg, turn = 0), DrawnItem.SIZE) ?: return "unreadable"
        return when (retakeReason(pixels, DrawnItem.LIMITS)) {
            null -> null
            RetakeReason.Exposure -> "exposure"
            RetakeReason.Glare -> "glare"
            RetakeReason.Framing -> "framing"
            else -> "blur"
        }
    }

    private fun decide(check: Made, userId: String, body: JsonObject) {
        if (body.containsKey("decidedBy")) throw FakeRefusal(422, "VALIDATION_FAILED", "decidedBy" to "NOT_ALLOWED")
        if (check.decision != null) throw FakeRefusal(409, "CHECK_ALREADY_DECIDED")
        if (check.looksLeft > 0 || check.result == "retake") throw FakeRefusal(409, "CHECK_CANNOT_BE_DECIDED")
        check.decision = buildJsonObject {
            put("decision", body.text("decision"))
            put("decidedBy", userId)
            put("decidedAt", clock.now().toString())
            put("note", body.text("note"))
        }
    }

    private fun waiting(product: Product) = buildJsonObject {
        putJsonArray("items") {
            checks.filter { it.product == product && it.result == "review" && it.decision == null }.asReversed().forEach { add(summary(it)) }
        }
        put("nextCursor", JsonNull)
    }

    private fun camera() = buildJsonObject {
        put("version", 1)
        putJsonObject("photoSize") { put("width", DrawnItem.SIZE.width); put("height", DrawnItem.SIZE.height) }
        putJsonObject("limits") {
            with(DrawnItem.LIMITS) {
                put("blurMinVariance", blurMinVariance); put("glareLevel", glareLevel); put("glareMaxShare", glareMaxShare)
                put("exposureMin", exposureMin); put("exposureMax", exposureMax); put("framingContrast", framingContrast)
                put("framingMinMargin", framingMinMargin); put("framingMinIou", framingMinIou)
                put("guide", box(guide!!))
            }
        }
        put("goodPhoto", if (sendsGoodPhoto) newLink(newId("good")) { goodPhoto } else JsonNull)
    }

    private fun summary(check: Made) = buildJsonObject {
        val isDone = check.looksLeft == 0
        put("checkId", check.id)
        put("productId", check.product.id)
        put("version", 1)
        put("itemId", check.itemId)
        put("status", if (isDone) "completed" else "running")
        put("result", check.result.takeIf { isDone })
        put("finalResult", check.decision?.text("decision") ?: check.result.takeIf { isDone && it in listOf("pass", "fail") })
        put("mode", "test")
        put("createdAt", check.at.toString())
        put("finishedAt", check.at.toString().takeIf { isDone })
    }

    private fun json(check: Made) = JsonObject(
        summary(check) + buildJsonObject {
            val isDone = check.looksLeft == 0
            putJsonArray("regions") { if (isDone && check.result != "retake") regionsFor(check.result).forEach(::add) }
            put("retake", check.reason?.takeIf { isDone }?.let { buildJsonObject { put("reason", it); put("message", "Take it again.") } } ?: JsonNull)
            put("decision", check.decision ?: JsonNull)
            put("replaces", check.replaces)
            put("earlierChecks", check.itemId?.let { earlier(check) } ?: JsonNull)
            put("photo", newLink(newId("photo")) { check.photo })
            put("failure", JsonNull)
        },
    )

    private fun earlier(check: Made) = buildJsonObject {
        val before = checks.takeWhile { it !== check }.filter { it.product == check.product && it.itemId == check.itemId && it.looksLeft == 0 }
        listOf("fail", "review").forEach { result -> put(result, before.count { it.result == result }) }
    }

    public companion object {
        /** With a test key it is there for every customer. */
        public const val TEST_PRODUCT: String = "test-product"
        private const val JPEG = "image/jpeg"
        private val LINK_WORKS = 5.minutes
        private val FIXED = setOf("test-pass", "test-fail", "test-review", "test-retake")
    }
}

private fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.contentOrNull

private fun box(box: Box) = buildJsonObject {
    put("x", box.x); put("y", box.y); put("width", box.width); put("height", box.height)
}

private fun region(id: String, name: String, place: Box, result: String = "pass", reason: String = "as_expected") = buildJsonObject {
    put("regionId", id); put("name", name); put("result", result); put("reason", reason); put("message", "Made up.")
    put("box", box(place)); put("expected", JsonNull); put("seen", JsonNull)
}

private fun regionsFor(result: String): List<JsonObject> = listOf(
    region("lid", "Lid", DrawnItem.LID),
    if (result == "fail") region("label", "Label", DrawnItem.LABEL, "fail", "not_found") else region("label", "Label", DrawnItem.LABEL),
    region("left-clip", "Left clip", DrawnItem.LEFT_CLIP),
    if (result == "pass") region("right-clip", "Right clip", DrawnItem.RIGHT_CLIP) else region("right-clip", "Right clip", DrawnItem.RIGHT_CLIP, "unsure", "cannot_see"),
)

/** From the JPEG's own frame header. */
private fun sizeOf(jpeg: ByteArray): PhotoSize? {
    fun at(index: Int) = jpeg[index].toInt() and 0xFF
    var next = 2
    while (next + 9 < jpeg.size && at(next) == 0xFF) {
        val marker = at(next + 1)
        if (marker in 0xC0..0xC2) return PhotoSize(at(next + 7) * 256 + at(next + 8), at(next + 5) * 256 + at(next + 6))
        next += 2 + at(next + 2) * 256 + at(next + 3)
    }
    return null
}
