package co.tracesource.sdk.help.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.help.HelpAnswerSource
import co.tracesource.sdk.help.HelpFeedbackEvent
import co.tracesource.sdk.help.HelpHubState
import co.tracesource.sdk.help.HelpProblem
import co.tracesource.sdk.help.HelpReportStatus
import co.tracesource.sdk.help.HelpTab
import co.tracesource.sdk.help.HelpTurn
import co.tracesource.sdk.help.HelpWalkthrough
import co.tracesource.sdk.ui.TraceSourceTheme
import co.tracesource.sdk.ui.internal.Notice
import co.tracesource.sdk.ui.internal.TextOnlyButton

@Composable
internal fun HelpHubSheet(
    state: HelpHubState,
    onClose: () -> Unit,
    onSelectTab: (HelpTab) -> Unit,
    onAsk: (String) -> Unit,
    onStartWalkthrough: (HelpWalkthrough) -> Unit,
    onFeedback: (HelpFeedbackEvent, String?, String?) -> Unit,
    onSubmitReport: (String, String) -> Unit,
    onResetReport: () -> Unit,
    onDismissProblem: () -> Unit,
    theme: TraceSourceTheme,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0x55111111))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .fillMaxHeight(0.76f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = theme.background,
            tonalElevation = 8.dp,
            shadowElevation = 16.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                // Sheet header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.tracesource_help_title),
                        color = theme.text,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextOnlyButton(
                        text = stringResource(R.string.tracesource_help_close),
                        onClick = onClose,
                        color = theme.quietText,
                    )
                }

                // Tabs: Guide · Walkthroughs · Report
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TabPill(
                        label = stringResource(R.string.tracesource_help_tab_guide),
                        selected = state.activeTab == HelpTab.GUIDE,
                        onClick = { onSelectTab(HelpTab.GUIDE) },
                        theme = theme,
                        modifier = Modifier.weight(1f),
                    )
                    TabPill(
                        label = stringResource(R.string.tracesource_help_tab_walkthroughs),
                        selected = state.activeTab == HelpTab.WALKTHROUGHS,
                        onClick = { onSelectTab(HelpTab.WALKTHROUGHS) },
                        theme = theme,
                        modifier = Modifier.weight(1f),
                    )
                    TabPill(
                        label = stringResource(R.string.tracesource_help_tab_report),
                        selected = state.activeTab == HelpTab.REPORT,
                        onClick = { onSelectTab(HelpTab.REPORT) },
                        theme = theme,
                        modifier = Modifier.weight(1f),
                    )
                }

                HorizontalDivider(color = theme.line)

                state.problem?.let { problem ->
                    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Notice(
                            text = problem.text(),
                            action = stringResource(R.string.tracesource_help_dismiss),
                            onAction = onDismissProblem,
                            theme = theme,
                        )
                    }
                }

                when (state.activeTab) {
                    HelpTab.GUIDE -> GuideTab(
                        state = state,
                        onAsk = onAsk,
                        onStartWalkthrough = onStartWalkthrough,
                        onFeedback = onFeedback,
                        theme = theme,
                        modifier = Modifier.weight(1f),
                    )
                    HelpTab.WALKTHROUGHS -> WalkthroughsTab(
                        walkthroughs = state.walkthroughs,
                        completedIds = state.completedIds,
                        onStartWalkthrough = onStartWalkthrough,
                        theme = theme,
                        modifier = Modifier.weight(1f),
                    )
                    HelpTab.REPORT -> ReportTab(
                        status = state.reportStatus,
                        onSubmitReport = onSubmitReport,
                        onResetReport = onResetReport,
                        theme = theme,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun TabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    theme: TraceSourceTheme,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.heightIn(min = 44.dp),
        onClick = onClick,
        shape = theme.buttonShape,
        color = if (selected) theme.accent else theme.card,
        border = if (selected) null else BorderStroke(1.dp, theme.line),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(
                text = label,
                color = if (selected) theme.onAccent else theme.text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun GuideTab(
    state: HelpHubState,
    onAsk: (String) -> Unit,
    onStartWalkthrough: (HelpWalkthrough) -> Unit,
    onFeedback: (HelpFeedbackEvent, String?, String?) -> Unit,
    theme: TraceSourceTheme,
    modifier: Modifier = Modifier,
) {
    var draft by rememberSaveable { mutableStateOf("") }

    Column(modifier = modifier.fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.turns.isEmpty()) {
                item(key = "empty-guide") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = stringResource(R.string.tracesource_help_empty_guide),
                            color = theme.quietText,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        state.walkthroughs.take(3).forEach { wt ->
                            Surface(
                                onClick = { onStartWalkthrough(wt) },
                                shape = theme.cardShape,
                                color = theme.card,
                                border = BorderStroke(1.dp, theme.line),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = wt.title,
                                        color = theme.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = stringResource(R.string.tracesource_help_start),
                                        color = theme.accent,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                items(state.turns, key = { it.id }) { turn ->
                    TurnCard(
                        turn = turn,
                        onStartWalkthrough = onStartWalkthrough,
                        onFeedback = onFeedback,
                        theme = theme,
                    )
                }
            }
            if (state.isAsking) {
                item(key = "asking") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = theme.accent,
                            strokeWidth = 2.5.dp,
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = theme.line)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f),
                placeholder = {
                    Text(
                        text = stringResource(R.string.tracesource_help_ask_placeholder),
                        color = theme.quietText,
                    )
                },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = theme.text,
                    unfocusedTextColor = theme.text,
                    focusedBorderColor = theme.accent,
                    unfocusedBorderColor = theme.line,
                    focusedContainerColor = theme.card,
                    unfocusedContainerColor = theme.card,
                ),
            )
            Button(
                onClick = {
                    val query = draft.trim()
                    if (query.isNotEmpty()) {
                        draft = ""
                        onAsk(query)
                    }
                },
                enabled = draft.isNotBlank() && !state.isAsking,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = theme.buttonShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accent,
                    contentColor = theme.onAccent,
                ),
            ) {
                Text(stringResource(R.string.tracesource_help_ask_send))
            }
        }
    }
}

@Composable
private fun TurnCard(
    turn: HelpTurn,
    onStartWalkthrough: (HelpWalkthrough) -> Unit,
    onFeedback: (HelpFeedbackEvent, String?, String?) -> Unit,
    theme: TraceSourceTheme,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // User question
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Text(
                text = turn.question,
                color = theme.onAccent,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .clip(theme.cardShape)
                    .background(theme.accent)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }

        // Assistant answer card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(theme.cardShape)
                .background(theme.card)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val badgeText = stringResource(
                if (turn.source == HelpAnswerSource.LOCAL_MATCH) {
                    R.string.tracesource_help_source_local
                } else {
                    R.string.tracesource_help_source_remote
                },
            )
            Text(
                text = badgeText,
                color = theme.onNotice,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .clip(theme.buttonShape)
                    .background(theme.notice)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
            Text(
                text = turn.answer,
                color = theme.text,
                style = MaterialTheme.typography.bodyMedium,
            )
            turn.suggestedWalkthrough?.let { wt ->
                Button(
                    onClick = { onStartWalkthrough(wt) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = theme.buttonShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accent,
                        contentColor = theme.onAccent,
                    ),
                ) {
                    Text(stringResource(R.string.tracesource_help_start_walkthrough))
                }
            }
            if (turn.feedbackGiven == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextOnlyButton(
                        text = stringResource(R.string.tracesource_help_helpful),
                        onClick = { onFeedback(HelpFeedbackEvent.HELPFUL, turn.suggestedWalkthrough?.id, turn.id) },
                        color = theme.quietText,
                    )
                    TextOnlyButton(
                        text = stringResource(R.string.tracesource_help_not_helpful),
                        onClick = { onFeedback(HelpFeedbackEvent.NOT_HELPFUL, turn.suggestedWalkthrough?.id, turn.id) },
                        color = theme.quietText,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.tracesource_help_thanks_feedback),
                    color = theme.quietText,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun WalkthroughsTab(
    walkthroughs: List<HelpWalkthrough>,
    completedIds: Set<String>,
    onStartWalkthrough: (HelpWalkthrough) -> Unit,
    theme: TraceSourceTheme,
    modifier: Modifier = Modifier,
) {
    if (walkthroughs.isEmpty()) {
        Box(modifier = modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.tracesource_help_no_walkthroughs),
                color = theme.quietText,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(walkthroughs, key = { it.id }) { wt ->
            val completed = wt.id in completedIds
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(theme.cardShape)
                    .background(theme.card)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = wt.title,
                        color = theme.text,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (completed) {
                        Text(
                            text = stringResource(R.string.tracesource_help_completed),
                            color = theme.states.good,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(theme.buttonShape)
                                .background(theme.states.goodTint)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                if (wt.description.isNotBlank()) {
                    Text(
                        text = wt.description,
                        color = theme.quietText,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (wt.steps.size == 1) {
                            stringResource(R.string.tracesource_help_step_single)
                        } else {
                            stringResource(R.string.tracesource_help_steps_count, wt.steps.size)
                        },
                        color = theme.quietText,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = { onStartWalkthrough(wt) },
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = theme.buttonShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.onAccent,
                        ),
                    ) {
                        Text(
                            text = stringResource(
                                if (completed) R.string.tracesource_help_replay_walkthrough else R.string.tracesource_help_start,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportTab(
    status: HelpReportStatus,
    onSubmitReport: (String, String) -> Unit,
    onResetReport: () -> Unit,
    theme: TraceSourceTheme,
    modifier: Modifier = Modifier,
) {
    var summary by rememberSaveable { mutableStateOf("") }
    var details by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (status == HelpReportStatus.SUBMITTED) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(theme.cardShape)
                    .background(theme.states.goodTint)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.tracesource_help_report_sent),
                    color = theme.states.good,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                TextOnlyButton(
                    text = stringResource(R.string.tracesource_help_report_new),
                    onClick = {
                        summary = ""
                        details = ""
                        onResetReport()
                    },
                    color = theme.states.good,
                )
            }
            return
        }

        if (status == HelpReportStatus.FAILED) {
            Text(
                text = stringResource(R.string.tracesource_help_report_failed),
                color = theme.states.wrong,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(theme.cardShape)
                    .background(theme.states.wrongTint)
                    .padding(12.dp),
            )
        }

        Text(
            text = stringResource(R.string.tracesource_help_report_summary_label),
            color = theme.text,
            style = MaterialTheme.typography.labelLarge,
        )
        OutlinedTextField(
            value = summary,
            onValueChange = { summary = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = {
                Text(stringResource(R.string.tracesource_help_report_summary_hint), color = theme.quietText)
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = theme.text,
                unfocusedTextColor = theme.text,
                focusedBorderColor = theme.accent,
                unfocusedBorderColor = theme.line,
                focusedContainerColor = theme.card,
                unfocusedContainerColor = theme.card,
            ),
        )

        Text(
            text = stringResource(R.string.tracesource_help_report_details_label),
            color = theme.text,
            style = MaterialTheme.typography.labelLarge,
        )
        OutlinedTextField(
            value = details,
            onValueChange = { details = it },
            modifier = Modifier.fillMaxWidth().height(120.dp),
            placeholder = {
                Text(stringResource(R.string.tracesource_help_report_details_hint), color = theme.quietText)
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = theme.text,
                unfocusedTextColor = theme.text,
                focusedBorderColor = theme.accent,
                unfocusedBorderColor = theme.line,
                focusedContainerColor = theme.card,
                unfocusedContainerColor = theme.card,
            ),
        )

        Spacer(modifier = Modifier.height(4.dp))

        Button(
            onClick = { onSubmitReport(summary, details) },
            enabled = summary.isNotBlank() && status != HelpReportStatus.SUBMITTING,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = theme.buttonShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = theme.accent,
                contentColor = theme.onAccent,
            ),
        ) {
            if (status == HelpReportStatus.SUBMITTING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = theme.onAccent,
                    strokeWidth = 2.dp,
                )
            } else {
                Text(stringResource(R.string.tracesource_help_report_submit))
            }
        }
    }
}

@Composable
private fun HelpProblem.text(): String = stringResource(
    when (this) {
        HelpProblem.OFFLINE -> R.string.tracesource_help_problem_offline
        HelpProblem.SERVER_ERROR -> R.string.tracesource_help_problem_server
        HelpProblem.SIGNED_OUT -> R.string.tracesource_help_problem_signed_out
        HelpProblem.OTHER -> R.string.tracesource_help_problem_other
    },
)
