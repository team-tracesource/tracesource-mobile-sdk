package co.tracesource.sdk.tracesight

import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.tracesight.picture.Box
import co.tracesource.sdk.tracesight.picture.CameraLimits
import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.RetakeReason
import kotlin.time.Instant

// Every constructor here is internal: only an answer from the server can make one, so a result is never made up on the phone.

/** What the camera needs to know about a product. */
public class SightCamera internal constructor(
    public val productId: String,
    public val version: Int,
    public val photoSize: PhotoSize,
    public val limits: CameraLimits,
    /** A short-lived link to the good photo, for the faint outline. */
    internal val goodPhotoUrl: String?,
)

/** What TraceSight said. [Unknown] is a value newer than this SDK: treat it as "a person must look". */
public enum class CheckResult { Pass, Fail, Review, Retake, Unknown }

public enum class CheckStatus { Running, Completed, Failed }

public enum class Decision { Pass, Fail }

/** Never a pass when it is not sure, or when this SDK does not know the word. */
public enum class RegionResult { Pass, Fail, Unsure }

public enum class RegionReason {
    AsExpected, WrongColour, NotLikeGoodPhoto, UpsideDown, OutOfPlace, WrongPosition, CannotSee, NotFound, NotSure,
}

public class CheckedRegion internal constructor(
    public val id: String,
    public val name: String,
    public val result: RegionResult,
    /** Null when this SDK does not know the reason: use [result]. */
    public val reason: RegionReason?,
    public val box: Box,
    /** Colours in order, or one label. Empty when there is nothing to read. A null could not be read. */
    public val expected: List<String?>,
    public val seen: List<String?>,
)

public class DecisionMade internal constructor(
    public val decision: Decision,
    /** The person, or null when your server did not say. */
    public val decidedBy: String?,
    public val decidedAt: Instant,
    public val note: String?,
)

/** One line of a list of checks. */
public class CheckSummary internal constructor(
    public val id: String,
    public val productId: String,
    public val version: Int,
    public val itemId: String?,
    public val status: CheckStatus,
    /** It never changes. Null until completed. */
    public val result: CheckResult?,
    /** The one to act on. Null while a person must look, and for a retake. */
    public val finalResult: Decision?,
    /** Made with test data. */
    public val isTest: Boolean,
    public val createdAt: Instant,
)

/** Checks of the same item before this one. A pass after these may only mean that someone tried until it passed. */
@ConsistentCopyVisibility
public data class EarlierChecks internal constructor(val fail: Int, val review: Int)

public class Check internal constructor(
    public val summary: CheckSummary,
    public val regions: List<CheckedRegion>,
    public val retake: RetakeReason?,
    public val decision: DecisionMade?,
    /** The check this one replaces. */
    public val replaces: String?,
    /** Null without an item id, or when there were none that failed or needed a person. */
    public val earlierChecks: EarlierChecks?,
    internal val photoUrl: String?,
) {
    public val id: String get() = summary.id
    public val result: CheckResult? get() = summary.result
    public val finalResult: Decision? get() = summary.finalResult

    /** Everything that is not right, wrong ones first. */
    public val notRight: List<CheckedRegion> get() =
        regions.filter { it.result == RegionResult.Fail } + regions.filter { it.result == RegionResult.Unsure }

    /** TraceSight is not sure, and nobody has decided. */
    public val needsPerson: Boolean get() = finalResult == null && (result == CheckResult.Review || result == CheckResult.Unknown)
}

/** What happened to a photo. A photo the server refused for good is an exception instead. */
public sealed interface CheckDelivery {
    public class Done internal constructor(public val check: Check) : CheckDelivery

    /** Not sent. It is saved on this phone; [TraceSightClient.sendWaiting] tries again. */
    public class Waiting internal constructor(public val reason: TraceSourceException) : CheckDelivery

    /** The server has the photo, but its answer took too long. [TraceSightClient.sendWaiting] reads it. */
    public data object StillChecking : CheckDelivery

    /** TraceSight broke. It says nothing about the item. */
    public data object Failed : CheckDelivery

    /** It waited [TraceSightClient.DAYS_KEPT] days, so it was deleted from this phone. */
    public data object Expired : CheckDelivery
}

/** What [TraceSightClient.sendWaiting] did. */
public class SentPhotos internal constructor(public val checks: List<Check>, public val refused: List<RefusedPhoto>)

/** The server will never take this photo, so it was deleted. */
public class RefusedPhoto internal constructor(
    public val productId: String,
    public val itemId: String?,
    public val error: TraceSourceException,
)

/** Photos on this phone that the server does not have. */
@ConsistentCopyVisibility
public data class PhotoStatus internal constructor(
    val waiting: Int,
    /**
     * Deleted because nobody could send them within [TraceSightClient.DAYS_KEPT] days. Tell the person,
     * then call [TraceSightClient.dismissExpired]. It survives a restart.
     */
    val expired: Int,
)
