/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.plan.PlanRunResult
import io.askimo.core.plan.PlanStepEvent
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.PlanInput
import io.askimo.core.plan.domain.PlanStep
import io.askimo.core.util.TimeUtil
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.export.ExportFormat
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalBackgroundActive
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.markdownText
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.plan.PlanExportService.ExportMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

// Delay between ticks — lower = faster reveal.
private val STREAM_TICK = 16.milliseconds

private val COPY_FEEDBACK_DURATION = 2000.milliseconds
private val STEP_TICK = 500.milliseconds
private const val MULTILINE_MIN_LINES = 3
private const val MULTILINE_MAX_LINES = 8
private val StepCompletedColor = Color(0xFF4CAF50)

@Composable
fun planDetailView(
    viewModel: PlansViewModel,
    onBack: () -> Unit,
    onEditPlan: (() -> Unit)? = null,
    onDuplicatePlan: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val plan = viewModel.selectedPlan ?: return
    val scrollState = rememberScrollState()
    var isHistoryPanelExpanded by rememberHistoryPanelExpanded()
    autoScrollToBottom(scrollState, viewModel.isRunning)

    Row(
        modifier = modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            planDetailHeader(plan, onBack, onEditPlan, onDuplicatePlan)
            HorizontalDivider(color = AppColors.codeBlockBorderColor())
            planDetailBody(plan, viewModel, scrollState, Modifier.weight(1f).fillMaxWidth())
        }

        planHistorySidePanel(
            executions = viewModel.executions,
            onDeleteExecution = { viewModel.deleteExecution(it) },
            onRestoreInputs = { viewModel.restoreInputs(it) },
            onPinExecution = { viewModel.togglePin(it) },
            pinnedExecutionId = viewModel.pinnedResult?.executionId,
            isExpanded = isHistoryPanelExpanded,
            onExpandedChange = { isHistoryPanelExpanded = it },
            modifier = Modifier.fillMaxHeight(),
        )
    }
}

private fun PlansViewModel.togglePin(execution: PlanExecution) {
    if (pinnedResult?.executionId == execution.id) unpinResult() else pinExecution(execution)
}

private fun PlansViewModel.clearAndRun() {
    clearResult()
    runPlan()
}

/** Whether the history panel is open, remembered across sessions. */
@Composable
private fun rememberHistoryPanelExpanded(): MutableState<Boolean> {
    val expanded = remember { mutableStateOf(ApplicationPreferences.getPlanHistorySidePanelExpanded()) }
    LaunchedEffect(expanded.value) {
        ApplicationPreferences.setPlanHistorySidePanelExpanded(expanded.value)
    }
    return expanded
}

/** Keeps the view pinned to the bottom while content grows, until the user scrolls up. */
@Composable
private fun autoScrollToBottom(scrollState: ScrollState, isRunning: Boolean) {
    // Track whether the user has manually scrolled up; if so, stop auto-scrolling.
    var hasUserScrolledUp by remember { mutableStateOf(false) }

    // When the user manually scrolls, detect direction.
    LaunchedEffect(scrollState.value) {
        if (scrollState.isScrollInProgress) {
            hasUserScrolledUp = hasScrolledAwayFromBottom(scrollState.maxValue, scrollState.value)
        }
    }

    // Whenever content grows (maxValue increases) and the user hasn't scrolled up,
    // pin to the bottom. This fires on every new step output or result update.
    LaunchedEffect(scrollState.maxValue) {
        if (!hasUserScrolledUp) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    // When a new run starts (isRunning flips to true), reset scroll position to bottom.
    LaunchedEffect(isRunning) {
        if (isRunning) {
            hasUserScrolledUp = false
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }
}

// ── Header ───────────────────────────────────────────────────────────────

/** Sticky header: nav + plan title/description + action buttons. */
@Composable
private fun planDetailHeader(
    plan: PlanDef,
    onBack: () -> Unit,
    onEditPlan: (() -> Unit)?,
    onDuplicatePlan: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (LocalBackgroundActive.current) {
                    Color.Transparent
                } else {
                    MaterialTheme.colorScheme.surface
                },
            )
            .padding(start = Spacing.extraLarge, end = Spacing.scrollbarGutter, top = Spacing.small, bottom = Spacing.small),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                .fillMaxWidth(),
        ) {
            planBackNavigation(onBack)
            planTitleRow(plan, onEditPlan, onDuplicatePlan)
        }
    }
}

@Composable
private fun planBackNavigation(onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource("action.back"),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        TextButton(
            onClick = onBack,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Text(
                text = stringResource("plans.title"),
                style = AppTextStyles.body,
            )
        }
    }
}

@Composable
private fun planTitleRow(
    plan: PlanDef,
    onEditPlan: (() -> Unit)?,
    onDuplicatePlan: (() -> Unit)?,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        modifier = Modifier.padding(bottom = Spacing.extraSmall),
    ) {
        Text(
            text = plan.icon.ifBlank { "📋" },
            style = AppTextStyles.emptyStateEmoji,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = plan.name,
                style = AppTextStyles.pageTitle,
            )
            if (plan.description.isNotBlank()) {
                SelectionContainer {
                    Text(
                        text = plan.description,
                        style = AppTextStyles.bodySecondary,
                    )
                }
            }
        }

        if (onEditPlan != null && canEditPlan(plan)) {
            planHeaderAction(stringResource("plans.editor.menu.edit"), Icons.Default.Edit, onEditPlan)
        }

        if (onDuplicatePlan != null && canDuplicatePlan(plan)) {
            planHeaderAction(stringResource("plans.duplicate"), Icons.Default.ContentCopy, onDuplicatePlan)
        }
    }
}

@Composable
private fun planHeaderAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    themedTooltip(text = label) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ── Body ─────────────────────────────────────────────────────────────────

@Composable
private fun planDetailBody(
    plan: PlanDef,
    viewModel: PlansViewModel,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = Spacing.extraLarge, end = Spacing.scrollbarGutter, top = Spacing.large, bottom = Spacing.extraLarge),
            ) {
                planStepsOverview(plan)
                Spacer(modifier = Modifier.height(Spacing.extraLarge))
                planInputsSection(plan, viewModel)
                planRunControls(viewModel)
                planStepProgress(viewModel)
                planPendingQuestion(viewModel)
                planRunError(viewModel)
                planResults(plan.name, viewModel)
            }
        }

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.extraSmall),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

@Composable
private fun planStepsOverview(plan: PlanDef) {
    var areStepsExpanded by remember { mutableStateOf(false) }
    val stepsTooltip = remember(plan.steps) { stepsOverviewTooltip(plan.steps.keys) }
    Spacer(modifier = Modifier.height(Spacing.small))
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column {
            themedTooltip(
                text = if (areStepsExpanded) "" else stepsTooltip,
            ) {
                stepsOverviewHeader(plan.steps.size, areStepsExpanded) { areStepsExpanded = it }
            }
            if (areStepsExpanded) {
                HorizontalDivider(color = AppColors.codeBlockBorderColor())
                stepsOverviewList(plan.steps)
            }
        }
    }
}

@Composable
private fun stepsOverviewHeader(
    stepCount: Int,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .toggleable(
                value = isExpanded,
                role = Role.Button,
                onValueChange = onExpandedChange,
            )
            .padding(horizontal = Spacing.large, vertical = Spacing.medium),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stepsOverviewTitle(
                prefix = stringResource("plans.detail.how.it.works"),
                count = stepCount,
                singular = stringResource("plans.detail.step"),
                plural = stringResource("plans.detail.steps"),
            ),
            style = AppTextStyles.fieldLabel,
        )
        Icon(
            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun stepsOverviewList(steps: Map<String, PlanStep>) {
    Column(
        modifier = Modifier.padding(Spacing.large),
        verticalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        steps.entries.forEachIndexed { index, (stepId, step) ->
            stepOverviewItem(index, stepId, step)
            if (index < steps.size - 1) {
                HorizontalDivider(
                    color = AppColors.codeBlockBorderColor(),
                )
            }
        }
    }
}

@Composable
private fun stepOverviewItem(
    index: Int,
    stepId: String,
    step: PlanStep,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Text(
                text = "${index + 1}",
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stepId,
                style = AppTextStyles.fieldLabel,
            )
            val stepSystem = step.system
            if (!stepSystem.isNullOrBlank()) {
                Text(
                    text = stepSystem,
                    style = AppTextStyles.code.copy(color = AppTextStyles.secondaryContent),
                    modifier = Modifier.padding(top = Spacing.micro),
                )
            }
            Text(
                text = step.message,
                style = AppTextStyles.caption,
                modifier = Modifier.padding(top = Spacing.micro),
            )
        }
    }
}

@Composable
private fun planInputsSection(plan: PlanDef, viewModel: PlansViewModel) {
    if (plan.inputs.isEmpty()) return

    Text(
        text = stringResource("plans.detail.inputs"),
        style = AppTextStyles.sectionTitle,
        modifier = Modifier.padding(bottom = Spacing.medium),
    )
    plan.inputs.forEach { input ->
        planInputField(
            input = input,
            value = viewModel.inputValues[input.key] ?: input.default,
            onValueChange = { viewModel.updateInput(input.key, it) },
            error = viewModel.inputErrors[input.key],
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.large),
        )
    }
    Spacer(modifier = Modifier.height(Spacing.medium))
}

@Composable
private fun planRunControls(viewModel: PlansViewModel) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        primaryButton(
            onClick = { viewModel.clearAndRun() },
            enabled = !viewModel.isRunning,
        ) {
            planRunButtonContent(viewModel.isRunning)
        }
        if (canClearResult(viewModel.isRunning, viewModel.runResult, viewModel.runError, viewModel.stepProgress)) {
            secondaryButton(
                onClick = { viewModel.clearResult() },
            ) {
                Text(
                    text = stringResource("plans.clear.result"),
                )
            }
        }
    }
}

@Composable
private fun planRunButtonContent(isRunning: Boolean) {
    if (isRunning) {
        AppComponents.loadingSpinner(size = 16.dp)
    } else {
        Icon(
            Icons.Default.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
    }
    Spacer(modifier = Modifier.size(Spacing.small))
    Text(
        text = if (isRunning) {
            stringResource("plans.running")
        } else {
            stringResource("plans.run")
        },
    )
}

@Composable
private fun planStepProgress(viewModel: PlansViewModel) {
    if (viewModel.stepProgress.isEmpty()) return

    Spacer(modifier = Modifier.height(Spacing.large))
    agenticStepProgressPanel(
        steps = viewModel.stepProgress,
        suppressOutputForStepName = lastCompletedStepName(viewModel.runResult != null, viewModel.stepProgress),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Inline question panel — shown when the executor pauses for user input. */
@Composable
private fun planPendingQuestion(viewModel: PlansViewModel) {
    val pending = viewModel.pendingQuestion ?: return

    Spacer(modifier = Modifier.height(Spacing.medium))
    interactiveQuestionPanel(
        question = pending.question,
        answerText = viewModel.pendingAnswerText,
        onAnswerChange = { viewModel.updatePendingAnswer(it) },
        onSubmit = { viewModel.answerQuestion() },
        onSkip = { viewModel.skipQuestion() },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun planRunError(viewModel: PlansViewModel) {
    val error = viewModel.runError ?: return

    Spacer(modifier = Modifier.height(Spacing.large))
    runErrorCard(error = error, onRetry = { viewModel.clearAndRun() })
}

@Composable
private fun runErrorCard(
    error: String,
    onRetry: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.padding(Spacing.large)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
                SelectionContainer {
                    Text(
                        text = error,
                        style = AppTextStyles.body,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            Spacer(modifier = Modifier.height(Spacing.medium))
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                secondaryButton(onClick = onRetry) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.size(Spacing.extraSmall))
                    Text(
                        text = stringResource("plans.retry"),
                        style = AppTextStyles.fieldLabel,
                    )
                }
            }
        }
    }
}

@Composable
private fun planResults(planName: String, viewModel: PlansViewModel) {
    val currentResult = viewModel.runResult
    val pinned = viewModel.pinnedResult
    if (currentResult == null && pinned == null) return

    Spacer(modifier = Modifier.height(Spacing.large))
    if (currentResult != null) {
        planResultPanels(planName, viewModel, currentResult, pinned)
        if (!viewModel.isRunning) {
            Spacer(modifier = Modifier.height(Spacing.medium))
            followUpPanel(
                viewModel = viewModel,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** The current result, with the pinned one beside it when it is a different run. */
@Composable
private fun planResultPanels(
    planName: String,
    viewModel: PlansViewModel,
    current: PlanRunResult,
    pinned: PlanRunResult?,
) {
    val compared = comparisonPinnedResult(current, pinned)
    if (compared == null) {
        currentResultPanel(planName, viewModel, current, Modifier.fillMaxWidth())
        return
    }

    // Side-by-side comparison
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        resultPanel(
            output = compared.output,
            title = stringResource("plans.result.pinned"),
            isPinned = true,
            onUnpin = { viewModel.unpinResult() },
            viewModel = viewModel,
            planName = planName,
            showExport = false,
            executionId = compared.executionId,
            modifier = Modifier.weight(1f),
        )
        currentResultPanel(planName, viewModel, current, Modifier.weight(1f))
    }
}

@Composable
private fun currentResultPanel(
    planName: String,
    viewModel: PlansViewModel,
    result: PlanRunResult,
    modifier: Modifier,
) {
    resultPanel(
        output = result.output,
        title = stringResource("plans.result.title"),
        isPinned = false,
        onUnpin = null,
        viewModel = viewModel,
        planName = planName,
        showExport = true,
        executionId = result.executionId,
        modifier = modifier,
    )
}

// ── Step progress ────────────────────────────────────────────────────────

@Composable
private fun agenticStepProgressPanel(
    steps: List<PlanStepEvent>,
    suppressOutputForStepName: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = stringResource("plans.steps.title"),
            style = AppTextStyles.sectionTitle,
            modifier = Modifier.padding(bottom = Spacing.medium),
        )

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            orderedStepEvents(steps).forEachIndexed { index, event ->
                agenticStepCard(
                    stepNumber = index + 1,
                    event = event,
                    suppressOutput = event.stepName == suppressOutputForStepName,
                )
            }
        }
    }
}

@Composable
private fun agenticStepCard(
    stepNumber: Int,
    event: PlanStepEvent,
    suppressOutput: Boolean = false,
) {
    val borderColor = when (event) {
        is PlanStepEvent.Started -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)
        is PlanStepEvent.Failed -> MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
        is PlanStepEvent.Completed -> StepCompletedColor.copy(alpha = 0.3f)
        is PlanStepEvent.WaitingForInput -> AppColors.codeBlockBorderColor()
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 1.dp,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(Spacing.large)) {
            Text(
                text = "$stepNumber. ${event.stepName}",
                style = AppTextStyles.itemTitle,
                modifier = Modifier.padding(bottom = Spacing.small),
            )
            agenticStepRow(
                event = event,
                suppressOutput = suppressOutput,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun agenticStepRow(
    event: PlanStepEvent,
    suppressOutput: Boolean = false,
) {
    val copyFeedback = rememberCopyFeedback()
    var isHovered by remember { mutableStateOf(false) }
    var isOutputExpanded by remember { mutableStateOf(true) }
    val output = copyableStepOutput(event).takeUnless { suppressOutput }

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.micro)
            .onPointerEvent(PointerEventType.Enter) { isHovered = true }
            .onPointerEvent(PointerEventType.Exit) { isHovered = false },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            verticalAlignment = Alignment.Top,
        ) {
            Box(modifier = Modifier.padding(top = Spacing.micro)) {
                stepStatusIcon(event)
            }

            Column(modifier = Modifier.weight(1f)) {
                stepHeaderRow(
                    event = event,
                    isHovered = isHovered,
                    hasOutput = output != null,
                    isOutputExpanded = isOutputExpanded,
                    onToggleOutput = { isOutputExpanded = !isOutputExpanded },
                )
                stepDetail(event, output.takeIf { isOutputExpanded }.orEmpty())
            }
        }

        if (output != null && isOutputExpanded) {
            stepCopyRow(output, copyFeedback)
        }
    }
}

@Composable
private fun stepStatusIcon(event: PlanStepEvent) {
    when (event) {
        is PlanStepEvent.Started -> AppComponents.loadingSpinner(size = 14.dp, color = MaterialTheme.colorScheme.secondary)
        is PlanStepEvent.WaitingForInput -> stepStatusGlyph(Icons.AutoMirrored.Filled.HelpOutline, MaterialTheme.colorScheme.tertiary)
        is PlanStepEvent.Completed -> stepStatusGlyph(Icons.Default.CheckCircle, StepCompletedColor)
        is PlanStepEvent.Failed -> stepStatusGlyph(Icons.Default.Close, MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun stepStatusGlyph(icon: ImageVector, tint: Color) {
    Icon(
        icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(14.dp),
    )
}

@Composable
private fun stepHeaderRow(
    event: PlanStepEvent,
    isHovered: Boolean,
    hasOutput: Boolean,
    isOutputExpanded: Boolean,
    onToggleOutput: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            stepDurationBadges(event, isHovered)
        }

        if (hasOutput) {
            stepOutputToggle(isOutputExpanded, onToggleOutput)
        }
    }
}

@Composable
private fun stepDurationBadges(event: PlanStepEvent, isHovered: Boolean) {
    when (event) {
        is PlanStepEvent.Completed -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                stepDurationBadge(
                    durationMs = event.durationMs,
                    container = MaterialTheme.colorScheme.secondaryContainer,
                    content = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                if (isHovered) {
                    stepTokenUsageLabel(event)?.let { usage ->
                        themedTooltip(text = stringResource("message.token.usage.tooltip")) {
                            Text(
                                text = usage,
                                style = AppTextStyles.hint,
                            )
                        }
                    }
                }
            }
        }

        is PlanStepEvent.Failed -> stepDurationBadge(
            durationMs = event.durationMs,
            container = MaterialTheme.colorScheme.errorContainer,
            content = MaterialTheme.colorScheme.onErrorContainer,
        )

        is PlanStepEvent.Started, is PlanStepEvent.WaitingForInput -> Unit
    }
}

@Composable
private fun stepDurationBadge(
    durationMs: Long,
    container: Color,
    content: Color,
) {
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = container,
    ) {
        Text(
            text = TimeUtil.formatDurationMs(
                durationMs = durationMs,
                hourLabel = stringResource("plans.steps.duration.hour"),
                minuteLabel = stringResource("plans.steps.duration.minute"),
                secondLabel = stringResource("plans.steps.duration.second"),
                lessThanOne = stringResource("plans.steps.duration.less.than.one.second"),
            ),
            style = AppTextStyles.hint,
            color = content,
            modifier = Modifier.padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
        )
    }
}

@Composable
private fun stepOutputToggle(isExpanded: Boolean, onToggle: () -> Unit) {
    IconButton(
        onClick = onToggle,
        modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = if (isExpanded) "Collapse" else "Expand",
            tint = AppColors.secondaryIconColor(),
            modifier = Modifier.size(14.dp),
        )
    }
}

/** What a step shows below its title; [output] is empty when it is hidden or there is none. */
@Composable
private fun stepDetail(event: PlanStepEvent, output: String) {
    when (event) {
        is PlanStepEvent.Completed -> {
            if (output.isNotEmpty()) {
                markdownText(
                    markdown = output,
                    modifier = Modifier.padding(top = Spacing.micro).fillMaxWidth(),
                )
            }
        }

        is PlanStepEvent.WaitingForInput -> {
            Text(
                text = event.question,
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(top = Spacing.micro),
            )
        }

        is PlanStepEvent.Failed -> {
            SelectionContainer {
                Text(
                    text = stepFailureMessage(event.error),
                    style = AppTextStyles.errorText,
                    modifier = Modifier.padding(top = Spacing.micro),
                )
            }
        }

        is PlanStepEvent.Started -> stepRunningText(event)
    }
}

/** "Running (5s)..." that keeps counting while the step is in progress. */
@Composable
private fun stepRunningText(event: PlanStepEvent.Started) {
    var dotCount by remember { mutableIntStateOf(1) }
    var elapsedSeconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(event) {
        val startMs = event.timestamp.toEpochMilliseconds()
        while (true) {
            delay(STEP_TICK)
            dotCount = nextDotCount(dotCount)
            elapsedSeconds = (System.currentTimeMillis() - startMs) / 1000
        }
    }

    Text(
        text = stepRunningLabel(stringResource("plans.steps.running"), elapsedSeconds, dotCount),
        style = AppTextStyles.caption,
        modifier = Modifier.padding(top = Spacing.micro),
    )
}

@Composable
private fun stepCopyRow(output: String, copyFeedback: CopyFeedback) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.extraLarge, top = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        themedTooltip(text = stringResource("message.copy")) {
            IconButton(
                onClick = { copyFeedback.copy(output) },
                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = stringResource("message.copy.description"),
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (copyFeedback.isVisible) {
            Spacer(modifier = Modifier.width(Spacing.extraSmall))
            Text(
                text = stringResource("mermaid.feedback.copied"),
                modifier = Modifier
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small,
                    )
                    .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                style = AppTextStyles.hint,
            )
        }
    }
}

/** Puts text on the clipboard and reports it as copied for a moment. */
private class CopyFeedback(
    private val clipboard: ClipboardManager,
    private val scope: CoroutineScope,
) {
    var isVisible by mutableStateOf(false)
        private set

    fun copy(text: String) {
        clipboard.setText(AnnotatedString(text))
        isVisible = true
        scope.launch {
            delay(COPY_FEEDBACK_DURATION)
            isVisible = false
        }
    }
}

@Composable
private fun rememberCopyFeedback(): CopyFeedback {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    return remember(clipboard, scope) { CopyFeedback(clipboard, scope) }
}

@Composable
private fun tokenUsageLabel(total: Int?, input: Int?, output: Int?): String? {
    if (total == null || total <= 0) return null

    return if (input != null && output != null) {
        stringResource(
            "message.token.usage",
            LocalizationManager.formatNumber(total),
            LocalizationManager.formatNumber(input),
            LocalizationManager.formatNumber(output),
        )
    } else {
        "${LocalizationManager.formatNumber(total)} tokens"
    }
}

@Composable
private fun stepTokenUsageLabel(event: PlanStepEvent.Completed): String? = tokenUsageLabel(event.totalTokens, event.inputTokens, event.outputTokens)

@Composable
private fun planTotalSummaryLabel(viewModel: PlansViewModel): String? {
    val usage = tokenUsageLabel(viewModel.planTotalTokens, viewModel.planTotalInputTokens, viewModel.planTotalOutputTokens) ?: return null
    val durationMs = viewModel.planTotalDurationMs
    return if (durationMs != null && durationMs > 0) "$usage · ${planHistoryDuration(durationMs)}" else usage
}

/**
 * Inline panel rendered while the plan executor is paused waiting for the user to answer
 * an interactive [io.askimo.core.plan.domain.WorkflowNode.Ask] step.
 *
 * Submitting calls [onSubmit] which delivers the answer to [PlansViewModel.answerQuestion],
 * unblocking the executor and resuming plan execution.
 */
@Composable
private fun interactiveQuestionPanel(
    question: String,
    answerText: String,
    onAnswerChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.padding(Spacing.large)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = Spacing.small),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource("plans.interactive.question.label"),
                    style = AppTextStyles.fieldLabel,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            Text(
                text = question,
                style = AppTextStyles.body,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.padding(bottom = Spacing.medium),
            )
            planInputField(
                value = answerText,
                onValueChange = onAnswerChange,
                onSend = onSubmit,
                placeholder = stringResource("plans.interactive.answer.placeholder"),
                sendContentDescription = stringResource("plans.interactive.send"),
            )
            TextButton(
                onClick = onSkip,
                modifier = Modifier.padding(top = Spacing.extraSmall).pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(
                    text = stringResource("plans.interactive.skip"),
                    style = AppTextStyles.hint,
                    color = AppColors.cardSecondaryContentColor(MaterialTheme.colorScheme.onTertiaryContainer),
                )
            }
        }
    }
}

/**
 * Follow-up input panel — appears below the result so the user can ask the AI to
 * refine or extend the current output without re-running the full plan workflow.
 */
@Composable
private fun followUpPanel(
    viewModel: PlansViewModel,
    modifier: Modifier = Modifier,
) {
    val isActive = viewModel.isFollowingUp

    Surface(
        modifier = modifier,
        color = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.padding(Spacing.large)) {
            Text(
                text = stringResource("plans.followup.label"),
                style = AppTextStyles.fieldLabel,
                modifier = Modifier.padding(bottom = Spacing.small),
            )
            planInputField(
                value = viewModel.followUpText,
                onValueChange = { viewModel.updateFollowUpText(it) },
                onSend = { viewModel.runFollowUp() },
                placeholder = stringResource("plans.followup.placeholder"),
                enabled = !isActive,
                isLoading = isActive,
                error = viewModel.followUpError,
                sendContentDescription = stringResource("plans.followup.send"),
            )
        }
    }
}

// ── Result ───────────────────────────────────────────────────────────────

@Composable
private fun resultPanel(
    output: String,
    title: String,
    isPinned: Boolean,
    onUnpin: (() -> Unit)?,
    viewModel: PlansViewModel,
    planName: String,
    showExport: Boolean,
    executionId: String? = null,
    modifier: Modifier = Modifier,
) {
    // Pinned/comparison panels skip the animation to avoid jarring re-plays.
    val displayedLength = rememberStreamedLength(output, animate = !isPinned)

    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        shadowElevation = 2.dp,
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.padding(Spacing.large)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.medium),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                resultPanelTitle(title, isPinned, viewModel, Modifier.weight(1f))
                resultPanelActions(output, isPinned, onUnpin, showExport, planName, viewModel)
            }

            if (showExport) {
                viewModel.exportError?.let { exportErrorRow(it) }
            }
            HorizontalDivider(modifier = Modifier.padding(bottom = Spacing.medium))
            markdownText(
                markdown = streamingMarkdown(output, displayedLength),
                modifier = Modifier.fillMaxWidth(),
                messageId = executionId,
            )
        }
    }
}

/** Simulates streaming: reveals a new output gradually after it arrives. */
@Composable
private fun rememberStreamedLength(output: String, animate: Boolean): Int {
    var displayedLength by remember { mutableStateOf(0) }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(output) {
        // When a new (non-empty) output arrives start from zero and animate forward.
        if (output.isNotBlank() && animate) {
            displayedLength = 0
            coroutineScope.launch {
                while (displayedLength < output.length) {
                    delay(STREAM_TICK)
                    displayedLength = nextDisplayedLength(displayedLength, output.length)
                }
            }
        } else {
            displayedLength = output.length
        }
    }
    return displayedLength
}

/** Title + plan totals on hover. */
@Composable
private fun resultPanelTitle(
    title: String,
    isPinned: Boolean,
    viewModel: PlansViewModel,
    modifier: Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        Icon(
            if (isPinned) Icons.Default.PushPin else Icons.Default.CheckCircle,
            contentDescription = null,
            tint = if (isPinned) AppColors.secondaryIconColor() else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            style = AppTextStyles.sectionTitle,
        )
        // Plan-level totals — only for the live (non-pinned) result panel
        if (!isPinned) {
            planTotalSummaryLabel(viewModel)?.let { summary ->
                themedTooltip(text = stringResource("message.token.usage.tooltip")) {
                    Text(
                        text = summary,
                        style = AppTextStyles.hint,
                    )
                }
            }
        }
    }
}

@Composable
private fun resultPanelActions(
    output: String,
    isPinned: Boolean,
    onUnpin: (() -> Unit)?,
    showExport: Boolean,
    planName: String,
    viewModel: PlansViewModel,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isPinned && onUnpin != null) {
            unpinButton(onUnpin)
        }
        resultCopyButton(output)
        if (showExport) {
            exportMenu(planName, viewModel)
        }
    }
}

@Composable
private fun unpinButton(onUnpin: () -> Unit) {
    themedTooltip(text = stringResource("plans.result.unpin")) {
        IconButton(
            onClick = onUnpin,
            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource("plans.result.unpin"),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun resultCopyButton(output: String) {
    val copyFeedback = rememberCopyFeedback()
    themedTooltip(text = stringResource("message.copy")) {
        IconButton(
            onClick = { copyFeedback.copy(output) },
            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                imageVector = if (copyFeedback.isVisible) Icons.Default.CheckCircle else Icons.Default.ContentCopy,
                contentDescription = stringResource("message.copy.description"),
                modifier = Modifier.size(14.dp),
                tint = if (copyFeedback.isVisible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun exportMenu(planName: String, viewModel: PlansViewModel) {
    var isExportMenuExpanded by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    Box {
        TextButton(
            onClick = { isExportMenuExpanded = true },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.size(4.dp))
            Text(text = stringResource("plans.export"), style = AppTextStyles.fieldLabel)
        }
        AppComponents.dropdownMenu(
            expanded = isExportMenuExpanded,
            onDismissRequest = { isExportMenuExpanded = false },
        ) {
            exportMenuItems { mode, format ->
                isExportMenuExpanded = false
                coroutineScope.launch { triggerExport(viewModel, planName, mode, format) }
            }
        }
    }
}

@Composable
private fun exportMenuItems(onExport: (ExportMode, ExportFormat) -> Unit) {
    ExportMode.entries.forEachIndexed { index, mode ->
        if (index > 0) HorizontalDivider()
        ExportFormat.documentFormats.forEach { format ->
            DropdownMenuItem(
                text = { Text(stringResource(planExportLabelKeys.getValue(mode).getValue(format))) },
                onClick = { onExport(mode, format) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
        }
    }
}

@Composable
private fun exportErrorRow(error: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.small),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp))
        Text(text = error, style = AppTextStyles.errorText)
    }
}

private val planExportLabelKeys: Map<ExportMode, Map<ExportFormat, String>> = mapOf(
    ExportMode.RESULT_ONLY to mapOf(
        ExportFormat.PDF to "plans.export.result.pdf",
        ExportFormat.WORD to "plans.export.result.word",
        ExportFormat.MARKDOWN to "plans.export.result.markdown",
    ),
    ExportMode.FULL_RUN to mapOf(
        ExportFormat.PDF to "plans.export.fullrun.pdf",
        ExportFormat.WORD to "plans.export.fullrun.word",
        ExportFormat.MARKDOWN to "plans.export.fullrun.markdown",
    ),
)

private suspend fun triggerExport(
    viewModel: PlansViewModel,
    planName: String,
    mode: ExportMode,
    format: ExportFormat,
) {
    val targetFile = FileDialogUtils.pickSavePath(
        suggestedName = planName.replace(" ", "_"),
        extension = format.extension,
        title = "Export Plan",
    ) ?: return
    viewModel.exportPlan(targetFile, mode, format) { _ -> }
}

// ── Inputs ───────────────────────────────────────────────────────────────

@Composable
private fun planInputField(
    input: PlanInput,
    value: String,
    onValueChange: (String) -> Unit,
    error: String?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        when (planInputKind(input.type)) {
            PlanInputKind.TOGGLE -> planToggleField(input, value, onValueChange)

            PlanInputKind.MULTILINE -> planTextField(
                input = input,
                value = value,
                onValueChange = onValueChange,
                error = error,
                singleLine = false,
                minLines = MULTILINE_MIN_LINES,
                maxLines = MULTILINE_MAX_LINES,
            )

            PlanInputKind.NUMBER -> planTextField(
                input = input,
                value = value,
                onValueChange = onValueChange,
                error = error,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )

            PlanInputKind.TEXT -> planTextField(
                input = input,
                value = value,
                onValueChange = onValueChange,
                error = error,
            )
        }
    }
}

@Composable
private fun planToggleField(
    input: PlanInput,
    value: String,
    onValueChange: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = isToggleOn(value),
                role = Role.Switch,
                onValueChange = { onValueChange(it.toString()) },
            )
            .padding(vertical = Spacing.small),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = planInputLabel(input),
                style = AppTextStyles.body,
            )
            if (input.hint.isNotBlank()) {
                Text(
                    text = input.hint,
                    style = AppTextStyles.caption,
                )
            }
        }
        Switch(
            checked = isToggleOn(value),
            onCheckedChange = { onValueChange(it.toString()) },
        )
    }
}

@Composable
private fun planTextField(
    input: PlanInput,
    value: String,
    onValueChange: (String) -> Unit,
    error: String?,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(planInputLabel(input)) },
        placeholder = if (input.hint.isNotBlank()) {
            { Text(input.hint) }
        } else {
            null
        },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth(),
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = keyboardOptions,
        colors = AppColors.outlinedTextFieldColors(),
    )
}
