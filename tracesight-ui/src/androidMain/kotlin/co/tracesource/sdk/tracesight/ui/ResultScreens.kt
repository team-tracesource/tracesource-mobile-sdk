package co.tracesource.sdk.tracesight.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.tracesight.Check
import co.tracesource.sdk.tracesight.Decision
import co.tracesource.sdk.tracesight.RegionResult
import co.tracesource.sdk.tracesight.flow.CheckState
import co.tracesource.sdk.tracesight.flow.SightProblem
import co.tracesource.sdk.tracesight.internal.Drawing
import co.tracesource.sdk.tracesight.internal.drawing
import co.tracesource.sdk.ui.internal.isTight

/** What the buttons do. Leave one out and its button goes. */
internal class ResultActions(
    val onNext: () -> Unit,
    val onCheckAgain: () -> Unit,
    /** Null when this person may not decide. */
    val onDecide: ((Decision) -> Unit)?,
    val onClose: (() -> Unit)?,
)

/** The server's answer: right, not right, or a person must look. */
@Composable
internal fun ResultScreen(title: String, state: CheckState.Finished, actions: ResultActions) {
    val check = state.check
    when {
        check.decision != null -> DecidedScreen(title, check, actions)
        check.needsPerson -> AskScreen(title, state, actions)
        check.finalResult == Decision.Pass -> PassedScreen(title, check, actions)
        else -> NotRightScreen(title, state, actions)
    }
}

@Composable
private fun PassedScreen(title: String, check: Check, actions: ResultActions) {
    val count = check.regions.size
    Sheet(title, check.summary.isTest, theme.states.goodTint, actions.onClose, { NextItem(actions) }) {
        Message(
            Drawing.Tick, stringResource(R.string.tracesource_sight_passed),
            pluralStringResource(R.plurals.tracesource_sight_regions_right, count, count), theme.states.good,
        )
    }
}

@Composable
private fun NotRightScreen(title: String, state: CheckState.Finished, actions: ResultActions) {
    Sheet(title, state.check.summary.isTest, onClose = actions.onClose, actions = {
        NextItem(actions)
        CheckAgain(actions)
    }) { Regions(state, stringResource(R.string.tracesource_sight_not_right)) }
}

@Composable
private fun AskScreen(title: String, state: CheckState.Finished, actions: ResultActions) {
    val isFree = state.saving == null
    val decide = actions.onDecide
    Sheet(title, state.check.summary.isTest, onClose = actions.onClose.takeIf { isFree }, actions = {
        if (decide == null) NextItem(actions) else {
            val middle = Modifier.align(Alignment.CenterHorizontally).semantics { liveRegion = LiveRegionMode.Polite }
            if (!isFree) Text(stringResource(R.string.tracesource_sight_saving), middle, theme.quietText, style = type.bodyLarge)
            state.problem?.let {
                Text(stringResource(R.string.tracesource_sight_not_saved, it.text()), middle, theme.states.wrong, textAlign = TextAlign.Center, style = type.bodyLarge)
            }
            // Two equal buttons: neither answer is the easy one.
            QuietButton(stringResource(R.string.tracesource_sight_it_is_right), isFree) { decide(Decision.Pass) }
            QuietButton(stringResource(R.string.tracesource_sight_it_is_not_right), isFree) { decide(Decision.Fail) }
            MainButton(stringResource(R.string.tracesource_sight_ask_someone_else), isFree, actions.onNext)
        }
    }) { Regions(state, stringResource(if (decide == null) R.string.tracesource_sight_person_must_look else R.string.tracesource_sight_is_it_right)) }
}

@Composable
private fun DecidedScreen(title: String, check: Check, actions: ResultActions) {
    val isRight = check.finalResult == Decision.Pass
    val tone = if (isRight) RegionResult.Pass else RegionResult.Fail
    Sheet(title, check.summary.isTest, theme.states.tint(tone), actions.onClose, {
        NextItem(actions)
        if (!isRight) CheckAgain(actions)
    }) {
        val said = if (isRight) R.string.tracesource_sight_decided_right else R.string.tracesource_sight_decided_not_right
        Message(Drawing.Person, stringResource(said), ink = theme.states.strong(tone))
    }
}

@Composable
private fun NextItem(actions: ResultActions) = MainButton(stringResource(R.string.tracesource_sight_next_item), onClick = actions.onNext)

@Composable
private fun CheckAgain(actions: ResultActions) = QuietButton(stringResource(R.string.tracesource_sight_check_again), onClick = actions.onCheckAgain)

/** The photo, what to answer, and a line for each region that is not right. */
@Composable
private fun Regions(state: CheckState.Finished, title: String) {
    val shown = state.check.notRight
    val states = theme.states
    state.photo?.let { RegionPhoto(it, shown, theme = theme) }
    Title(title, Modifier.padding(top = 20.dp, bottom = 8.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite }, TextAlign.Start)
    state.check.earlierChecks?.let {
        Text(
            stringResource(R.string.tracesource_sight_earlier_checks, it.fail, it.review),
            Modifier.padding(bottom = 8.dp), theme.quietText, style = type.bodyMedium,
        )
    }
    shown.forEach { RegionLine(it.name, it.said(), states.strong(it.result), states.tint(it.result), it.reading()) }
    val rest = state.check.regions.size - shown.size
    if (rest > 0) RegionLine(stringResource(R.string.tracesource_sight_more, rest), stringResource(R.string.tracesource_sight_region_right), states.good, states.goodTint)
}

@Composable
private fun RegionLine(name: String, said: String, ink: Color, tint: Color, reading: String? = null) {
    val tight = isTight
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        HorizontalDivider(color = theme.line)
        Row(Modifier.fillMaxWidth().heightIn(min = TOUCH), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(name, color = theme.text, style = type.titleMedium)
                if (reading != null) Text(reading, color = theme.quietText, style = type.bodyMedium)
                if (tight) Tag(said, ink, tint, Modifier.padding(top = 4.dp))
            }
            if (!tight) Tag(said, ink, tint)
        }
    }
}

/** Why the photo has to be taken again. */
@Composable
internal fun RetakeScreen(title: String, state: CheckState.Retake, onTakeAgain: () -> Unit, onClose: (() -> Unit)?) {
    Sheet(title, state.check?.summary?.isTest == true, onClose = onClose, actions = {
        MainButton(stringResource(R.string.tracesource_sight_take_again), onClick = onTakeAgain)
    }) { Message(state.reason.drawing, state.reason.text(), ink = theme.states.unsure) }
}

/** On its way. It cannot be closed: the photo is safe either way, but the person would not know what came of it. */
@Composable
internal fun SendingScreen(title: String, state: CheckState.Sending) = Sheet(title, onClose = null) {
    RegionPhoto(state.photo.jpeg, emptyList(), theme = theme)
    Column(
        Modifier.fillMaxWidth().padding(top = 32.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MovingLine(isSecondHalf = state.isChecking)
        Title(stringResource(if (state.isChecking) R.string.tracesource_sight_checking else R.string.tracesource_sight_sending), Modifier.padding(top = 20.dp))
    }
}

/** Two halves: sending, then looking. It shows which one, never how long. */
@Composable
private fun MovingLine(isSecondHalf: Boolean) {
    val (ink, rest) = theme.text to theme.line
    val along by rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Reverse))
    Canvas(Modifier.width(200.dp).height(4.dp)) {
        val gap = 8.dp.toPx()
        val half = (size.width - gap) / 2
        val y = size.height / 2
        listOf(0f, half + gap).forEachIndexed { at, start ->
            val isDone = at == 0 && isSecondHalf
            drawLine(if (isDone) ink else rest, Offset(start, y), Offset(start + half, y), size.height, StrokeCap.Round)
            if ((at == 1) == isSecondHalf) {
                drawLine(ink, Offset(start + half * 0.6f * along, y), Offset(start + half * (0.4f + 0.6f * along), y), size.height, StrokeCap.Round)
            }
        }
    }
}

/** No result yet. It never guesses one. */
@Composable
internal fun NotThroughScreen(title: String, state: CheckState.NotThrough, onSendAgain: () -> Unit, onNext: () -> Unit, onClose: (() -> Unit)?) {
    val next = stringResource(R.string.tracesource_sight_next_item)
    val note = when {
        state.problem == SightProblem.StillChecking -> R.string.tracesource_sight_result_not_here
        state.canSendAgain -> R.string.tracesource_sight_saved_on_phone
        else -> null
    }
    Sheet(title, onClose = onClose, actions = {
        if (state.canSendAgain) {
            MainButton(stringResource(R.string.tracesource_sight_try_again), onClick = onSendAgain)
            QuietButton(next, onClick = onNext)
        } else {
            MainButton(next, onClick = onNext)
        }
    }) { Message(state.problem.drawing, state.problem.text(), note?.let { stringResource(it) }) }
}

/** The camera is off, or this phone has none. */
@Composable
internal fun NoCameraScreen(title: String, needsPermission: Boolean, onOpenSettings: () -> Unit, onTryAgain: () -> Unit, onClose: (() -> Unit)?) {
    Sheet(title, onClose = onClose, actions = {
        if (needsPermission) MainButton(stringResource(R.string.tracesource_sight_open_settings), onClick = onOpenSettings)
        QuietButton(stringResource(R.string.tracesource_sight_try_again), onClick = onTryAgain)
    }) {
        Message(
            Drawing.NoCamera, stringResource(if (needsPermission) R.string.tracesource_sight_camera_is_off else R.string.tracesource_sight_no_camera),
            if (needsPermission) stringResource(R.string.tracesource_sight_allow_camera) else null,
        )
    }
}

@Composable
internal fun CannotStartScreen(title: String, problem: SightProblem, onTryAgain: () -> Unit, onClose: (() -> Unit)?) =
    Sheet(title, onClose = onClose, actions = { MainButton(stringResource(R.string.tracesource_sight_try_again), onClick = onTryAgain) }) {
        Message(problem.drawing, problem.text())
    }
