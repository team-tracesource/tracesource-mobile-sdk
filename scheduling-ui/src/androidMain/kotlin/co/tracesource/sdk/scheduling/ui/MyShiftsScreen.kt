package co.tracesource.sdk.scheduling.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.tracesource.sdk.scheduling.SchedulingClient
import co.tracesource.sdk.scheduling.ClockRefusal
import co.tracesource.sdk.scheduling.Shift
import co.tracesource.sdk.scheduling.myshifts.ClockAction
import co.tracesource.sdk.scheduling.myshifts.MyShiftsOptions
import co.tracesource.sdk.scheduling.myshifts.MyShiftsPresenter
import co.tracesource.sdk.scheduling.myshifts.MyShiftsProblem
import co.tracesource.sdk.scheduling.myshifts.MyShiftsState
import co.tracesource.sdk.scheduling.myshifts.ShiftDay
import co.tracesource.sdk.ui.TraceSourceTheme
import co.tracesource.sdk.ui.internal.Notice
import co.tracesource.sdk.ui.internal.TextOnlyButton
import co.tracesource.sdk.ui.internal.isTight
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/**
 * The person's shifts, with clocking in and out. It refreshes each time it comes to the front, and
 * then also sends clock times that were waiting for a connection. Put your own title bar above it.
 */
@Composable
public fun MyShiftsScreen(
    scheduling: SchedulingClient,
    modifier: Modifier = Modifier,
    theme: TraceSourceTheme = TraceSourceTheme.fromMaterial(),
    names: ShiftNames = remember { ShiftNames() },
    options: MyShiftsOptions = remember { MyShiftsOptions(clockInOpens = 1.hours, showClock = true) },
    contentPadding: PaddingValues = PaddingValues(16.dp),
) {
    val scope = rememberCoroutineScope()
    val presenter = remember(scheduling, options) { MyShiftsPresenter(scheduling, scope, options) }
    // Without the key, the next person's first frame still shows the last one's shifts.
    val state by key(presenter) { presenter.state.collectAsStateWithLifecycle() }
    LifecycleResumeEffect(presenter) {
        presenter.refresh()
        onPauseOrDispose {}
    }
    MyShiftsContent(
        state, presenter::refresh, presenter::loadMore, presenter::tapClock, presenter::dismissProblem,
        modifier, theme, names, contentPadding,
    )
}

/** Only the drawing, for apps that keep their own [MyShiftsPresenter]. */
@Composable
public fun MyShiftsContent(
    state: MyShiftsState,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onClock: () -> Unit,
    onDismissProblem: () -> Unit,
    modifier: Modifier = Modifier,
    theme: TraceSourceTheme = TraceSourceTheme.fromMaterial(),
    names: ShiftNames = remember { ShiftNames() },
    contentPadding: PaddingValues = PaddingValues(16.dp),
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val format = remember(context, configuration) {
        ShiftFormat(context, configuration.locales[0], TimeZone.currentSystemDefault())
    }
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val nothing = state.days.isEmpty()

    LazyColumn(
        modifier = modifier.fillMaxSize().background(theme.background),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.clockAction?.let { action ->
            item(key = "clock") {
                val waits = state.clock?.unsent.orEmpty().any { !it.isRefused }
                ClockCard(action, waits, state.isClocking, onClock, theme, names, format, today)
            }
        }
        val problem = state.problem
        val savedAt = state.savedAt
        when {
            savedAt != null && problem == null -> item(key = "notice") {
                val saved = stringResource(R.string.tracesource_not_updated, format.phoneTime(savedAt, today))
                Notice(saved, stringResource(R.string.tracesource_try_again), onRefresh, theme)
            }
            problem == MyShiftsProblem.ClockRefused -> item(key = "notice") {
                Notice(state.clockRefusal.text(), stringResource(R.string.tracesource_ok), onDismissProblem, theme)
            }
            problem != null && !nothing -> item(key = "notice") {
                Notice(problem.text(), stringResource(R.string.tracesource_try_again), onRefresh, theme)
            }
        }
        if (nothing) {
            item(key = "nothing") {
                Box(Modifier.fillMaxWidth().fillParentMaxHeight(0.7f), Alignment.Center) {
                    when {
                        state.isLoading -> {
                            val loading = stringResource(R.string.tracesource_loading)
                            CircularProgressIndicator(Modifier.semantics { contentDescription = loading }, theme.accent)
                        }
                        problem != null && problem != MyShiftsProblem.ClockRefused && savedAt == null -> Message(
                            problem.text(), stringResource(R.string.tracesource_try_again), onRefresh, theme,
                        )
                        else -> Message(
                            stringResource(R.string.tracesource_empty),
                            stringResource(R.string.tracesource_show_more).takeUnless { state.isLoadingMore },
                            onLoadMore, theme,
                        )
                    }
                }
            }
        } else {
            state.days.forEach { day -> dayItems(day, theme, names, format) }
            item(key = "more") {
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), Alignment.Center) {
                    if (state.isLoadingMore) {
                        CircularProgressIndicator(color = theme.accent)
                    } else {
                        TextOnlyButton(stringResource(R.string.tracesource_show_more), onLoadMore, theme.accent)
                    }
                }
            }
        }
    }
}

private fun LazyListScope.dayItems(
    day: ShiftDay,
    theme: TraceSourceTheme,
    names: ShiftNames,
    format: ShiftFormat,
) {
    item(key = "day-${day.date}") {
        // Today where the work is, not where the phone is.
        val today = Clock.System.todayIn(day.shifts.first().timeZone)
        val label = when (day.date) {
            today -> stringResource(R.string.tracesource_today)
            today.plus(1, DateTimeUnit.DAY) -> stringResource(R.string.tracesource_tomorrow)
            else -> format.day(day.date)
        }
        Text(
            label,
            Modifier.padding(top = 12.dp).semantics { heading() },
            color = theme.quietText,
            style = MaterialTheme.typography.labelLarge,
        )
    }
    items(day.shifts, key = { "shift-${it.id}" }) { ShiftCard(it, theme, names, format) }
}

@Composable
private fun ShiftCard(shift: Shift, theme: TraceSourceTheme, names: ShiftNames, format: ShiftFormat) {
    val hours = stringResource(R.string.tracesource_hours, format.hours(shift.duration))
    val notes = listOfNotNull(
        stringResource(R.string.tracesource_next_day).takeIf { shift.endsOnLaterDay },
        format.otherZone(shift)?.let { stringResource(R.string.tracesource_local_time, it) },
    )
    val tight = isTight
    Column(
        Modifier.fillMaxWidth().clip(theme.cardShape).background(theme.card).padding(16.dp)
            .semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                format.range(shift),
                Modifier.alignByBaseline(),
                color = theme.text,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleMedium,
            )
            if (!tight) {
                Text(
                    notes.joinToString(" · "),
                    Modifier.weight(1f).alignByBaseline(),
                    color = theme.quietText,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(hours, Modifier.alignByBaseline(), color = theme.quietText, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (tight) Text((listOf(hours) + notes).joinToString(" · "), color = theme.quietText, style = MaterialTheme.typography.bodyMedium)
        Text(shift.place(names), color = theme.quietText, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ClockCard(
    action: ClockAction,
    waits: Boolean,
    isBusy: Boolean,
    onClock: () -> Unit,
    theme: TraceSourceTheme,
    names: ShiftNames,
    format: ShiftFormat,
    today: LocalDate,
) {
    val (title, button) = when (action) {
        is ClockAction.ClockIn -> action.shift.place(names) to R.string.tracesource_clock_in
        is ClockAction.ClockOut -> stringResource(
            R.string.tracesource_at_work_since, format.phoneTime(action.since, today),
        ) to R.string.tracesource_clock_out
    }
    Column(
        Modifier.fillMaxWidth().clip(theme.cardShape).background(theme.card).padding(16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Text(title, color = theme.text, style = MaterialTheme.typography.titleMedium)
        Button(
            onClick = onClock,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            enabled = !isBusy,
            shape = theme.buttonShape,
            colors = ButtonDefaults.buttonColors(theme.accent, theme.onAccent),
        ) { Text(stringResource(button)) }
        if (waits && !isBusy) {
            Text(
                stringResource(R.string.tracesource_will_be_sent),
                color = theme.quietText,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Message(text: String, action: String?, onAction: () -> Unit, theme: TraceSourceTheme) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = theme.text, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        if (action != null) TextOnlyButton(action, onAction, theme.accent)
    }
}

@Composable
private fun MyShiftsProblem.text(): String = stringResource(
    when (this) {
        MyShiftsProblem.Offline -> R.string.tracesource_offline
        MyShiftsProblem.SignInNeeded -> R.string.tracesource_sign_in
        MyShiftsProblem.NotAllowed -> R.string.tracesource_not_allowed
        MyShiftsProblem.ClockRefused -> R.string.tracesource_clock_refused
        MyShiftsProblem.Other -> R.string.tracesource_other_problem
    },
)

@Composable
private fun ClockRefusal?.text(): String = stringResource(
    when (this) {
        ClockRefusal.AlreadyClockedIn -> R.string.tracesource_clock_already_in
        ClockRefusal.NotClockedIn -> R.string.tracesource_clock_not_in
        ClockRefusal.InFuture -> R.string.tracesource_clock_in_future
        ClockRefusal.TooOld -> R.string.tracesource_clock_too_old
        ClockRefusal.OutBeforeIn -> R.string.tracesource_clock_out_before_in
        ClockRefusal.Overlaps -> R.string.tracesource_clock_overlaps
        ClockRefusal.Other, null -> R.string.tracesource_clock_refused
    },
)

private fun Shift.place(names: ShiftNames) = "${names.role(roleId)} · ${names.site(siteId)}"
