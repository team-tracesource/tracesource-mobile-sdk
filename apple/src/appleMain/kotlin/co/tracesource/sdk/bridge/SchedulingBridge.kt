package co.tracesource.sdk.bridge

import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.Page
import co.tracesource.sdk.scheduling.Availability
import co.tracesource.sdk.scheduling.ClockDelivery
import co.tracesource.sdk.scheduling.ClockStatus
import co.tracesource.sdk.scheduling.Shift
import co.tracesource.sdk.scheduling.ShiftList
import co.tracesource.sdk.scheduling.StaffRequest
import co.tracesource.sdk.scheduling.SwapOffer
import co.tracesource.sdk.scheduling.TimeEntry
import co.tracesource.sdk.scheduling.UnavailableHours
import co.tracesource.sdk.scheduling.myshifts.MyShiftsOptions
import co.tracesource.sdk.scheduling.myshifts.MyShiftsPresenter
import co.tracesource.sdk.scheduling.myshifts.MyShiftsState
import co.tracesource.sdk.scheduling.scheduling
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.offsetAt
import kotlin.time.Duration.Companion.seconds

/** SchedulingClient for Swift: the same calls, with plain values in and a BridgeResult out. */
public class SchedulingBridge(session: SessionBridge) {
    private val client = session.session.scheduling

    public fun shifts(from: Double, to: Double, done: (BridgeResult<ShiftList>) -> Unit): BridgeTask =
        answer(done) { client.shifts(instant(from), instant(to)) }

    public fun savedShifts(from: Double, to: Double, done: (BridgeResult<ShiftList>) -> Unit): BridgeTask =
        answer(done) { client.savedShifts(instant(from), instant(to)) }

    public fun availability(done: (BridgeResult<Availability>) -> Unit): BridgeTask =
        answer(done) { client.availability() }

    /** Times are `HH:mm`, both or neither. */
    public fun markUnavailable(
        day: String,
        start: String?,
        end: String?,
        done: (BridgeResult<Availability>) -> Unit,
    ): BridgeTask = answer(done) {
        val hours = if (start != null && end != null) UnavailableHours(LocalTime.parse(start), LocalTime.parse(end)) else null
        client.markUnavailable(LocalDate.parse(day), hours)
    }

    public fun clearUnavailable(day: String, done: (BridgeResult<Any>) -> Unit): BridgeTask = answer(done) {
        client.clearUnavailable(LocalDate.parse(day))
        null
    }

    public fun requests(cursor: String?, done: (BridgeResult<Page<StaffRequest>>) -> Unit): BridgeTask =
        answer(done) { client.requests(cursor) }

    public fun requestLeave(
        firstDay: String,
        lastDay: String,
        key: String,
        done: (BridgeResult<StaffRequest>) -> Unit,
    ): BridgeTask = answer(done) {
        client.requestLeave(LocalDate.parse(firstDay), LocalDate.parse(lastDay), IdempotencyKey(key))
    }

    public fun withdrawRequest(id: String, done: (BridgeResult<Any>) -> Unit): BridgeTask = answer(done) {
        client.withdrawRequest(id)
        null
    }

    public fun swapOffers(cursor: String?, done: (BridgeResult<Page<SwapOffer>>) -> Unit): BridgeTask =
        answer(done) { client.swapOffers(cursor) }

    public fun offerShift(shiftId: String, key: String, done: (BridgeResult<StaffRequest>) -> Unit): BridgeTask =
        answer(done) { client.offerShift(shiftId, IdempotencyKey(key)) }

    public fun takeSwapOffer(id: String, key: String, done: (BridgeResult<StaffRequest>) -> Unit): BridgeTask =
        answer(done) { client.takeSwapOffer(id, IdempotencyKey(key)) }

    public fun clockIn(shiftId: String?, at: Double, done: (BridgeResult<ClockDelivery>) -> Unit): BridgeTask =
        answer(done) { client.clockIn(shiftId, instant(at)) }

    public fun clockOut(at: Double, done: (BridgeResult<ClockDelivery>) -> Unit): BridgeTask =
        answer(done) { client.clockOut(instant(at)) }

    public fun sendWaitingClocks(done: (BridgeResult<Any>) -> Unit): BridgeTask = answer(done) {
        client.sendWaitingClocks()
        null
    }

    public fun refreshClockStatus(done: (BridgeResult<ClockStatus>) -> Unit): BridgeTask =
        answer(done) { client.refreshClockStatus() }

    public fun dismissRefusedClock(id: String, done: (BridgeResult<Any>) -> Unit): BridgeTask = answer(done) {
        client.dismissRefusedClock(id)
        null
    }

    public fun timeEntries(cursor: String?, done: (BridgeResult<Page<TimeEntry>>) -> Unit): BridgeTask =
        answer(done) { client.timeEntries(cursor) }

    public fun watchClockStatus(each: (ClockStatus) -> Unit): BridgeTask =
        BridgeTask(client.clockStatus.watchIn(bridgeScope, each))

    public fun myShifts(clockInOpensSeconds: Double, showClock: Boolean): MyShiftsBridge {
        val scope = newBridgeScope()
        val options = MyShiftsOptions(clockInOpensSeconds.seconds, showClock)
        return MyShiftsBridge(MyShiftsPresenter(client, scope, options), scope)
    }
}

/** MyShiftsPresenter for Swift. Call it from the main thread, and [close] it at the end. */
public class MyShiftsBridge internal constructor(
    private val presenter: MyShiftsPresenter,
    private val scope: CoroutineScope,
) {
    public fun watch(each: (MyShiftsState) -> Unit): BridgeTask = BridgeTask(presenter.state.watchIn(scope, each))
    public fun refresh(): Unit = presenter.refresh()
    public fun loadMore(): Unit = presenter.loadMore()
    public fun tapClock(): Unit = presenter.tapClock()
    public fun dismissProblem(): Unit = presenter.dismissProblem()
    public fun close(): Unit = scope.cancel()
}

/** For a zone that iOS does not know by name. */
public fun utcOffsetSeconds(shift: Shift): Int = shift.timeZone.offsetAt(shift.startsAt).totalSeconds

/** A flow that fails ends quietly: an exception here would end the app. */
private fun <T> Flow<T>.watchIn(scope: CoroutineScope, each: (T) -> Unit) =
    onEach { each(it) }.catch { }.launchIn(scope)
