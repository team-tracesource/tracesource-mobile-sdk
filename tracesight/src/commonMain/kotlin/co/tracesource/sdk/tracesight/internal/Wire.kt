package co.tracesource.sdk.tracesight.internal

import co.tracesource.sdk.Page
import co.tracesource.sdk.tracesight.Check
import co.tracesource.sdk.tracesight.CheckResult
import co.tracesource.sdk.tracesight.CheckStatus
import co.tracesource.sdk.tracesight.CheckSummary
import co.tracesource.sdk.tracesight.CheckedRegion
import co.tracesource.sdk.tracesight.Decision
import co.tracesource.sdk.tracesight.DecisionMade
import co.tracesource.sdk.tracesight.EarlierChecks
import co.tracesource.sdk.tracesight.RegionReason
import co.tracesource.sdk.tracesight.RegionResult
import co.tracesource.sdk.tracesight.SightCamera
import co.tracesource.sdk.tracesight.picture.Box
import co.tracesource.sdk.tracesight.picture.CameraLimits
import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.Pixels
import co.tracesource.sdk.tracesight.picture.RetakeReason
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// The Api's JSON as it is in openapi/tracesight.yaml. Words stay text here, so a new one cannot break reading.

@Serializable internal class WireUpload(val uploadId: String, val url: String, val headers: Map<String, String>)

@Serializable internal class WireBox(val x: Double, val y: Double, val width: Double, val height: Double) {
    /** Kept inside the photo. */
    fun read(): Box {
        val (left, top) = x.coerceIn(0.0, 1.0) to y.coerceIn(0.0, 1.0)
        return Box(left, top, width.coerceIn(0.0, 1 - left), height.coerceIn(0.0, 1 - top))
    }
}
/** Not trusted for longer than it works: a refusal, not the phone's own clock, says that it has run out. */
@Serializable internal class WireLink(val url: String, val expiresAt: Instant)

@Serializable internal class WireCamera(val version: Int, val photoSize: Size, val limits: Limits, val goodPhoto: WireLink? = null) {
    @Serializable class Size(val width: Int, val height: Int) {
        // As in the contract. Any other is a broken answer, and must not reach the picture code.
        init { require(width in SIDES && height in SIDES) }
    }
    @Serializable class Limits(
        val blurMinVariance: Double, val glareLevel: Int, val glareMaxShare: Double, val exposureMin: Int, val exposureMax: Int,
        val framingContrast: Int, val framingMinMargin: Double, val framingMinIou: Double, val guide: WireBox? = null,
    )

    fun read(productId: String) = SightCamera(
        productId, version, PhotoSize(photoSize.width, photoSize.height),
        with(limits) {
            CameraLimits(blurMinVariance, glareLevel, glareMaxShare, exposureMin, exposureMax, framingContrast, framingMinMargin, framingMinIou, guide?.read())
        },
        goodPhoto?.url,
    )
}

@Serializable internal class WireRegion(
    val regionId: String, val name: String, val result: String, val reason: String, val box: WireBox,
    val expected: JsonElement = JsonNull, val seen: JsonElement = JsonNull,
) {
    fun read() = CheckedRegion(
        regionId, name, REGION_RESULTS[result] ?: RegionResult.Unsure, REGION_REASONS[reason], box.read(), readingOf(expected), readingOf(seen),
    )
}
@Serializable internal class WireRetake(val reason: String)
@Serializable internal class WireDecision(val decision: String, val decidedBy: String? = null, val decidedAt: Instant, val note: String? = null)
@Serializable internal class WireEarlier(val fail: Int, val review: Int)

@Serializable internal class WireCheck(
    val checkId: String, val productId: String, val version: Int, val itemId: String? = null, val status: String,
    val result: String? = null, val finalResult: String? = null, val mode: String, val createdAt: Instant,
    val regions: List<WireRegion> = emptyList(), val retake: WireRetake? = null, val decision: WireDecision? = null,
    val replaces: String? = null, val earlierChecks: WireEarlier? = null, val photo: WireLink? = null,
) {
    fun summary() = CheckSummary(
        checkId, productId, version, itemId, STATUSES[status] ?: CheckStatus.Running,
        result?.let { RESULTS[it] ?: CheckResult.Unknown }, finalResult?.let(DECISIONS::get), mode != "live", createdAt,
    )
    fun read() = Check(
        summary(), regions.map { it.read() }, retake?.let { RETAKES[it.reason] ?: RetakeReason.Other },
        decision?.let { made -> DECISIONS[made.decision]?.let { DecisionMade(it, made.decidedBy, made.decidedAt, made.note) } },
        replaces, earlierChecks?.let { EarlierChecks(it.fail, it.review) }?.takeIf { it.fail + it.review > 0 }, photo?.url,
    )
}
@Serializable internal class WireCheckPage(val items: List<WireCheck>, val nextCursor: String? = null) {
    fun read() = Page(items.map { it.summary() }, nextCursor)
}

private fun readingOf(value: JsonElement): List<String?> = when (value) {
    is JsonArray -> value.map { (it as? JsonPrimitive)?.contentOrNull }
    is JsonPrimitive -> listOfNotNull(value.contentOrNull)
    else -> emptyList()
}

private val SIDES = Pixels.MIN_SIDE..2048

internal val DECISIONS = mapOf("pass" to Decision.Pass, "fail" to Decision.Fail)
internal val Decision.word get() = DECISIONS.entries.first { it.value == this }.key

private val STATUSES = mapOf("running" to CheckStatus.Running, "completed" to CheckStatus.Completed, "failed" to CheckStatus.Failed)
private val RESULTS = mapOf("pass" to CheckResult.Pass, "fail" to CheckResult.Fail, "review" to CheckResult.Review, "retake" to CheckResult.Retake)
private val REGION_RESULTS = mapOf("pass" to RegionResult.Pass, "fail" to RegionResult.Fail, "unsure" to RegionResult.Unsure)
private val REGION_REASONS = mapOf(
    "as_expected" to RegionReason.AsExpected, "wrong_colour" to RegionReason.WrongColour,
    "not_like_good_photo" to RegionReason.NotLikeGoodPhoto, "upside_down" to RegionReason.UpsideDown,
    "out_of_place" to RegionReason.OutOfPlace, "wrong_position" to RegionReason.WrongPosition,
    "cannot_see" to RegionReason.CannotSee, "not_found" to RegionReason.NotFound, "not_sure" to RegionReason.NotSure,
)
private val RETAKES = mapOf(
    "unreadable" to RetakeReason.Unreadable, "wrong_size" to RetakeReason.WrongSize, "exposure" to RetakeReason.Exposure,
    "glare" to RetakeReason.Glare, "blur" to RetakeReason.Blur, "framing" to RetakeReason.Framing, "alignment" to RetakeReason.Alignment,
)
