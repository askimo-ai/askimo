/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.discover

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Token
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Label
import io.askimo.core.config.FeatureFlags
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.PlanExecutionStatus
import io.askimo.core.telemetry.LlmInstanceStats
import io.askimo.core.telemetry.TelemetryCollector
import io.askimo.core.user.domain.UserProfile
import io.askimo.core.util.TimeUtil
import io.askimo.ui.common.components.clickableCard
import io.askimo.ui.common.components.contentTypeIcon
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.dialog.chooseWorkspaceDirectory
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.terminal.freezeTerminalWhileShown
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.session.labelBadgeRow
import io.askimo.ui.session.sessionTooltip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * Abbreviates a token count to a compact, locale-aware string.
 *
 * Examples (en-US): 1_234_567 → "1.2M", 45_000 → "45.0K", 999 → "999"
 * Examples (de-DE):            → "1,2M",          → "45,0K", 999 → "999"
 */
private fun abbreviateTokens(value: Long): String = when {
    value >= 1_000_000 -> "${LocalizationManager.formatDouble(value / 1_000_000.0, 1)}M"
    value >= 1_000 -> "${LocalizationManager.formatDouble(value / 1_000.0, 1)}K"
    else -> LocalizationManager.formatNumber(value)
}

/**
 * The Discover start page: actions for each kind of work, what to continue, compact stats,
 * a mixed Recent list, Explore cards for features not used yet, and token usage.
 *
 * Agent features appear only when [FeatureFlags.areAgentsEnabled] is on and [onNewAgentTask] is
 * provided; plan features only when [FeatureFlags.arePlansEnabled] is on.
 *
 * @param userProfile the user's profile, used for the greeting; null shows a default name.
 * @param recentSessions chat sessions without a project, newest first.
 * @param viewModel state of the page; refreshed each time the page is shown.
 * @param onNewChat starts a new chat.
 * @param onResumeSession opens the chat session with the given id.
 * @param onNavigateToSessions opens the chat sessions list.
 * @param onNavigateToProjects opens the projects list.
 * @param onNavigateToPlans opens the plans list.
 * @param onNavigateToSkills opens the agents screen from the agent runs stat.
 * @param onNavigateToResourceCollections opens the resource collections list; when null, their stat is hidden.
 * @param showTokenUsageCard whether the token usage card is shown.
 * @param onToggleTokenUsageCard called when the user shows or hides the token usage card.
 * @param onOpenSystemDiagnostics opens the system diagnostics from the token usage card.
 * @param telemetry source of the token usage shown in the built-in token usage card.
 * @param labelsBySessionId labels of each chat session, shown in the Recent list.
 * @param onNewAgentTask starts a new agent conversation in the given folder (null = current workspace).
 * @param cloneRepositoryDialog the Clone Git repository dialog, which the Agent feature supplies because this page never
 *   imports it; it gets the last used workspace's path (or null), what to call with the cloned folder, and what to call
 *   when the user cancels. The agent menu offers **Clone Git Repository…** only when it is set, and opens a new agent
 *   task in the cloned folder.
 * @param onOpenAgentConversation opens a conversation in its workspace folder.
 * @param onOpenPlan opens a plan's detail view.
 * @param onOpenPlanRun opens a plan's detail view showing that run.
 * @param modifier modifier applied to the page.
 * @param tokenUsageContent optional replacement for the built-in token usage card content.
 */
@Composable
fun discoverView(
    userProfile: UserProfile?,
    recentSessions: List<ChatSession>,
    viewModel: DiscoverViewModel,
    onNewChat: () -> Unit,
    onResumeSession: (String) -> Unit,
    onNavigateToSessions: () -> Unit,
    onNavigateToProjects: () -> Unit,
    onNavigateToPlans: () -> Unit,
    onNavigateToSkills: () -> Unit,
    onNavigateToResourceCollections: (() -> Unit)? = null,
    showTokenUsageCard: Boolean,
    onToggleTokenUsageCard: (Boolean) -> Unit,
    onOpenSystemDiagnostics: () -> Unit,
    telemetry: TelemetryCollector,
    labelsBySessionId: Map<String, List<Label>> = emptyMap(),
    onNewAgentTask: ((workspacePath: String?) -> Unit)? = null,
    cloneRepositoryDialog: (@Composable (workspacePath: String?, onCloned: (File) -> Unit, onDismiss: () -> Unit) -> Unit)? = null,
    onOpenAgentConversation: (workspacePath: String, conversationId: String) -> Unit = { _, _ -> },
    onOpenPlan: (PlanDef) -> Unit = {},
    onOpenPlanRun: (PlanDef, PlanExecution) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    // Optional override for the Token Usage card's content. When null (the default), the
    // built-in `tokenUsageSection` below is used. Callers that need a different data source
    // for token usage can supply their own composable here instead of cloning this whole view.
    tokenUsageContent: (@Composable () -> Unit)? = null,
) {
    val scrollState = rememberScrollState()

    LaunchedEffect(viewModel) { viewModel.refresh() }

    val enabledKinds = buildSet {
        add(DiscoverKind.CHAT)
        if (FeatureFlags.areAgentsEnabled && onNewAgentTask != null) add(DiscoverKind.AGENT)
        if (FeatureFlags.arePlansEnabled) add(DiscoverKind.PLAN)
    }
    val activity = DiscoverActivity(
        chats = recentSessions.take(DiscoverActivity.RECENT_LIMIT).map(DiscoverItem::Chat),
        agentConversations = viewModel.agentConversations,
        planRuns = viewModel.planRuns,
    )
    val openItem: (DiscoverItem) -> Unit = { item ->
        when (item) {
            is DiscoverItem.Chat -> onResumeSession(item.session.id)
            is DiscoverItem.AgentConversation -> if (item.isFolderPresent) onOpenAgentConversation(item.workspacePath, item.latestTurn.conversationId)
            is DiscoverItem.PlanRun -> onOpenPlanRun(item.plan, item.execution)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = Spacing.extraLarge, end = Spacing.scrollbarGutter, top = 32.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraLarge),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.large)) {
                    headerSection(
                        userProfile = userProfile,
                        showTokenUsageCard = showTokenUsageCard,
                        onToggleTokenUsageCard = onToggleTokenUsageCard,
                    )
                    actionsSection(
                        actions = orderedActions(enabledKinds),
                        viewModel = viewModel,
                        onNewChat = onNewChat,
                        onNewAgentTask = onNewAgentTask,
                        cloneRepositoryDialog = cloneRepositoryDialog,
                        onNavigateToPlans = onNavigateToPlans,
                        onOpenPlan = onOpenPlan,
                    )
                }

                continueSection(items = activity.continueItems(enabledKinds), onOpen = openItem)

                statsSection(
                    totalChats = viewModel.totalChats,
                    totalProjects = viewModel.totalProjects,
                    totalResourceCollections = viewModel.totalResourceCollections,
                    totalPlans = viewModel.totalPlans,
                    totalAgentRuns = viewModel.totalAgentRuns,
                    showAgentRuns = DiscoverKind.AGENT in enabledKinds,
                    onNavigateToSessions = onNavigateToSessions,
                    onNavigateToProjects = onNavigateToProjects,
                    onNavigateToPlans = onNavigateToPlans,
                    onNavigateToAgents = onNavigateToSkills,
                    onNavigateToResourceCollections = onNavigateToResourceCollections,
                )

                val filter = effectiveFilter(viewModel.recentFilter, enabledKinds)
                recentSection(
                    items = activity.recentItems(filter, enabledKinds),
                    filters = visibleFilters(enabledKinds),
                    selectedFilter = filter,
                    onSelectFilter = viewModel::selectRecentFilter,
                    onOpen = openItem,
                    labelsBySessionId = labelsBySessionId,
                )

                if (viewModel.isLoaded) {
                    exploreFeaturesSection(
                        isUsed = { feature ->
                            when (feature) {
                                DiscoverFeature.MCP -> (viewModel.mcpInstanceCount ?: 0) > 0
                                DiscoverFeature.RESOURCE_COLLECTIONS -> (viewModel.totalResourceCollections ?: 0) > 0
                                DiscoverFeature.CHATS, DiscoverFeature.PROJECTS, DiscoverFeature.PLANS, DiscoverFeature.AGENTS -> false
                            }
                        },
                    )
                }

                if (showTokenUsageCard) {
                    tokenUsageContent?.invoke() ?: tokenUsageSection(
                        telemetry = telemetry,
                        onOpenSystemDiagnostics = onOpenSystemDiagnostics,
                    )
                }
            }
        }

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

// ── Header ────────────────────────────────────────────────────────────────────

@Composable
private fun headerSection(
    userProfile: UserProfile?,
    showTokenUsageCard: Boolean,
    onToggleTokenUsageCard: (Boolean) -> Unit,
) {
    val hour = LocalTime.now().hour
    val greetingKey = when {
        hour < 12 -> "discover.greeting.morning"
        hour < 17 -> "discover.greeting.afternoon"
        else -> "discover.greeting.evening"
    }
    val firstName = userProfile?.name?.run { split(" ").firstOrNull() } ?: stringResource("user.profile.default_name")
    var isCustomizeMenuVisible by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(greetingKey, firstName),
            style = AppTextStyles.pageTitle,
        )

        Box {
            IconButton(
                onClick = { isCustomizeMenuVisible = true },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    Icons.Default.Tune,
                    contentDescription = stringResource("discover.customize"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AppComponents.dropdownMenu(
                expanded = isCustomizeMenuVisible,
                onDismissRequest = { isCustomizeMenuVisible = false },
            ) {
                DropdownMenuItem(
                    text = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource("discover.customize.show_token_usage"),
                            )
                            Spacer(modifier = Modifier.width(Spacing.large))
                            Switch(
                                checked = showTokenUsageCard,
                                onCheckedChange = { onToggleTokenUsageCard(it) },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            )
                        }
                    },
                    onClick = { onToggleTokenUsageCard(!showTokenUsageCard) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
        }
    }
}

// ── Actions ───────────────────────────────────────────────────────────────────

/** Test tag of the main button for [kind]; its menu button adds [ACTION_MENU_TAG_SUFFIX]. */
internal fun discoverActionTag(kind: DiscoverKind) = "discover.action.${kind.name}"

internal const val ACTION_MENU_TAG_SUFFIX = ".menu"

/** Test tag of the menu item that opens the Clone Git repository dialog. */
internal const val CLONE_REPOSITORY_ITEM_TAG = "discover.action.AGENT.clone"

@Composable
private fun actionsSection(
    actions: List<DiscoverKind>,
    viewModel: DiscoverViewModel,
    onNewChat: () -> Unit,
    onNewAgentTask: ((String?) -> Unit)?,
    cloneRepositoryDialog: (@Composable (String?, (File) -> Unit, () -> Unit) -> Unit)?,
    onNavigateToPlans: () -> Unit,
    onOpenPlan: (PlanDef) -> Unit,
) {
    val chooseFolderTitle = stringResource("agents.view.workspace.switcher.add")
    var isCloneDialogVisible by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(Spacing.large),
    ) {
        actions.forEach { kind ->
            discoverActionCard(kind, modifier = Modifier.weight(1f).fillMaxHeight()) {
                when (kind) {
                    DiscoverKind.CHAT -> discoverActionButton(
                        label = stringResource("chat.new"),
                        tag = discoverActionTag(kind),
                        onClick = onNewChat,
                    )

                    DiscoverKind.AGENT -> if (onNewAgentTask != null) {
                        agentActionButton(
                            viewModel = viewModel,
                            onNewAgentTask = onNewAgentTask,
                            onChooseFolder = {
                                val start = viewModel.lastUsedWorkspacePath ?: System.getProperty("user.home")
                                chooseWorkspaceDirectory(start, chooseFolderTitle)?.let { onNewAgentTask(it.path) }
                            },
                            onCloneRepository = { isCloneDialogVisible = true }.takeIf { cloneRepositoryDialog != null },
                        )
                    }

                    DiscoverKind.PLAN -> planActionButton(
                        recentPlans = viewModel.recentPlans,
                        onNavigateToPlans = onNavigateToPlans,
                        onOpenPlan = onOpenPlan,
                    )
                }
            }
        }
    }

    if (isCloneDialogVisible && cloneRepositoryDialog != null && onNewAgentTask != null) {
        cloneRepositoryDialog(
            viewModel.lastUsedWorkspacePath,
            { directory ->
                isCloneDialogVisible = false
                onNewAgentTask(directory.path)
            },
            { isCloneDialogVisible = false },
        )
    }
}

/**
 * New agent task in the last-used workspace; its ▾ menu lists the recent workspaces, Open Folder… and, when
 * [onCloneRepository] is set, Clone Git Repository….
 */
@Composable
private fun agentActionButton(
    viewModel: DiscoverViewModel,
    onNewAgentTask: (String?) -> Unit,
    onChooseFolder: () -> Unit,
    onCloneRepository: (() -> Unit)?,
) {
    discoverActionButton(
        label = stringResource("discover.action.new_agent_task"),
        tag = discoverActionTag(DiscoverKind.AGENT),
        onClick = { onNewAgentTask(viewModel.lastUsedWorkspacePath) },
    ) { dismiss ->
        viewModel.recentWorkspaces.forEach { workspace ->
            AppComponents.menuItem(
                text = {
                    themedTooltip(text = workspace.path) {
                        Text(workspace.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = {
                    dismiss()
                    onNewAgentTask(workspace.path)
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
        }
        if (viewModel.recentWorkspaces.isNotEmpty()) HorizontalDivider()
        AppComponents.menuItem(
            text = { Text(stringResource("discover.action.open_folder")) },
            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = {
                dismiss()
                onChooseFolder()
            },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        )
        if (onCloneRepository != null) {
            AppComponents.menuItem(
                text = { Text(stringResource("discover.action.clone_repository")) },
                leadingIcon = { Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = {
                    dismiss()
                    onCloneRepository()
                },
                modifier = Modifier.testTag(CLONE_REPOSITORY_ITEM_TAG).pointerHoverIcon(PointerIcon.Hand),
            )
        }
    }
}

/** Opens the Plans gallery; its ▾ menu, shown once a plan has run, lists [recentPlans] and Browse All Plans. */
@Composable
private fun planActionButton(
    recentPlans: List<PlanDef>,
    onNavigateToPlans: () -> Unit,
    onOpenPlan: (PlanDef) -> Unit,
) {
    discoverActionButton(
        label = stringResource("discover.action.run_plan"),
        tag = discoverActionTag(DiscoverKind.PLAN),
        onClick = onNavigateToPlans,
        menu = if (recentPlans.isEmpty()) {
            null
        } else {
            { dismiss ->
                recentPlans.forEach { plan ->
                    AppComponents.menuItem(
                        text = { Text(plan.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Text(plan.icon.ifBlank { "📋" }) },
                        onClick = {
                            dismiss()
                            onOpenPlan(plan)
                        },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    )
                }
                HorizontalDivider()
                AppComponents.menuItem(
                    text = { Text(stringResource("discover.action.browse_plans")) },
                    leadingIcon = { Icon(Icons.Default.GridView, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        dismiss()
                        onNavigateToPlans()
                    },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
        },
    )
}

/** Test tag of the card for [kind], which holds its icon, name, description and action button. */
internal fun discoverActionCardTag(kind: DiscoverKind) = "discover.action.${kind.name}.card"

/** Test tag suffix of the type icon in an action card. */
internal const val ACTION_ICON_TAG_SUFFIX = ".icon"

private val DiscoverKind.titleKey: String
    get() = when (this) {
        DiscoverKind.CHAT -> "discover.explore.chat.title"
        DiscoverKind.AGENT -> "discover.explore.agents.title"
        DiscoverKind.PLAN -> "discover.explore.plans.title"
    }

private val DiscoverKind.descriptionKey: String
    get() = when (this) {
        DiscoverKind.CHAT -> "discover.explore.chat.desc"
        DiscoverKind.AGENT -> "discover.explore.agents.desc"
        DiscoverKind.PLAN -> "discover.explore.plans.desc"
    }

/** A card that introduces [kind] with its icon, name and what it is for, and ends with [action]. */
@Composable
private fun discoverActionCard(
    kind: DiscoverKind,
    modifier: Modifier,
    action: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.testTag(discoverActionCardTag(kind)),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                discoverFeatureIcon(kind.feature, modifier = Modifier.testTag(discoverActionTag(kind) + ACTION_ICON_TAG_SUFFIX))
                Text(text = stringResource(kind.titleKey), style = AppTextStyles.itemTitle)
            }
            // Takes the spare height, so the buttons line up at the bottom of cards with shorter text.
            Text(text = stringResource(kind.descriptionKey), style = AppTextStyles.caption, modifier = Modifier.weight(1f))
            action()
        }
    }
}

/** An outlined button, split into a main part and a ▾ part when [menu] is set. */
@Composable
private fun discoverActionButton(
    label: String,
    tag: String,
    onClick: () -> Unit,
    menu: (@Composable ColumnScope.(dismiss: () -> Unit) -> Unit)? = null,
) {
    var isMenuExpanded by remember { mutableStateOf(false) }
    val mainShape = if (menu == null) RoundedCornerShape(percent = 50) else RoundedCornerShape(topStartPercent = 50, bottomStartPercent = 50)

    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actionButtonPart(
            onClick = onClick,
            shape = mainShape,
            contentPadding = ButtonDefaults.ContentPadding,
            modifier = Modifier.testTag(tag),
        ) {
            Text(label)
        }
        if (menu != null) {
            Box {
                actionButtonPart(
                    onClick = { isMenuExpanded = true },
                    shape = RoundedCornerShape(topEndPercent = 50, bottomEndPercent = 50),
                    contentPadding = PaddingValues(start = 8.dp, end = 10.dp),
                    modifier = Modifier.width(36.dp).testTag(tag + ACTION_MENU_TAG_SUFFIX),
                ) {
                    Icon(Icons.Default.ArrowDropDown, contentDescription = stringResource("discover.action.more"), modifier = Modifier.size(20.dp))
                }
                AppComponents.dropdownMenu(
                    expanded = isMenuExpanded,
                    onDismissRequest = { isMenuExpanded = false },
                ) {
                    menu { isMenuExpanded = false }
                }
            }
        }
    }
}

@Composable
private fun actionButtonPart(
    onClick: () -> Unit,
    shape: Shape,
    contentPadding: PaddingValues,
    modifier: Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(onClick = onClick, modifier = modifier.pointerHoverIcon(PointerIcon.Hand), shape = shape, contentPadding = contentPadding, content = content)
}

// ── Continue ──────────────────────────────────────────────────────────────────

@Composable
private fun continueSection(
    items: List<DiscoverItem>,
    onOpen: (DiscoverItem) -> Unit,
) {
    if (items.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Text(
            text = stringResource("discover.continue.title"),
            style = AppTextStyles.sectionTitle,
        )
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            items.forEach { item ->
                continueCard(item = item, onOpen = onOpen, modifier = Modifier.weight(1f).fillMaxHeight())
            }
            // Keep cards one third wide when some kinds have nothing to continue.
            repeat(DiscoverKind.entries.size - items.size) { Spacer(modifier = Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun continueCard(
    item: DiscoverItem,
    onOpen: (DiscoverItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isEnabled = item !is DiscoverItem.AgentConversation || item.isFolderPresent
    val card = @Composable {
        clickableCard(
            onClick = { onOpen(item) }.takeIf { isEnabled },
            modifier = modifier.testTag("discover.continue.${item.key}").alpha(if (isEnabled) 1f else DISABLED_ALPHA),
            colors = AppColors.cardColors(AppColors.Elevation.RAISED),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(Spacing.large),
                horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                discoverFeatureIcon(item.feature, size = 32.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(text = item.title, style = AppTextStyles.itemTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = "${item.subtitle()} · ${TimeUtil.formatDisplay(item.lastActivity)}",
                        style = AppTextStyles.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    if (isEnabled) card() else themedTooltip(text = stringResource("discover.agent.folder_missing"), modifier = modifier) { card() }
}

private const val DISABLED_ALPHA = 0.5f

private val DiscoverKind.feature: DiscoverFeature
    get() = when (this) {
        DiscoverKind.CHAT -> DiscoverFeature.CHATS
        DiscoverKind.AGENT -> DiscoverFeature.AGENTS
        DiscoverKind.PLAN -> DiscoverFeature.PLANS
    }

private val DiscoverItem.feature: DiscoverFeature
    get() = kind.feature

private val DiscoverItem.title: String
    get() = when (this) {
        is DiscoverItem.Chat -> session.title
        is DiscoverItem.AgentConversation -> latestTurn.title
        is DiscoverItem.PlanRun -> plan.name
    }

@Composable
private fun DiscoverItem.subtitle(): String = when (this) {
    is DiscoverItem.Chat -> stringResource("discover.continue.chat")
    is DiscoverItem.AgentConversation -> workspaceName
    is DiscoverItem.PlanRun -> planStatusLabel(execution.status)
}

@Composable
private fun planStatusLabel(status: PlanExecutionStatus): String = stringResource("discover.plan.status.${status.name.lowercase()}")

// ── Stats ─────────────────────────────────────────────────────────────────────

@Composable
private fun statsSection(
    totalChats: Int?,
    totalProjects: Int?,
    totalResourceCollections: Int?,
    totalPlans: Int?,
    totalAgentRuns: Int?,
    showAgentRuns: Boolean,
    onNavigateToSessions: () -> Unit,
    onNavigateToProjects: () -> Unit,
    onNavigateToPlans: () -> Unit,
    onNavigateToAgents: () -> Unit,
    onNavigateToResourceCollections: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        statChip(stringResource("discover.stat.chats"), totalChats, DiscoverFeature.CHATS, onNavigateToSessions)
        if (FeatureFlags.areProjectsEnabled) {
            statChip(stringResource("discover.stat.projects"), totalProjects, DiscoverFeature.PROJECTS, onNavigateToProjects)
        }
        if (onNavigateToResourceCollections != null) {
            statChip(stringResource("discover.stat.resource_collections"), totalResourceCollections, DiscoverFeature.RESOURCE_COLLECTIONS, onNavigateToResourceCollections)
        }
        if (FeatureFlags.arePlansEnabled) {
            statChip(stringResource("discover.stat.plans"), totalPlans, DiscoverFeature.PLANS, onNavigateToPlans)
        }
        if (showAgentRuns) {
            statChip(stringResource("discover.stat.agent_runs"), totalAgentRuns, DiscoverFeature.AGENTS, onNavigateToAgents)
        }
    }
}

@Composable
private fun statChip(
    label: String,
    value: Int?,
    feature: DiscoverFeature,
    onClick: () -> Unit,
) {
    clickableCard(onClick = onClick, colors = AppColors.cardColors(AppColors.Elevation.RAISED)) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            discoverFeatureIcon(feature, size = 24.dp)
            Text(text = value?.let { LocalizationManager.formatNumber(it) } ?: "—", style = AppTextStyles.itemTitle)
            Text(text = label, style = AppTextStyles.caption)
        }
    }
}

// ── Token Usage section ───────────────────────────────────────────────────────

/**
 * Represents the active time window for the token usage query.
 *
 * [Past24Hours], [PastWeek], and [PastMonth] use rolling windows ending at *now*.
 * [Custom] carries explicit `from`/`to` [Instant] boundaries chosen by the user.
 */
sealed class TokenUsagePeriod {
    object Past24Hours : TokenUsagePeriod()
    object PastWeek : TokenUsagePeriod()
    object PastMonth : TokenUsagePeriod()
    data class Custom(val from: Instant, val to: Instant) : TokenUsagePeriod()

    /** Returns the [from, to) instant pair for this period. */
    fun toTimeRange(): Pair<Instant, Instant> {
        val now = Clock.System.now()
        return when (this) {
            is Past24Hours -> now - 24.hours to now
            is PastWeek -> now - 7.days to now
            is PastMonth -> now - 30.days to now
            is Custom -> from to to
        }
    }

    val labelKey: String
        get() = when (this) {
            is Past24Hours -> "discover.tokens.period.24h"
            is PastWeek -> "discover.tokens.period.week"
            is PastMonth -> "discover.tokens.period.month"
            is Custom -> "discover.tokens.period.custom"
        }

    val emptyKey: String
        get() = when (this) {
            is Past24Hours -> "discover.tokens.empty.24h"
            is PastWeek -> "discover.tokens.empty.week"
            is PastMonth -> "discover.tokens.empty.month"
            is Custom -> "discover.tokens.empty.custom"
        }
}

/**
 * Full-width section with a time-scope selector (Past 24 h / Past 1 Week /
 * Past 1 Month / Custom), a 3-column summary strip, and a horizontal bar chart
 * of the top 5 models by token usage within the active period.
 * All numbers are formatted via [LocalizationManager] so grouping separators
 * and decimal marks follow the active locale.
 */
@Composable
private fun tokenUsageSection(
    telemetry: TelemetryCollector,
    onOpenSystemDiagnostics: () -> Unit,
) {
    val refreshSignal by telemetry.refreshSignal.collectAsState()
    var selectedPeriod by remember { mutableStateOf<TokenUsagePeriod>(TokenUsagePeriod.PastMonth) }
    var isCustomDialogVisible by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf<List<LlmInstanceStats>>(emptyList()) }

    LaunchedEffect(refreshSignal, selectedPeriod) {
        val (from, to) = selectedPeriod.toTimeRange()
        stats = withContext(Dispatchers.IO) {
            telemetry.usageRepository.queryGroupedByInstance(from, to)
        }
    }

    val totalTokens = stats.sumOf { it.tokens }
    val totalCalls = stats.sumOf { it.calls }
    val topModels = stats.take(5) // already ordered by tokens DESC from query

    if (isCustomDialogVisible) {
        tokenUsageCustomDateDialog(
            onConfirm = { from, to ->
                selectedPeriod = TokenUsagePeriod.Custom(from, to)
                isCustomDialogVisible = false
            },
            onDismiss = { isCustomDialogVisible = false },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        tokenUsageSectionHeader(
            totalTokens = totalTokens,
            onOpenSystemDiagnostics = onOpenSystemDiagnostics,
            selectedPeriod = selectedPeriod,
            onSelectPreset = { selectedPeriod = it },
            onSelectCustom = { isCustomDialogVisible = true },
        )
        tokenUsageChartCard(
            totalTokens = totalTokens,
            totalCalls = totalCalls,
            topModels = topModels,
            selectedPeriod = selectedPeriod,
        )
    }
}

/**
 * Two-step calendar date-range picker.
 * Step 1 — user picks the *From* date; step 2 — user picks the *To* date.
 * Dismissing at any point (ESC / click-outside) closes the flow entirely;
 * the dismiss button on step 2 goes back to step 1.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun tokenUsageCustomDateDialog(
    onConfirm: (from: Instant, to: Instant) -> Unit,
    onDismiss: () -> Unit,
) {
    var step by remember { mutableStateOf(1) }
    val fromState = rememberDatePickerState(
        initialSelectedDateMillis = (Clock.System.now() - 30.days).toEpochMilliseconds(),
    )
    val toState = rememberDatePickerState(
        initialSelectedDateMillis = Clock.System.now().toEpochMilliseconds(),
    )

    freezeTerminalWhileShown()
    if (step == 1) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                primaryButton(
                    onClick = { if (fromState.selectedDateMillis != null) step = 2 },
                    enabled = fromState.selectedDateMillis != null,
                ) {
                    Text(stringResource("discover.tokens.custom.next"))
                }
            },
            dismissButton = {
                secondaryButton(onClick = onDismiss) {
                    Text(stringResource("discover.tokens.custom.cancel"))
                }
            },
        ) {
            DatePicker(
                state = fromState,
                title = null,
                headline = {
                    Text(
                        text = stringResource("discover.tokens.custom.from"),
                        modifier = Modifier.padding(start = Spacing.extraLarge, end = Spacing.medium, bottom = Spacing.medium),
                        style = AppTextStyles.groupTitle,
                    )
                },
                showModeToggle = true,
            )
        }
    } else {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                primaryButton(
                    onClick = {
                        val fromMillis = fromState.selectedDateMillis
                        val toMillis = toState.selectedDateMillis
                        if (fromMillis != null && toMillis != null) {
                            onConfirm(
                                Instant.fromEpochMilliseconds(fromMillis),
                                // advance by one day so the full "to" day is included in the query
                                Instant.fromEpochMilliseconds(toMillis) + 1.days,
                            )
                        }
                    },
                    enabled = toState.selectedDateMillis != null,
                ) {
                    Text(stringResource("discover.tokens.custom.apply"))
                }
            },
            dismissButton = {
                secondaryButton(onClick = { step = 1 }) {
                    Text(stringResource("discover.tokens.custom.back"))
                }
            },
        ) {
            DatePicker(
                state = toState,
                title = null,
                headline = {
                    Text(
                        text = stringResource("discover.tokens.custom.to"),
                        modifier = Modifier.padding(start = Spacing.extraLarge, end = Spacing.medium, bottom = Spacing.medium),
                        style = AppTextStyles.groupTitle,
                    )
                },
                showModeToggle = true,
            )
        }
    }
}

@Composable
fun tokenUsageSectionHeader(
    totalTokens: Long,
    onOpenSystemDiagnostics: () -> Unit,
    selectedPeriod: TokenUsagePeriod,
    onSelectPreset: (TokenUsagePeriod) -> Unit,
    onSelectCustom: () -> Unit,
) {
    var isMenuVisible by remember { mutableStateOf(false) }

    // Build the button label: formatted date range for Custom, i18n key for presets
    val zone = ZoneId.systemDefault()
    val shortFmt = DateTimeFormatter.ofPattern("MMM d")
    val periodLabel = when (selectedPeriod) {
        is TokenUsagePeriod.Custom -> {
            val fromStr = selectedPeriod.from.toJavaInstant().atZone(zone).format(shortFmt)
            // "to" was advanced by +1 day for inclusive querying — display the original selected day
            val toStr = (selectedPeriod.to - 1.days).toJavaInstant().atZone(zone).format(shortFmt)
            "$fromStr – $toStr"
        }

        is TokenUsagePeriod.Past24Hours,
        is TokenUsagePeriod.PastWeek,
        is TokenUsagePeriod.PastMonth,
        -> stringResource(selectedPeriod.labelKey)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: icon + title
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Token,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = stringResource("discover.tokens.title"),
                style = AppTextStyles.sectionTitle,
            )
        }

        // Right: period dropdown + optional total-tokens badge
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                TextButton(
                    onClick = { isMenuVisible = true },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Text("$periodLabel ▾", style = AppTextStyles.caption)
                }
                AppComponents.dropdownMenu(
                    expanded = isMenuVisible,
                    onDismissRequest = { isMenuVisible = false },
                ) {
                    listOf(
                        TokenUsagePeriod.Past24Hours,
                        TokenUsagePeriod.PastWeek,
                        TokenUsagePeriod.PastMonth,
                    ).forEach { period ->
                        DropdownMenuItem(
                            text = { Text(stringResource(period.labelKey)) },
                            onClick = {
                                onSelectPreset(period)
                                isMenuVisible = false
                            },
                            modifier = Modifier.widthIn(min = 220.dp).pointerHoverIcon(PointerIcon.Hand),
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource("discover.tokens.period.custom")) },
                        onClick = {
                            onSelectCustom()
                            isMenuVisible = false
                        },
                        modifier = Modifier.widthIn(min = 220.dp).pointerHoverIcon(PointerIcon.Hand),
                    )
                }
            }

            if (totalTokens > 0) {
                Text(
                    text = stringResource("discover.tokens.total", abbreviateTokens(totalTokens)),
                    style = AppTextStyles.caption,
                )
                IconButton(
                    onClick = onOpenSystemDiagnostics,
                    modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = stringResource("discover.tokens.view_details"),
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Some provider settings compose `defaultModel` as `"<instanceId>:<modelName>"` so a proxying
 * backend can route a request to the correct upstream instance (e.g. a team-managed provider
 * instance behind a shared endpoint). This lives in shared UI code, so it applies to any edition
 * — community or team — whose model name happens to carry that prefix; everything else passes
 * through unchanged. Users only care about the model name, so strip the leading UUID prefix
 * for display purposes.
 */
private val INSTANCE_ID_MODEL_PREFIX = Regex(
    "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}:",
)

private fun displayModelName(model: String): String = model.replaceFirst(INSTANCE_ID_MODEL_PREFIX, "")

@Composable
fun tokenUsageChartCard(
    totalTokens: Long,
    totalCalls: Int,
    topModels: List<LlmInstanceStats>,
    selectedPeriod: TokenUsagePeriod,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        if (totalTokens == 0L) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(Spacing.large),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(selectedPeriod.emptyKey),
                    style = AppTextStyles.bodySecondary,
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.large),
                verticalArrangement = Arrangement.spacedBy(Spacing.medium),
            ) {
                // 3-column summary strip: Tokens used / Calls made / Top model
                val topModelName = topModels.firstOrNull()?.let { stat ->
                    displayModelName(
                        stat.model.ifBlank {
                            stat.instanceKey.split(":", limit = 2).getOrElse(0) { stat.instanceKey }
                                .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                        },
                    )
                }
                Box(modifier = Modifier.padding(horizontal = Spacing.large)) {
                    tokenUsageSummaryStrip(totalTokens = totalTokens, totalCalls = totalCalls, topModel = topModelName)
                }
                HorizontalDivider(color = AppColors.codeBlockBorderColor())

                topModels.forEachIndexed { index, stat ->
                    val provider = stat.instanceKey
                        .split(":", limit = 2).getOrElse(0) { stat.instanceKey }
                        .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                    val model = displayModelName(stat.model.ifBlank { provider })
                    val fraction = stat.tokens.toFloat() / totalTokens.toFloat()
                    val pctFormatted = LocalizationManager.formatNumber((fraction * 100).toInt()) + "%"
                    val barColor = AppColors.categoricalColors(AppColors.CategoricalHue.at(index)).fill

                    Box(modifier = Modifier.padding(horizontal = Spacing.large)) {
                        tokenBarRow(
                            provider = provider,
                            model = model,
                            tokens = stat.tokens,
                            fraction = fraction,
                            pctFormatted = pctFormatted,
                            calls = stat.calls,
                            barColor = barColor,
                        )
                    }

                    if (index < topModels.lastIndex) {
                        HorizontalDivider(
                            color = AppColors.codeBlockBorderColor(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun tokenUsageSummaryStrip(totalTokens: Long, totalCalls: Int, topModel: String?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        summaryStatItem(
            value = abbreviateTokens(totalTokens),
            label = stringResource("discover.tokens.stat.tokens"),
            modifier = Modifier.weight(1f),
        )
        summaryStatItem(
            value = LocalizationManager.formatNumber(totalCalls),
            label = stringResource("discover.tokens.stat.calls"),
            modifier = Modifier.weight(1f),
        )
        summaryStatItem(
            value = topModel ?: "—",
            label = stringResource("discover.tokens.stat.top_model"),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun summaryStatItem(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        Text(text = value, style = AppTextStyles.itemTitle)
        Text(text = label, style = AppTextStyles.hint, textAlign = TextAlign.Center)
    }
}

@Composable
private fun tokenBarRow(
    provider: String,
    model: String,
    tokens: Long,
    fraction: Float,
    pctFormatted: String,
    calls: Int,
    barColor: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        // Model + provider name — tooltip shows full names if truncated
        themedTooltip(text = "$model · $provider") {
            Column(modifier = Modifier.width(160.dp)) {
                Text(
                    text = model,
                    style = AppTextStyles.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = provider,
                    style = AppTextStyles.hint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Horizontal bar (track + fill)
        Box(modifier = Modifier.weight(1f).height(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AppColors.chartBarTrackColor(barColor), RoundedCornerShape(4.dp)),
            )
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction.coerceAtLeast(0.02f))
                    .background(barColor, RoundedCornerShape(4.dp)),
            )
        }

        // Abbreviated token count — tooltip shows exact locale-formatted number
        themedTooltip(text = LocalizationManager.formatNumber(tokens)) {
            Text(
                text = abbreviateTokens(tokens),
                style = AppTextStyles.caption,
                textAlign = TextAlign.End,
                modifier = Modifier.width(70.dp),
            )
        }

        // Percentage
        Text(
            text = pctFormatted,
            style = AppTextStyles.hint,
            textAlign = TextAlign.End,
            modifier = Modifier.width(40.dp),
        )

        // Call count
        Text(
            text = stringResource("discover.tokens.calls", LocalizationManager.formatNumber(calls)),
            style = AppTextStyles.hint,
            textAlign = TextAlign.End,
            modifier = Modifier.width(70.dp),
        )
    }
}

// ── Explore features ──────────────────────────────────────────────────────────

private enum class DiscoverFeature(val type: AppColors.ContentType) {
    CHATS(AppColors.ContentType.CHAT),
    PROJECTS(AppColors.ContentType.PROJECT),
    RESOURCE_COLLECTIONS(AppColors.ContentType.RESOURCE_COLLECTION),
    PLANS(AppColors.ContentType.PLAN),
    AGENTS(AppColors.ContentType.AGENT),
    MCP(AppColors.ContentType.MCP),
    ;

    val icon: ImageVector get() = type.icon
    val hue: AppColors.CategoricalHue get() = type.hue
}

private data class ExploreCardData(val feature: DiscoverFeature, val titleKey: String, val descKey: String, val url: String)

@Composable
private fun discoverFeatureIcon(feature: DiscoverFeature, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val colors = AppColors.categoricalColors(feature.hue)
    Box(
        modifier = modifier
            .size(size)
            .background(colors.softContainer, RoundedCornerShape(size * 0.3f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = feature.icon,
            contentDescription = null,
            modifier = Modifier.size(size * 0.55f),
            tint = colors.onSoftContainer,
        )
    }
}

/**
 * Explore cards for the chat add-ons (MCP servers, knowledge base) not used yet; hidden entirely once every one is
 * used. Agents and Plans have their own cards at the top of the page.
 */
@Composable
private fun exploreFeaturesSection(isUsed: (DiscoverFeature) -> Boolean) {
    val enabledCards = buildList {
        if (FeatureFlags.isMcpIntegrationEnabled) add(ExploreCardData(DiscoverFeature.MCP, "discover.explore.mcp.title", "discover.explore.mcp.desc", "https://$DOMAIN/docs/desktop/mcp-integration/"))
        if (FeatureFlags.isRagEnabled) add(ExploreCardData(DiscoverFeature.RESOURCE_COLLECTIONS, "discover.explore.rag.title", "discover.explore.rag.desc", "https://$DOMAIN/docs/desktop/rag/"))
    }.filterNot { isUsed(it.feature) }
    if (enabledCards.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Text(
            text = stringResource("discover.explore.title"),
            style = AppTextStyles.sectionTitle,
        )
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            enabledCards.forEach { card ->
                exploreCard(
                    feature = card.feature,
                    title = stringResource(card.titleKey),
                    description = stringResource(card.descKey),
                    url = card.url,
                    modifier = Modifier.weight(1f).fillMaxHeight().testTag("discover.explore.${card.feature.name}"),
                )
            }
        }
    }
}

@Composable
private fun exploreCard(
    feature: DiscoverFeature,
    title: String,
    description: String,
    url: String,
    modifier: Modifier = Modifier,
) {
    clickableCard(
        onClick = { val _ = runCatching { Desktop.getDesktop().browse(URI(url)) } },
        modifier = modifier,
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                discoverFeatureIcon(feature)
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppColors.tertiaryIconColor())
            }
            Text(text = title, style = AppTextStyles.itemTitle)
            Text(text = description, style = AppTextStyles.caption)
        }
    }
}

// ── Recent ────────────────────────────────────────────────────────────────────

/** Test tag of the Recent filter tab for [filter]. */
internal fun recentFilterTag(filter: RecentFilter) = "discover.recent.filter.${filter.name}"

private val RecentFilter.labelKey: String
    get() = when (this) {
        RecentFilter.ALL -> "discover.recent.filter.all"
        RecentFilter.CHATS -> "discover.recent.filter.chats"
        RecentFilter.AGENT -> "discover.recent.filter.agent"
        RecentFilter.PLANS -> "discover.recent.filter.plans"
    }

private val RecentFilter.hue: AppColors.CategoricalHue?
    get() = kind?.run { feature.hue }

@Composable
private fun recentSection(
    items: List<DiscoverItem>,
    filters: List<RecentFilter>,
    selectedFilter: RecentFilter,
    onSelectFilter: (RecentFilter) -> Unit,
    onOpen: (DiscoverItem) -> Unit,
    labelsBySessionId: Map<String, List<Label>>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource("discover.recent.title"),
                style = AppTextStyles.sectionTitle,
            )
            if (filters.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    filters.forEach { filter ->
                        AppComponents.filterChip(
                            label = stringResource(filter.labelKey),
                            selected = filter == selectedFilter,
                            onClick = { onSelectFilter(filter) },
                            modifier = Modifier.testTag(recentFilterTag(filter)),
                            hue = filter.hue,
                        )
                    }
                }
            }
        }

        if (items.isEmpty()) {
            Text(
                text = stringResource("discover.recent.empty"),
                style = AppTextStyles.bodySecondary,
                modifier = Modifier.padding(vertical = Spacing.small),
            )
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = AppColors.cardColors(AppColors.Elevation.RAISED),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    items.forEachIndexed { index, item ->
                        when (item) {
                            is DiscoverItem.Chat -> recentChatRow(item, onOpen, labelsBySessionId[item.session.id].orEmpty())
                            is DiscoverItem.AgentConversation -> recentAgentRow(item, onOpen)
                            is DiscoverItem.PlanRun -> recentPlanRunRow(item, onOpen)
                        }
                        if (index < items.lastIndex) {
                            HorizontalDivider(color = AppColors.codeBlockBorderColor())
                        }
                    }
                }
            }
        }
    }
}

/** Test tag of the kind icon of the Recent row with [itemKey]. */
internal fun recentRowIconTag(itemKey: String) = "discover.recent.$itemKey.icon"

/**
 * A Recent row: the item's type icon, [title] content, then the time. The icon is the same one, in the same color, as
 * the type's action button, filter tab and sidebar entry.
 */
@Composable
private fun recentRow(
    item: DiscoverItem,
    enabled: Boolean,
    onOpen: (DiscoverItem) -> Unit,
    title: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("discover.recent.${item.key}")
            .hoverable(interactionSource)
            .background(
                if (isHovered && enabled) {
                    AppColors.surfaceColor(AppColors.Elevation.RAISED)
                } else {
                    Color.Transparent
                },
            )
            .then(
                if (enabled) {
                    Modifier
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onOpen(item) }
                        .pointerHoverIcon(PointerIcon.Hand)
                } else {
                    Modifier.alpha(DISABLED_ALPHA)
                },
            )
            .padding(horizontal = Spacing.large, vertical = Spacing.medium),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            contentTypeIcon(item.feature.type, size = 16.dp, modifier = Modifier.testTag(recentRowIconTag(item.key)))
            title()
        }
        Spacer(modifier = Modifier.width(Spacing.large))
        Text(text = TimeUtil.formatDisplay(item.lastActivity), style = AppTextStyles.caption)
    }
}

@Composable
private fun recentChatRow(
    item: DiscoverItem.Chat,
    onOpen: (DiscoverItem) -> Unit,
    labels: List<Label>,
) {
    recentRow(item = item, enabled = true, onOpen = onOpen) {
        sessionTooltip(session = item.session, modifier = Modifier.weight(1f, fill = false)) {
            Text(text = item.session.title, style = AppTextStyles.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (labels.isNotEmpty()) {
            labelBadgeRow(labels = labels, modifier = Modifier.padding(start = Spacing.extraSmall))
        }
    }
}

@Composable
private fun recentAgentRow(
    item: DiscoverItem.AgentConversation,
    onOpen: (DiscoverItem) -> Unit,
) {
    val row = @Composable {
        recentRow(item = item, enabled = item.isFolderPresent, onOpen = onOpen) {
            Text(
                text = item.latestTurn.title,
                style = AppTextStyles.bodyCompact,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(text = item.workspaceName, style = AppTextStyles.caption, maxLines = 1)
        }
    }
    if (item.isFolderPresent) row() else themedTooltip(text = stringResource("discover.agent.folder_missing")) { row() }
}

@Composable
private fun recentPlanRunRow(
    item: DiscoverItem.PlanRun,
    onOpen: (DiscoverItem) -> Unit,
) {
    recentRow(item = item, enabled = true, onOpen = onOpen) {
        Text(
            text = item.plan.name,
            style = AppTextStyles.bodyCompact,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        planStatusBadge(item.execution.status)
    }
}

@Composable
private fun planStatusBadge(status: PlanExecutionStatus) {
    val color = when (status) {
        PlanExecutionStatus.COMPLETED -> AppColors.categoricalColors(AppColors.CategoricalHue.GREEN).fill
        PlanExecutionStatus.FAILED -> MaterialTheme.colorScheme.error
        PlanExecutionStatus.RUNNING -> MaterialTheme.colorScheme.primary
        PlanExecutionStatus.CANCELLED, PlanExecutionStatus.IDLE -> AppColors.tertiaryIconColor()
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
        Text(text = planStatusLabel(status), style = AppTextStyles.caption)
    }
}
