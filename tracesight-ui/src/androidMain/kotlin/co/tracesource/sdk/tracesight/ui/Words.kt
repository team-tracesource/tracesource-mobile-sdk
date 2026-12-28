package co.tracesource.sdk.tracesight.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import co.tracesource.sdk.tracesight.CheckedRegion
import co.tracesource.sdk.tracesight.RegionReason
import co.tracesource.sdk.tracesight.RegionResult
import co.tracesource.sdk.tracesight.flow.SightProblem
import co.tracesource.sdk.tracesight.picture.Hint
import co.tracesource.sdk.tracesight.picture.RetakeReason

@Composable
internal fun Hint.text(): String = stringResource(
    when (this) {
        Hint.TooDark -> R.string.tracesource_sight_hint_too_dark
        Hint.TooBright -> R.string.tracesource_sight_hint_too_bright
        Hint.Shine -> R.string.tracesource_sight_hint_shine
        Hint.MoveCloser -> R.string.tracesource_sight_hint_closer
        Hint.MoveBack -> R.string.tracesource_sight_hint_back
        Hint.MoveIntoFrame -> R.string.tracesource_sight_hint_into_frame
        Hint.HoldSteady -> R.string.tracesource_sight_hint_hold_still
    },
)

@Composable
internal fun RetakeReason.text(): String = stringResource(
    when (this) {
        RetakeReason.Blur -> R.string.tracesource_sight_retake_blur
        RetakeReason.Exposure -> R.string.tracesource_sight_retake_light
        RetakeReason.Glare -> R.string.tracesource_sight_retake_shine
        RetakeReason.Framing -> R.string.tracesource_sight_retake_frame
        RetakeReason.Alignment -> R.string.tracesource_sight_retake_line_up
        RetakeReason.WrongSize, RetakeReason.Unreadable, RetakeReason.Other -> R.string.tracesource_sight_retake_other
    },
)

/** What is wrong with a region, in a few words. */
@Composable
internal fun CheckedRegion.said(): String = stringResource(
    when (reason) {
        RegionReason.WrongColour -> R.string.tracesource_sight_wrong_colour
        RegionReason.NotLikeGoodPhoto -> R.string.tracesource_sight_looks_different
        RegionReason.UpsideDown -> R.string.tracesource_sight_upside_down
        RegionReason.OutOfPlace -> R.string.tracesource_sight_out_of_place
        RegionReason.WrongPosition -> R.string.tracesource_sight_wrong_position
        RegionReason.CannotSee -> R.string.tracesource_sight_cannot_see
        RegionReason.NotFound -> R.string.tracesource_sight_not_found
        RegionReason.AsExpected, RegionReason.NotSure, null -> when (result) {
            RegionResult.Pass -> R.string.tracesource_sight_region_right
            RegionResult.Fail -> R.string.tracesource_sight_region_not_right
            RegionResult.Unsure -> R.string.tracesource_sight_region_not_sure
        }
    },
)

/** "brown, white → white, brown", or null when there was nothing to read. */
internal fun CheckedRegion.reading(): String? {
    if (expected.isEmpty()) return null
    fun List<String?>.said() = joinToString { it ?: "?" }.ifEmpty { "?" }
    return "${expected.said()} → ${seen.said()}"
}

@Composable
internal fun SightProblem.text(): String = stringResource(
    when (this) {
        SightProblem.Offline -> R.string.tracesource_sight_offline
        SightProblem.Busy -> R.string.tracesource_sight_busy
        SightProblem.SignInNeeded -> R.string.tracesource_sight_sign_in
        SightProblem.StillChecking -> R.string.tracesource_sight_still_looking
        SightProblem.NotAllowed -> R.string.tracesource_sight_not_allowed
        SightProblem.NotFound -> R.string.tracesource_sight_not_here
        SightProblem.NotReady -> R.string.tracesource_sight_not_ready
        SightProblem.PhoneFull -> R.string.tracesource_sight_phone_full
        SightProblem.Expired -> R.string.tracesource_sight_waited_too_long
        SightProblem.Other -> R.string.tracesource_sight_did_not_work
    },
)
