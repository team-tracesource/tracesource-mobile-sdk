package co.tracesource.sdk.scheduling.myshifts

import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.scheduling.ClockRefusal
import co.tracesource.sdk.scheduling.ClockStatus
import co.tracesource.sdk.scheduling.SchedulingClient
import co.tracesource.sdk.scheduling.Shift
import co.tracesource.sdk.scheduling.ShiftList
import co.tracesource.sdk.scheduling.internal.exactCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The logic of a My shifts screen, the same on Android and iPhone. It shows the saved copy at once
 * and refreshes behind it. It lives as long as [scope].
 */
public class MyShiftsPresenter(
    private val client: SchedulingClient,
    private val scope: CoroutineScope,
    private val options: MyShiftsOptions = MyShiftsOptions(clockInOpens = 1.hours, showClock = true),
) {
    private data class Data(
        val shifts: List<Shift> = emptyList(),
        val until: Instant? = null,
        val savedAt: Instant? = null,
        val isLoading: Boolean = true,
        val isLoadingMore: Boolean = false,
        val isClocking: Boolean = false,
        val problem: MyShiftsProblem? = null,
        val clockRefusal: ClockRefusal? = null,
        val isSignedOut: Boolean = false,
    )

    private val data = MutableStateFlow(Data())
    private var refreshing: Job? = null

    /** Moves a running shift out and opens the clock-in button without a refresh. */
    private val now = flow {
        while (true) {
            emit(client.clock.now())
            delay(20.seconds)
        }
    }

    public val state: StateFlow<MyShiftsState> = combine(data, client.clockStatus, now, ::stateOf)
        .stateIn(scope, SharingStarted.WhileSubscribed(), stateOf(Data(), null, client.clock.now()))

    init {
        scope.launch {
            client.awaitSignOut()
            // The next person must not see it.
            data.value = Data(isLoading = false, problem = MyShiftsProblem.SignInNeeded, isSignedOut = true)
        }
    }

    /** Call it when the screen opens and each time it comes back to the front. */
    public fun refresh() {
        if (refreshing?.isActive == true || data.value.isSignedOut) return
        refreshing = scope.launch {
            val from = firstMoment()
            data.update { it.copy(problem = null, clockRefusal = null) }
            attempt {
                if (data.value.until == null) client.savedShifts(from, from + STRETCH)?.let { show(it) }
                // Taps first, so the list never waits behind them for long and nothing is lost.
                if (options.showClock) attempt { refreshClock() }
                show(client.shifts(from, from + STRETCH))
            }
            data.update { it.copy(isLoading = false) }
        }
    }

    /** Reads the next four weeks. */
    public fun loadMore() {
        val from = data.value.until ?: return
        if (data.value.isLoadingMore || refreshing?.isActive == true) return
        data.update { it.copy(isLoadingMore = true) }
        scope.launch {
            attempt {
                val more = client.shifts(from, from + STRETCH)
                data.update { old ->
                    old.copy(
                        shifts = (old.shifts + more.shifts).distinctBy { it.id }.sortedBy { it.startsAt },
                        until = more.knownUntil,
                        savedAt = if (more.isOfflineCopy) more.savedAt else old.savedAt,
                    )
                }
            }
            data.update { it.copy(isLoadingMore = false) }
        }
    }

    /** Does what [MyShiftsState.clockAction] says. The time is that of the tap. */
    public fun tapClock() {
        val action = state.value.clockAction ?: return
        if (data.value.isClocking) return
        val at = client.clock.now()
        data.update { it.copy(isClocking = true, problem = null, clockRefusal = null) }
        // At once, so the tap is saved also when the screen closes in the same moment.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            attempt(refused = MyShiftsProblem.ClockRefused) {
                when (action) {
                    is ClockAction.ClockIn -> client.clockIn(action.shift.id, at)
                    is ClockAction.ClockOut -> client.clockOut(at)
                }
            }
            data.update { it.copy(isClocking = false) }
        }
    }

    /** The person has seen the problem. */
    public fun dismissProblem() {
        data.update { it.copy(problem = null, clockRefusal = null) }
        scope.launch {
            attempt { state.value.clock?.unsent?.filter { it.isRefused }?.forEach { client.dismissRefusedClock(it.id) } }
        }
    }

    /** Without an answer the phone's own status stands, and the shifts say if the connection is bad. */
    private suspend fun refreshClock() {
        try {
            client.refreshClockStatus()
        } catch (_: TraceSourceException.ConnectionFailed) {
        } catch (_: TraceSourceException.Busy) {
        }
    }

    private fun show(list: ShiftList) {
        data.update { old ->
            // Weeks the person already scrolled to stay, or the list would jump on every refresh.
            val later = old.shifts.filter { it.startsAt >= list.knownUntil }
            old.copy(
                shifts = (list.shifts + later).distinctBy { it.id },
                until = maxOf(list.knownUntil, old.until ?: list.knownUntil),
                savedAt = list.savedAt.takeIf { list.isOfflineCopy },
                isLoading = old.isLoading && list.shifts.isEmpty(),
            )
        }
    }

    private suspend fun attempt(refused: MyShiftsProblem = MyShiftsProblem.Other, block: suspend () -> Unit) {
        try {
            block()
        } catch (failure: TraceSourceException) {
            val problem = when (failure) {
                is TraceSourceException.ConnectionFailed -> MyShiftsProblem.Offline
                is TraceSourceException.Busy -> MyShiftsProblem.Other
                is TraceSourceException.NotAllowed -> MyShiftsProblem.NotAllowed
                is TraceSourceException.TokenUnavailable, is TraceSourceException.NotSignedIn,
                is TraceSourceException.SignedOut, is TraceSourceException.WrongPerson, is TraceSourceException.WrongMode,
                -> MyShiftsProblem.SignInNeeded
                is TraceSourceException.NotFound ->
                    if (refused == MyShiftsProblem.Other) MyShiftsProblem.NotAllowed else refused
                is TraceSourceException.Refused -> refused
                else -> MyShiftsProblem.Other
            }
            // What they may no longer see leaves the screen as well as the phone.
            val keep = problem != MyShiftsProblem.NotAllowed && failure !is TraceSourceException.SignedOut
            val refusal = (failure as? TraceSourceException.Refused)?.takeIf { problem == MyShiftsProblem.ClockRefused }
            data.update {
                it.copy(
                    problem = problem,
                    clockRefusal = refusal?.let { ClockRefusal.of(it.exactCode) },
                    shifts = if (keep) it.shifts else emptyList(),
                )
            }
        }
    }

    /** A whole day back, so a night shift that is still running is included. */
    private fun firstMoment(): Instant {
        val day = 1.days.inWholeSeconds
        return Instant.fromEpochSeconds((client.clock.now().epochSeconds / day - 1) * day)
    }

    private fun stateOf(data: Data, saved: ClockStatus?, now: Instant): MyShiftsState {
        val clock = saved.takeUnless { data.isSignedOut }
        val ahead = data.shifts.filter { it.endsAt > now }
        val refusal = clock?.unsent.orEmpty().firstNotNullOfOrNull { it.refusal }
        val problem = data.problem ?: MyShiftsProblem.ClockRefused.takeIf { refusal != null && options.showClock }
        return MyShiftsState(
            days = ahead.groupBy { it.day }.map { (day, shifts) -> ShiftDay(day, shifts) },
            isLoading = data.isLoading,
            isLoadingMore = data.isLoadingMore,
            savedAt = data.savedAt,
            problem = problem,
            clockRefusal = if (problem == MyShiftsProblem.ClockRefused) data.clockRefusal ?: refusal else null,
            clock = clock,
            clockAction = if (options.showClock && clock != null) actionFor(ahead, clock, now) else null,
            isClocking = data.isClocking,
        )
    }

    private fun actionFor(ahead: List<Shift>, clock: ClockStatus, now: Instant): ClockAction? {
        clock.clockedInAt?.let { return ClockAction.ClockOut(it) }
        return ahead.firstOrNull { it.startsAt - options.clockInOpens <= now }?.let { ClockAction.ClockIn(it) }
    }

    private companion object {
        val STRETCH = 28.days
    }
}
