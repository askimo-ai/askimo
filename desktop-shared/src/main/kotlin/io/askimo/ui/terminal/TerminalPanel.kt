/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.jediterm.terminal.TtyConnector
import com.jediterm.terminal.ui.JediTermWidget
import io.askimo.core.logging.currentFileLogger
import io.askimo.ui.common.terminal.TerminalFreeze
import io.askimo.ui.common.terminal.freezableContent
import io.askimo.ui.common.terminal.snapshot
import io.askimo.ui.common.ui.panelAction
import io.askimo.ui.common.ui.panelHeader
import io.askimo.ui.common.ui.panelTabRow
import io.askimo.ui.common.window.LocalAskimoWindowId
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Color
import java.awt.Cursor
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

private const val TERMINAL_CONNECTOR_START_TIMEOUT_MILLIS = 15_000L
private val log = currentFileLogger()

/**
 * Terminal panel component with tabbed interface using JediTerm.
 * Tabs, height, and visibility come from [state], which persists them per workspace.
 * A host can add a [toolRail] on the left edge and show [toolContent] in place of the terminal
 * tabs; it gets the terminal's background and foreground colors.
 */
@Composable
fun terminalPanel(
    state: TerminalPanelState,
    onClose: () -> Unit,
    pendingCommand: PendingTerminalCommand? = null,
    onPendingCommandConsumed: (String) -> Unit = {},
    openDirectoryRequest: TerminalDirectoryRequest? = null,
    modifier: Modifier = Modifier,
    toolRail: (@Composable () -> Unit)? = null,
    toolContent: (@Composable (backgroundColor: Color, foregroundColor: Color, modifier: Modifier) -> Unit)? = null,
) {
    key(state) {
        terminalPanelContent(
            state = state,
            onClose = onClose,
            pendingCommand = pendingCommand,
            onPendingCommandConsumed = onPendingCommandConsumed,
            openDirectoryRequest = openDirectoryRequest,
            modifier = modifier,
            toolRail = toolRail,
            toolContent = toolContent,
        )
    }
}

@Composable
private fun terminalPanelContent(
    state: TerminalPanelState,
    onClose: () -> Unit,
    pendingCommand: PendingTerminalCommand?,
    onPendingCommandConsumed: (String) -> Unit,
    openDirectoryRequest: TerminalDirectoryRequest?,
    modifier: Modifier,
    toolRail: (@Composable () -> Unit)?,
    toolContent: (@Composable (backgroundColor: Color, foregroundColor: Color, modifier: Modifier) -> Unit)?,
) {
    // Get theme colors from Material3
    val backgroundColor = MaterialTheme.colorScheme.surface
    val foregroundColor = MaterialTheme.colorScheme.onSurface
    val terminalBackground = Color(backgroundColor.toArgb())
    val terminalForeground = Color(foregroundColor.toArgb())

    // Kept outside the tab row, which is rebuilt whenever the selected tab changes.
    var tabPopup by remember { mutableStateOf<Pair<String, TerminalTabPopup>?>(null) }
    val hasUnhandledDirectoryRequest = openDirectoryRequest != null &&
        openDirectoryRequest.id != state.lastHandledDirectoryRequestId

    // Every visible panel shows at least one tab, unless a directory request is about to add one.
    LaunchedEffect(state.tabs.isEmpty(), hasUnhandledDirectoryRequest) {
        if (!hasUnhandledDirectoryRequest) state.ensureTab()
    }

    LaunchedEffect(openDirectoryRequest?.id) {
        val request = openDirectoryRequest
        if (request != null && request.id != state.lastHandledDirectoryRequestId) {
            state.lastHandledDirectoryRequestId = request.id
            state.selectTool(TerminalPanelTool.TERMINAL)
            openDirectoryTab(state, request, terminalBackground, terminalForeground)
        }
    }

    LaunchedEffect(pendingCommand?.id) {
        if (pendingCommand != null) {
            state.selectTool(TerminalPanelTool.TERMINAL)
            injectPendingCommand(state, pendingCommand, terminalBackground, terminalForeground, onPendingCommandConsumed)
        }
    }

    val terminalTabs = state.tabs
    val currentTab = state.selectedTab
    val selectedTabIndex = terminalTabs.indexOfFirst { it.id == currentTab?.id }.coerceAtLeast(0)
    val panelHeight = state.panelHeight

    // Get density for pixel to Dp conversion
    val density = androidx.compose.ui.platform.LocalDensity.current

    // Track accumulated drag for smooth resize
    var accumulatedDragY by remember { mutableStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }

    // Calculate current display height (original + accumulated drag)
    val currentDisplayHeight = if (isDragging) {
        val dragDp = with(density) { accumulatedDragY.toDp() }
        (panelHeight - dragDp).coerceIn(MIN_TERMINAL_PANEL_HEIGHT_DP.dp, MAX_TERMINAL_PANEL_HEIGHT_DP.dp)
    } else {
        panelHeight
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(currentDisplayHeight)
            .background(backgroundColor)
            .clipToBounds(), // Clip to bounds to prevent white overflow
    ) {
        // Draggable resize handle (top edge)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(MaterialTheme.colorScheme.outlineVariant)
                .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)))
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = {
                            isDragging = true
                            accumulatedDragY = 0f
                        },
                        onDragEnd = {
                            // Apply the accumulated drag to the actual height state
                            if (accumulatedDragY != 0f) {
                                val dragDp = with(density) { accumulatedDragY.toDp() }
                                state.updateHeight(state.panelHeight - dragDp)
                            }
                            isDragging = false
                            accumulatedDragY = 0f
                        },
                        onDragCancel = {
                            isDragging = false
                            accumulatedDragY = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            // Accumulate the drag movement
                            accumulatedDragY += dragAmount.y
                        },
                    )
                },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            toolRail?.invoke()

            if (toolContent != null) {
                toolContent(terminalBackground, terminalForeground, Modifier.weight(1f).fillMaxHeight())
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    panelHeader(
                        tabs = {
                            panelTabRow(selectedIndex = selectedTabIndex, tabCount = terminalTabs.size) {
                                terminalTabs.forEachIndexed { index, tab ->
                                    terminalTab(
                                        title = tab.title,
                                        selected = selectedTabIndex == index,
                                        popup = tabPopup?.takeIf { it.first == tab.id }?.second,
                                        onPopupChange = { popup -> tabPopup = popup?.let { tab.id to it } },
                                        onSelect = { state.select(tab.id) },
                                        onRename = { title -> state.rename(tab.id, title) },
                                        onClose = { state.closeTab(tab.id) },
                                    )
                                }
                            }
                        },
                        actions = {
                            panelAction(
                                icon = Icons.Default.Add,
                                contentDescription = "New Terminal",
                                onClick = { state.addTab(state.defaultDirectory) },
                            )
                            panelAction(
                                icon = Icons.Default.Close,
                                contentDescription = "Close Terminal Panel",
                                onClick = onClose,
                            )
                        },
                    )

                    // Terminal content - show selected tab
                    // Add an opaque background Box to prevent any white from showing through
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .background(backgroundColor), // This ensures dark background always shows
                    ) {
                        if (currentTab != null) {
                            // Use key() to force SwingPanel recreation when tab or workspace changes
                            key(state.generation, currentTab.id) {
                                freezableContent(
                                    frozen = TerminalFreeze.isActive(LocalAskimoWindowId.current),
                                    snapshot = { state.session(currentTab, terminalBackground, terminalForeground).component.snapshot() },
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    SwingPanel(
                                        factory = {
                                            state.session(currentTab, terminalBackground, terminalForeground).component.apply {
                                                background = terminalBackground
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Opens a tab in the requested directory and runs its initial command once the shell is ready. */
private suspend fun openDirectoryTab(
    state: TerminalPanelState,
    request: TerminalDirectoryRequest,
    backgroundColor: Color,
    foregroundColor: Color,
) {
    val tab = state.addTab(request.directory, terminalTitle(request))
    val command = request.initialCommand?.takeIf(String::isNotBlank) ?: return
    val widget = state.session(tab, backgroundColor, foregroundColor)
    val connector = withTimeoutOrNull(TERMINAL_CONNECTOR_START_TIMEOUT_MILLIS.milliseconds) { awaitReadyConnector(widget) }
    if (connector == null) {
        log.error("[terminal] connector did not become ready for {}", request.directory)
    } else {
        connector.write(command)
        connector.write("\n")
    }
}

/**
 * Injects a pending command into the active terminal tab. Waits for the PTY to start before
 * writing, which avoids double-injection from composition racing with shell startup.
 */
private suspend fun injectPendingCommand(
    state: TerminalPanelState,
    command: PendingTerminalCommand,
    backgroundColor: Color,
    foregroundColor: Color,
    onConsumed: (String) -> Unit,
) {
    state.ensureTab()
    val tab = state.selectedTab ?: return
    val widget = state.session(tab, backgroundColor, foregroundColor)
    delay(2000.milliseconds)
    val connector = widget.ttyConnector ?: return
    connector.write(command.code)
    if (command.canExecute) connector.write("\n")
    onConsumed(command.id)
}

private suspend fun awaitReadyConnector(widget: JediTermWidget): TtyConnector {
    while (true) {
        val candidate = widget.ttyConnector
        if (candidate != null && candidate.isConnected && candidate.ready()) return candidate
        delay(50.milliseconds)
    }
}

/**
 * A command waiting to be injected into the active terminal tab.
 *
 * @property code          The script/command text to send.
 * @property canExecute  When true the terminal submits immediately (appends \n).
 *                         When false the command is only pasted so the user can review it.
 * @property id            Unique id of this request, so sending the same command again is handled again.
 */
data class PendingTerminalCommand(
    val code: String,
    val canExecute: Boolean = false,
    val id: String = UUID.randomUUID().toString(),
)

data class TerminalDirectoryRequest(
    val directory: File,
    val id: String = UUID.randomUUID().toString(),
    val initialCommand: String? = null,
    val title: String? = null,
)

private fun terminalTitle(directory: File): String = "Terminal: ${directory.name.ifBlank { directory.absolutePath }}"

private fun terminalTitle(request: TerminalDirectoryRequest): String = request.title?.takeIf(String::isNotBlank) ?: terminalTitle(request.directory)
