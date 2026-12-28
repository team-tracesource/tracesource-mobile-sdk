package co.tracesource.sdk.tracesight.flow

import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.tracesight.Check
import co.tracesource.sdk.tracesight.CheckResult
import co.tracesource.sdk.tracesight.Decision
import co.tracesource.sdk.tracesight.ReadyPhoto
import co.tracesource.sdk.tracesight.SightCamera
import co.tracesource.sdk.tracesight.picture.Hint
import co.tracesource.sdk.tracesight.picture.Outline
import co.tracesource.sdk.tracesight.picture.RetakeReason


/** Where one check is. Draw one screen for each. */
public sealed interface CheckState {
    /** Reading the limits and opening the camera. */
    public data object Opening : CheckState

    public class NoCamera internal constructor(
        /** True: the person can allow it in the phone's settings. */
        public val needsPermission: Boolean,
    ) : CheckState

    /** It cannot start, e.g. nobody turned on a version yet. */
    public class CannotStart internal constructor(public val problem: SightProblem) : CheckState

    public class Aiming internal constructor(
        public val camera: SightCamera,
        public val outline: Outline?,
        public val hint: Hint?,
        /** Nothing to change for two looks. The server can still ask for a retake. */
        public val isReady: Boolean,
        /** Focus and exposure are held. */
        public val isLocked: Boolean,
    ) : CheckState

    /** The photo is being taken and measured. */
    public class Taking internal constructor(public val camera: SightCamera, public val outline: Outline?) : CheckState

    public class Retake internal constructor(
        public val reason: RetakeReason,
        /** The server's check, or null when the phone saw it first and sent nothing. */
        public val check: Check?,
    ) : CheckState

    public class Sending internal constructor(
        public val photo: ReadyPhoto,
        /** The Api has the photo and is looking at it. */
        public val isChecking: Boolean,
    ) : CheckState

    /** No result yet. The photo is saved on this phone, or the Api has it and is still looking. */
    public class NotThrough internal constructor(
        public val photo: ReadyPhoto,
        public val problem: SightProblem,
        /** False: this photo is gone, and a new one is needed. */
        public val canSendAgain: Boolean,
    ) : CheckState

    /** An answer from the server: right, wrong, or a person must look. */
    public class Finished internal constructor(
        public val check: Check,
        /** For drawing only. It is not on the disk any more. */
        public val photo: ByteArray?,
        /** The decision being saved now. */
        public val saving: Decision? = null,
        /** Why the last decision was not saved. */
        public val problem: SightProblem? = null,
    ) : CheckState
}

public enum class SightProblem {
    /** No connection. */
    Offline,
    Busy,

    /** The person must sign in to your app again. */
    SignInNeeded,

    /** The server has the photo, but its answer took too long. */
    StillChecking,

    /** This person may not do this. */
    NotAllowed,

    /** The product or the check is not there. */
    NotFound,

    /** Nobody has turned on a version of this product. */
    NotReady,

    /** The photo could not be saved on this phone. */
    PhoneFull,

    /** The photo waited too long and was deleted. */
    Expired,
    Other,
}

internal fun TraceSourceException.toProblem(): SightProblem = when (this) {
    is TraceSourceException.ConnectionFailed -> SightProblem.Offline
    is TraceSourceException.Busy -> SightProblem.Busy
    is TraceSourceException.TokenUnavailable, is TraceSourceException.NotSignedIn,
    is TraceSourceException.SignedOut, is TraceSourceException.WrongPerson, is TraceSourceException.WrongMode,
    -> SightProblem.SignInNeeded
    is TraceSourceException.NotAllowed -> SightProblem.NotAllowed
    is TraceSourceException.NotFound -> SightProblem.NotFound
    is TraceSourceException.StorageFailed -> SightProblem.PhoneFull
    is TraceSourceException.Conflict -> if (code == "NO_VERSION_IN_USE") SightProblem.NotReady else SightProblem.Other
    else -> SightProblem.Other
}

/** Nothing is on its way, so the camera can come back. */
internal val CheckState.isDone get() =
    this is CheckState.Retake || this is CheckState.NotThrough || this is CheckState.Finished && saving == null

internal sealed interface CheckEvent {
    data object Restarted : CheckEvent
    data object SignedOut : CheckEvent
    class CameraRefused(val needsPermission: Boolean) : CheckEvent
    class CouldNotStart(val problem: SightProblem) : CheckEvent
    class Opened(val camera: SightCamera, val outline: Outline?) : CheckEvent
    class Outlined(val outline: Outline) : CheckEvent
    class Aimed(val camera: SightCamera, val outline: Outline?) : CheckEvent
    class Looked(val hint: Hint?, val isReady: Boolean, val isLocked: Boolean) : CheckEvent
    data object Pressed : CheckEvent
    class PhotoRefused(val reason: RetakeReason) : CheckEvent
    class PhotoReady(val photo: ReadyPhoto) : CheckEvent
    data object Accepted : CheckEvent
    class NoResult(val problem: SightProblem, val canSendAgain: Boolean) : CheckEvent
    data object SentAgain : CheckEvent
    class Answered(val check: Check, val photo: ByteArray?) : CheckEvent
    class Deciding(val decision: Decision) : CheckEvent
    class NotDecided(val problem: SightProblem) : CheckEvent
}

/** The whole state machine. An event that does not fit where we are changes nothing, so a late answer cannot do harm. */
internal fun CheckState.after(event: CheckEvent): CheckState = when (event) {
    CheckEvent.Restarted -> CheckState.Opening
    CheckEvent.SignedOut -> CheckState.CannotStart(SightProblem.SignInNeeded)
    is CheckEvent.CameraRefused -> ifIs<CheckState.Opening> { CheckState.NoCamera(event.needsPermission) }
    is CheckEvent.CouldNotStart -> ifIs<CheckState.Opening> { CheckState.CannotStart(event.problem) }
    is CheckEvent.Opened -> ifIs<CheckState.Opening> { aiming(event.camera, event.outline) }
    is CheckEvent.Aimed -> if (isDone) aiming(event.camera, event.outline) else this
    is CheckEvent.Outlined -> ifIs<CheckState.Aiming> { CheckState.Aiming(it.camera, event.outline, it.hint, it.isReady, it.isLocked) }
    is CheckEvent.Looked -> ifIs<CheckState.Aiming> { CheckState.Aiming(it.camera, it.outline, event.hint, event.isReady, event.isLocked) }
    CheckEvent.Pressed -> ifIs<CheckState.Aiming> { CheckState.Taking(it.camera, it.outline) }
    is CheckEvent.PhotoRefused -> ifIs<CheckState.Taking> { CheckState.Retake(event.reason, check = null) }
    is CheckEvent.PhotoReady -> ifIs<CheckState.Taking> { CheckState.Sending(event.photo, isChecking = false) }
    CheckEvent.Accepted -> ifIs<CheckState.Sending> { CheckState.Sending(it.photo, isChecking = true) }
    is CheckEvent.NoResult -> ifIs<CheckState.Sending> { CheckState.NotThrough(it.photo, event.problem, event.canSendAgain) }
    CheckEvent.SentAgain -> ifIs<CheckState.NotThrough> { CheckState.Sending(it.photo, isChecking = it.problem == SightProblem.StillChecking) }
    is CheckEvent.Answered -> if (this is CheckState.Opening || this is CheckState.Sending || this is CheckState.Finished) shown(event.check, event.photo) else this
    is CheckEvent.Deciding -> ifIs<CheckState.Finished> { if (it.saving != null) it else CheckState.Finished(it.check, it.photo, saving = event.decision) }
    is CheckEvent.NotDecided -> ifIs<CheckState.Finished> { CheckState.Finished(it.check, it.photo, problem = event.problem) }
}

private fun aiming(camera: SightCamera, outline: Outline?) = CheckState.Aiming(camera, outline, hint = null, isReady = false, isLocked = false)

private fun shown(check: Check, photo: ByteArray?): CheckState =
    if (check.result == CheckResult.Retake) CheckState.Retake(check.retake ?: RetakeReason.Other, check) else CheckState.Finished(check, photo)

private inline fun <reified T : CheckState> CheckState.ifIs(next: (T) -> CheckState): CheckState = if (this is T) next(this) else this
