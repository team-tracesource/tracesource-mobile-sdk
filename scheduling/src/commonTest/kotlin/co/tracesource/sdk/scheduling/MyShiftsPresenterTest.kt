package co.tracesource.sdk.scheduling

import co.tracesource.sdk.SignOut
import co.tracesource.sdk.scheduling.myshifts.ClockAction
import co.tracesource.sdk.scheduling.myshifts.MyShiftsPresenter
import co.tracesource.sdk.scheduling.myshifts.MyShiftsProblem
import co.tracesource.sdk.scheduling.myshifts.MyShiftsState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

class MyShiftsPresenterTest {
    private val api = FakeApi("2027-03-02T02:00:00Z")
    private val night = shiftJson("n", "2027-03-01T22:00:00+01:00", "2027-03-02T06:00:00+01:00")
    private val done = shiftJson("old", "2027-03-01T07:00:00+01:00", "2027-03-01T15:00:00+01:00")
    private val next = shiftJson("x", "2027-03-04T07:00:00+01:00", "2027-03-04T15:00:00+01:00")

    private fun TestScope.presenter(): MyShiftsPresenter {
        val presenter = MyShiftsPresenter(api.open(), backgroundScope)
        backgroundScope.launch { presenter.state.collect {} }
        return presenter
    }

    private suspend fun MyShiftsPresenter.refreshed(): MyShiftsState {
        refresh()
        return state.first { !it.isLoading && it.clock != null }
    }

    private fun answerShifts(vararg rows: String) {
        api.answer = { if (it.path == "shifts") page(*rows) else page() }
    }

    @Test
    fun showsRunningAndComingShiftsByDay() = runTest {
        answerShifts(done, night, next)
        val state = presenter().refreshed()
        assertEquals(listOf(listOf("n"), listOf("x")), state.days.map { day -> day.shifts.map { it.id } })
        assertNull(state.problem)
        assertNull(state.savedAt)
        assertEquals("n", assertIs<ClockAction.ClockIn>(state.clockAction).shift.id)
    }

    @Test
    fun noShiftsIsNotAProblem() = runTest {
        answerShifts()
        val state = presenter().refreshed()
        assertTrue(state.days.isEmpty())
        assertNull(state.problem)
        assertNull(state.clockAction)
    }

    @Test
    fun offlineShowsTheCopyAndWhenItWasMade() = runTest {
        answerShifts(night)
        presenter().refreshed()
        api.answer = { null }
        api.clock.time += 1.hours
        val presenter = presenter()
        presenter.refresh()
        val state = presenter.state.first { it.savedAt != null && !it.isLoading }
        assertNull(state.problem)
        assertEquals(moment("2027-03-02T02:00:00Z"), state.savedAt)
        assertEquals(1, state.days.size)
    }

    @Test
    fun offlineWithNothingSavedSaysSo() = runTest {
        val presenter = presenter()
        presenter.refresh()
        val state = presenter.state.first { !it.isLoading }
        assertEquals(MyShiftsProblem.Offline, state.problem)
        assertTrue(state.days.isEmpty())
    }

    @Test
    fun aBusyClockDoesNotCallAnEmptyScheduleOffline() = runTest {
        api.answer = { if (it.path == "shifts") page() else refusal(500, "OOPS") }
        val presenter = presenter()
        presenter.refresh()
        assertNull(presenter.state.first { !it.isLoading }.problem)
    }

    @Test
    fun losingAccessEmptiesTheScreen() = runTest {
        answerShifts(night)
        val presenter = presenter()
        presenter.refreshed()
        api.answer = { refusal(403, "FORBIDDEN") }
        presenter.refresh()
        val state = presenter.state.first { it.problem != null }
        assertEquals(MyShiftsProblem.NotAllowed, state.problem)
        assertTrue(state.days.isEmpty())
    }

    @Test
    fun theClockButtonTurnsAroundEvenOffline() = runTest {
        answerShifts(night)
        val presenter = presenter()
        presenter.refreshed()
        api.answer = { null }
        presenter.tapClock()
        val state = presenter.state.first { it.clockAction is ClockAction.ClockOut && !it.isClocking }
        assertEquals(1, state.clock?.unsent?.size)
        assertNull(state.problem)
    }

    @Test
    fun saysWhyTheTapWasRefused() = runTest {
        answerShifts(night)
        val presenter = presenter()
        presenter.refreshed()
        api.answer = { wrongTime("TIME_IN_FUTURE") }
        presenter.tapClock()
        val state = presenter.state.first { it.problem != null }
        assertEquals(MyShiftsProblem.ClockRefused to ClockRefusal.InFuture, state.problem to state.clockRefusal)
        presenter.dismissProblem()
        assertNull(presenter.state.first { it.problem == null }.clockRefusal)
    }

    @Test
    fun aScreenLeftOpenAfterSigningOutDoesNotCrash() = runTest {
        answerShifts(night)
        val session = api.session()
        val presenter = MyShiftsPresenter(session.scheduling, backgroundScope)
        session.signOut()
        backgroundScope.launch { presenter.state.collect {} }
        presenter.refresh()
        val state = presenter.state.first { it.problem != null }
        assertEquals(MyShiftsProblem.SignInNeeded, state.problem)
        assertTrue(state.days.isEmpty())
    }

    @Test
    fun signingOutTakesTheShiftsOffTheScreen() = runTest {
        answerShifts(night)
        val session = api.session()
        val presenter = MyShiftsPresenter(session.scheduling, backgroundScope)
        backgroundScope.launch { presenter.state.collect {} }
        assertEquals(1, presenter.refreshed().days.size)
        presenter.tapClock()
        presenter.state.first { it.clockAction is ClockAction.ClockOut }
        assertIs<SignOut.Waiting>(session.signOut())
        assertEquals(1, presenter.state.value.days.size)
        assertEquals(SignOut.Done, session.signOut(deleteUnsent = true))
        val state = presenter.state.first { it.problem != null }
        assertEquals(MyShiftsProblem.SignInNeeded, state.problem)
        assertTrue(state.days.isEmpty() && state.clock == null && state.clockAction == null)
    }

    @Test
    fun loadsMoreWithoutLosingWhatIsThere() = runTest {
        answerShifts(night)
        val presenter = presenter()
        presenter.refreshed()
        answerShifts(shiftJson("april", "2027-04-02T07:00:00+02:00", "2027-04-02T15:00:00+02:00"))
        presenter.loadMore()
        assertNotNull(presenter.state.first { it.days.size == 2 && !it.isLoadingMore })
        answerShifts(next)
        presenter.refresh()
        val state = presenter.state.first { all -> all.days.any { day -> day.shifts.any { it.id == "x" } } }
        assertEquals(listOf("x", "april"), state.days.flatMap { it.shifts }.map { it.id })
    }
}
