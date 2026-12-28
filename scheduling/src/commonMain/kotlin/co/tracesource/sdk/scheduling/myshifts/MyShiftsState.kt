package co.tracesource.sdk.scheduling.myshifts

import co.tracesource.sdk.scheduling.ClockRefusal
import co.tracesource.sdk.scheduling.ClockStatus
import co.tracesource.sdk.scheduling.Shift
import kotlinx.datetime.LocalDate
import kotlin.time.Duration
import kotlin.time.Instant

/** Everything a My shifts screen shows. Draw your own with it, or use the ready-made ones. */
public class MyShiftsState internal constructor(
    /** Running and coming shifts by the day they start, earliest first. */
    public val days: List<ShiftDay>,
    /** True until the first answer. */
    public val isLoading: Boolean,
    public val isLoadingMore: Boolean,
    /** Set while the list is the copy on the phone, because the server did not answer: its age. */
    public val savedAt: Instant?,
    public val problem: MyShiftsProblem?,
    /** Why, when [problem] is `ClockRefused`. */
    public val clockRefusal: ClockRefusal?,
    public val clock: ClockStatus?,
    /** What the clock button does now. `null` means no button. */
    public val clockAction: ClockAction?,
    public val isClocking: Boolean,
)

public class ShiftDay internal constructor(public val date: LocalDate, public val shifts: List<Shift>)

public sealed interface ClockAction {
    public class ClockIn internal constructor(public val shift: Shift) : ClockAction
    public class ClockOut internal constructor(public val since: Instant) : ClockAction
}

public enum class MyShiftsProblem {
    /** No connection, and nothing saved to show instead. */
    Offline,
    /** The person must sign in to your app again. */
    SignInNeeded,
    /** This person may not see shifts. */
    NotAllowed,
    /** The server refused a clock-in or clock-out. */
    ClockRefused,
    Other,
}

/** @param clockInOpens how long before a shift the clock-in button appears. */
public class MyShiftsOptions(public val clockInOpens: Duration, public val showClock: Boolean)
