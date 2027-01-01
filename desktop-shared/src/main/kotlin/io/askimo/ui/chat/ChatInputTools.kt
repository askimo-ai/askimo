/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.McpInstancesChangedEvent
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolRegistry
import io.askimo.core.intent.requiresApproval
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.mcp.McpInstanceService
import io.askimo.core.mcp.McpServerInfo
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.java.KoinJavaComponent

private val log = currentFileLogger()

/**
 * MCP servers and tools listed by the tools popup. Backed by
 * [McpInstanceService.listActiveMcpServers], which caches the list across chat sessions.
 */
internal class McpToolsState(private val mcpService: McpInstanceService?) {
    var servers by mutableStateOf<List<McpServerInfo>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var isPopupVisible by mutableStateOf(false)

    // serverId:toolName -> locally-set value not yet confirmed by a reload that reflects it.
    private val pendingToolSelections = mutableMapOf<String, Boolean>()

    /**
     * Reloads the servers. Enabled ids of servers that no longer exist (deleted in the MCP Manager)
     * are dropped and saved via [onEnabledServerIdsChange], except after a failed load.
     */
    suspend fun load(enabledServerIds: () -> Set<String>, onEnabledServerIdsChange: (Set<String>) -> Unit) {
        isLoading = true
        val (activeServers, isCatalogLoaded) = withContext(Dispatchers.IO) {
            val result = mcpService?.listActiveMcpServers()
            val loaded = result?.getOrElse { e ->
                log.error("Error loading active MCP servers", e)
                emptyList()
            }.orEmpty()
            loaded to (mcpService == null || result?.isSuccess == true)
        }
        servers = overlayPendingToolSelections(builtInServers() + activeServers, pendingToolSelections)
        isLoading = false

        reconcileEnabledServerIds(enabledServerIds(), servers, isCatalogLoaded)?.let(onEnabledServerIdsChange)
    }

    /** Shows the toggle immediately and saves it in the background; built-in tools can't be toggled. */
    fun setToolSelected(server: McpServerInfo, toolName: String, selected: Boolean, scope: CoroutineScope) {
        if (server.isBuiltIn) return
        pendingToolSelections[toolSelectionKey(server.id, toolName)] = selected
        servers = withToolSelected(servers, server.id, toolName, selected)
        // A one-shot settings toggle, not a streaming/ordered-event callback: fire-and-forget is safe.
        scope.launch(Dispatchers.IO) {
            mcpService?.setToolSelected(server.id, toolName, selected)
        }
    }

    private fun builtInServers(): List<McpServerInfo> {
        val builtInTools = ToolRegistry.getIntentBased()
        if (builtInTools.isEmpty()) return emptyList()
        return listOf(
            McpServerInfo(
                name = "Askimo Built-in Tools",
                id = ToolRegistry.BUILTIN_SERVER_ID,
                isGlobal = true,
                isBuiltIn = true,
                tools = builtInTools,
            ),
        )
    }
}

/** Loads the servers once attached, and again whenever MCP instances or tool configs change elsewhere. */
@Composable
private fun rememberMcpToolsState(enabledServerIds: Set<String>, onEnabledServerIdsChange: (Set<String>) -> Unit): McpToolsState {
    val state = remember {
        val service = try {
            KoinJavaComponent.get<McpInstanceService>(McpInstanceService::class.java)
        } catch (_: Exception) {
            null
        }
        McpToolsState(service)
    }
    // The effects below never restart, so read the latest selection and callback through these.
    val currentEnabledServerIds by rememberUpdatedState(enabledServerIds)
    val currentOnEnabledServerIdsChange by rememberUpdatedState(onEnabledServerIdsChange)
    val reload: suspend () -> Unit = { state.load({ currentEnabledServerIds }, { currentOnEnabledServerIdsChange(it) }) }

    LaunchedEffect(Unit) { reload() }
    LaunchedEffect(Unit) {
        EventBus.internalEvents.filterIsInstance<McpInstancesChangedEvent>().collect { reload() }
    }
    return state
}

/**
 * Indicator button showing available MCP servers/tools as a count badge; opens a popup
 * with the server/tool hierarchy.
 *
 * @param isLoading Whether the chat is currently loading
 * @param enabledServerIds IDs of the MCP servers whose tools are enabled
 * @param onEnabledServerIdsChange Callback when the set of enabled MCP servers changes
 * @param onNavigateToMcpSettings If provided, the popup offers a link to the MCP settings
 * @param iconSize Height of the button
 * @param modelSupportsTools Whether the current model supports tool calling; the button is disabled otherwise
 */
@Composable
internal fun toolsIndicatorButton(
    isLoading: Boolean,
    enabledServerIds: Set<String>,
    onEnabledServerIdsChange: (Set<String>) -> Unit,
    onNavigateToMcpSettings: (() -> Unit)? = null,
    iconSize: Dp = 36.dp,
    modelSupportsTools: Boolean = false,
) {
    val state = rememberMcpToolsState(enabledServerIds, onEnabledServerIdsChange)
    val scope = rememberCoroutineScope()

    Box {
        toolsChip(
            totalServers = state.servers.size,
            enabledServers = state.servers.count { it.id in enabledServerIds },
            modelSupportsTools = modelSupportsTools,
            isLoading = isLoading,
            height = iconSize,
            onClick = { state.isPopupVisible = true },
        )

        if (state.isPopupVisible) {
            val close = { state.isPopupVisible = false }
            AppComponents.anchoredPopup(
                positionProvider = AboveAnchorPopupPosition,
                onDismissRequest = close,
                modifier = Modifier.widthIn(min = 300.dp, max = 420.dp),
            ) {
                chipPopupHeader(title = stringResource("chat.tools.popup.title")) {
                    if (onNavigateToMcpSettings != null) {
                        chipPopupHeaderAction(Icons.Outlined.Settings, stringResource("chat.tools.popup.manage")) {
                            close()
                            onNavigateToMcpSettings()
                        }
                    }
                }
                toolsPopupContent(
                    state = state,
                    enabledServerIds = enabledServerIds,
                    onToggleServer = { onEnabledServerIdsChange(enabledServerIds.toggled(it)) },
                    onToolSelectedChange = { server, toolName, selected -> state.setToolSelected(server, toolName, selected, scope) },
                )
            }
        }
    }
}

/** Inline chip: [🔧 3/5] — avoids badge clipping. Dimmed when the model can't use tools or none are enabled. */
@Composable
private fun toolsChip(
    totalServers: Int,
    enabledServers: Int,
    modelSupportsTools: Boolean,
    isLoading: Boolean,
    height: Dp,
    onClick: () -> Unit,
) {
    val isHighlighted = modelSupportsTools && enabledServers > 0
    val disabledServers = totalServers - enabledServers

    themedTooltip(text = toolsChipTooltip(modelSupportsTools, disabledServers)) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = toolsChipBackground(modelSupportsTools, enabledServers),
            tonalElevation = if (isHighlighted) 2.dp else 0.dp,
            modifier = Modifier
                .height(height)
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    enabled = !isLoading && modelSupportsTools,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                )
                .pointerHoverIcon(if (modelSupportsTools) PointerIcon.Hand else PointerIcon.Default),
        ) {
            toolsChipContent(
                countLabel = "$enabledServers/$totalServers".takeIf { totalServers > 0 && modelSupportsTools },
                isHighlighted = isHighlighted,
                hasDisabled = disabledServers > 0,
            )
        }
    }
}

@Composable
private fun toolsChipTooltip(modelSupportsTools: Boolean, disabledServers: Int): String = when {
    !modelSupportsTools -> stringResource("chat.tools.button.model.no.support")
    disabledServers > 0 -> stringResource("chat.tools.button.disabled", disabledServers.toString())
    else -> stringResource("chat.tools.button")
}

@Composable
private fun toolsChipBackground(modelSupportsTools: Boolean, enabledServers: Int): Color = when {
    !modelSupportsTools -> AppColors.surfaceColor(AppColors.Elevation.RECESSED)
    enabledServers == 0 -> Color.Transparent
    else -> MaterialTheme.colorScheme.secondaryContainer
}

@Composable
private fun toolsChipContent(countLabel: String?, isHighlighted: Boolean, hasDisabled: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        modifier = Modifier.padding(horizontal = Spacing.small),
    ) {
        Icon(
            Icons.Default.Build,
            contentDescription = stringResource("chat.tools.button"),
            tint = if (isHighlighted) MaterialTheme.colorScheme.onSecondaryContainer else AppColors.tertiaryIconColor(),
            modifier = Modifier.size(16.dp),
        )
        if (countLabel != null) {
            Text(
                text = countLabel,
                style = AppTextStyles.hint,
                color = if (hasDisabled) AppColors.tertiaryIconColor() else MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun toolsPopupContent(
    state: McpToolsState,
    enabledServerIds: Set<String>,
    onToggleServer: (String) -> Unit,
    onToolSelectedChange: (McpServerInfo, String, Boolean) -> Unit,
) {
    when {
        state.isLoading && state.servers.isEmpty() -> {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.medium, vertical = Spacing.medium),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppComponents.loadingSpinner(size = 24.dp)
                Spacer(modifier = Modifier.width(Spacing.small))
                Text(stringResource("chat.tools.popup.loading"))
            }
        }

        state.servers.isEmpty() -> popupEmptyText(stringResource("chat.tools.popup.no.servers.global"))

        else -> {
            // Server list — scrollable, capped at max height; popup expands freely
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                state.servers.forEach { server ->
                    mcpServerItem(
                        server = server,
                        isEnabled = server.id in enabledServerIds,
                        onToggle = { onToggleServer(server.id) },
                        onToolSelectedChange = { toolName, selected -> onToolSelectedChange(server, toolName, selected) },
                    )
                }
            }
        }
    }
}

/**
 * Single MCP server row with a toggle checkbox and a submenu popup listing its tools.
 *
 * Two interaction zones: the checkbox toggles enabled state; the row body opens the
 * tools submenu (enabling the server first if needed).
 */
@Composable
private fun mcpServerItem(
    server: McpServerInfo,
    isEnabled: Boolean,
    onToggle: () -> Unit,
    onToolSelectedChange: (toolName: String, selected: Boolean) -> Unit,
) {
    var isToolsSubmenuVisible by remember { mutableStateOf(false) }

    Box {
        Card(modifier = Modifier.fillMaxWidth(), colors = AppColors.cardColors(AppColors.Elevation.RAISED)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.extraSmall, end = Spacing.medium, top = Spacing.extraSmall, bottom = Spacing.extraSmall),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompositionLocalProvider(LocalRippleConfiguration provides null) {
                    Checkbox(
                        checked = isEnabled,
                        onCheckedChange = { onToggle() },
                        modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand),
                    )
                }
                mcpServerRowBody(
                    server = server,
                    isEnabled = isEnabled,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        // One-click flow: disabled -> enable + open tools, enabled -> open tools only.
                        if (!isEnabled) onToggle()
                        isToolsSubmenuVisible = true
                    },
                )
            }
        }

        if (isToolsSubmenuVisible) {
            mcpToolsSubmenu(server, onDismiss = { isToolsSubmenuVisible = false }, onToolSelectedChange = onToolSelectedChange)
        }
    }
}

/** Name, scope and a chevron when the server has tools; clicking opens its tools. */
@Composable
private fun mcpServerRowBody(server: McpServerInfo, isEnabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val hasTools = server.tools.isNotEmpty()
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(
                enabled = hasTools,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .pointerHoverIcon(if (hasTools) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        mcpServerSummary(server, isEnabled, modifier = Modifier.weight(1f))
        if (hasTools) {
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = if (isEnabled) MaterialTheme.colorScheme.onSurfaceVariant else AppColors.tertiaryIconColor(),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Server name with its tool count, and its scope (built-in, global or project) below. */
@Composable
private fun mcpServerSummary(server: McpServerInfo, isEnabled: Boolean, modifier: Modifier) {
    val contentAlpha = if (isEnabled) 1f else 0.4f
    val scopeKey = when {
        server.isBuiltIn -> "chat.tools.server.scope.builtin"
        server.isGlobal -> "chat.tools.server.scope.global"
        else -> "chat.tools.server.scope.project"
    }
    Column(modifier = modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = server.name,
                style = AppTextStyles.body,
                color = if (isEnabled) MaterialTheme.colorScheme.onSurface else AppTextStyles.disabledContent,
            )
            if (server.tools.isNotEmpty()) {
                val badgeTone = if (server.isBuiltIn) AppColors.BadgeTone.BUILT_IN else AppColors.BadgeTone.CUSTOM
                Badge(
                    containerColor = AppColors.variantBadgeContainerColor(badgeTone, contentAlpha),
                    contentColor = AppColors.variantBadgeContentColor(badgeTone, contentAlpha, isEnabled),
                ) {
                    Text(text = server.tools.size.toString(), style = AppTextStyles.hint)
                }
            }
        }
        Text(
            text = stringResource(scopeKey),
            style = AppTextStyles.caption,
            color = if (isEnabled) MaterialTheme.colorScheme.onSurfaceVariant else AppColors.tertiaryIconColor(),
        )
    }
}

/** Submenu listing a server's tools, beside the server row so it doesn't cover other rows. */
@Composable
private fun mcpToolsSubmenu(server: McpServerInfo, onDismiss: () -> Unit, onToolSelectedChange: (String, Boolean) -> Unit) {
    AppComponents.anchoredPopup(
        positionProvider = SideSubmenuPosition,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 450.dp, max = 600.dp),
    ) {
        Column(modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
            server.tools.forEachIndexed { index, tool ->
                val rowBackground = if (index % 2 == 0) MaterialTheme.colorScheme.surface else AppColors.surfaceColor(AppColors.Elevation.RAISED)
                Box(modifier = Modifier.background(rowBackground)) {
                    mcpToolRow(tool, canToggle = !server.isBuiltIn && tool.isEnabled, onToolSelectedChange = onToolSelectedChange)
                }
            }
        }
    }
}

@Composable
private fun mcpToolRow(tool: ToolConfig, canToggle: Boolean, onToolSelectedChange: (String, Boolean) -> Unit) {
    val toolName = tool.specification.name()
    val description = tool.specification.description() ?: stringResource("chat.tools.tool.no.description")
    val isSelected = tool.isEnabled && tool.isSelected

    DropdownMenuItem(
        text = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = Spacing.extraSmall),
            ) {
                CompositionLocalProvider(LocalRippleConfiguration provides null) {
                    Checkbox(
                        checked = isSelected,
                        enabled = canToggle,
                        onCheckedChange = { checked -> onToolSelectedChange(toolName, checked) },
                        modifier = Modifier.size(20.dp).pointerHoverIcon(if (canToggle) PointerIcon.Hand else PointerIcon.Default),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.micro)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(text = toolName)
                        Spacer(modifier = Modifier.weight(1f))
                        toolApprovalBadge(isApprovalRequired = tool.requiresApproval())
                    }
                    themedTooltip(text = description, placement = TooltipPlacement.RIGHT) {
                        Text(text = description, style = AppTextStyles.hint, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        onClick = { if (canToggle) onToolSelectedChange(toolName, !isSelected) },
        enabled = canToggle,
        colors = AppColors.menuItemColors(),
    )
}

@Composable
private fun toolApprovalBadge(isApprovalRequired: Boolean) {
    val tone = if (isApprovalRequired) AppColors.warningColor() else AppColors.statusIconColor(AppColors.StatusTone.SUCCESS)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(tone.copy(alpha = 0.15f))
            .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
    ) {
        Text(
            text = stringResource(if (isApprovalRequired) "chat.tools.tool.approval.required" else "chat.tools.tool.approval.auto"),
            style = AppTextStyles.hint,
            color = tone,
        )
    }
}
