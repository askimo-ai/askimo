/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.jediterm.terminal.HyperlinkStyle
import com.jediterm.terminal.TerminalColor
import com.jediterm.terminal.TextStyle
import com.jediterm.terminal.TtyConnector
import com.jediterm.terminal.ui.JediTermWidget
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider
import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import io.askimo.core.logging.currentFileLogger
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JScrollBar
import javax.swing.UIManager
import javax.swing.plaf.basic.BasicScrollBarUI
import kotlin.time.Duration.Companion.milliseconds

private const val TERMINAL_CONNECTOR_START_TIMEOUT_MILLIS = 15_000L
private val log = currentFileLogger()

/**
 * Terminal panel component with tabbed interface using JediTerm.
 * Tabs, height, and visibility come from [state], which persists them per workspace.
 */
@Composable
fun terminalPanel(
    state: TerminalPanelState,
    onClose: () -> Unit,
    pendingCommand: PendingTerminalCommand? = null,
    onPendingCommandConsumed: (String) -> Unit = {},
    openDirectoryRequest: TerminalDirectoryRequest? = null,
    modifier: Modifier = Modifier,
) {
    key(state) {
        terminalPanelContent(
            state = state,
            onClose = onClose,
            pendingCommand = pendingCommand,
            onPendingCommandConsumed = onPendingCommandConsumed,
            openDirectoryRequest = openDirectoryRequest,
            modifier = modifier,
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
            openDirectoryTab(state, request, terminalBackground, terminalForeground)
        }
    }

    LaunchedEffect(pendingCommand?.id) {
        if (pendingCommand != null) {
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

        // Terminal header with tabs
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Tabs - use key to force recomposition when tabs change. The tab row crashes when
                // empty, which happens for a frame before the first tab is created.
                if (terminalTabs.isNotEmpty()) {
                    key(terminalTabs.size, selectedTabIndex) {
                        SecondaryScrollableTabRow(
                            selectedTabIndex = selectedTabIndex,
                            edgePadding = 0.dp,
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            divider = {},
                            modifier = Modifier.weight(1f, fill = false),
                        ) {
                            terminalTabs.forEachIndexed { index, tab ->
                                terminalTab(
                                    title = tab.title,
                                    selected = selectedTabIndex == index,
                                    popup = tabPopup?.takeIf { it.first == tab.id }?.second,
                                    onPopupChange = { popup -> tabPopup = popup?.let { tab.id to it } },
                                    onSelect = { state.select(tab.id) },
                                    onRename = { title -> state.rename(tab.id, title) },
                                    onClose = { state.closeTab(tab.id) },
                                    modifier = Modifier.padding(horizontal = Spacing.extraSmall),
                                )
                            }
                        }
                    }
                }

                // Add new terminal button
                IconButton(
                    onClick = { state.addTab(state.defaultDirectory) },
                    modifier = Modifier
                        .size(32.dp)
                        .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR))),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "New Terminal",
                        modifier = Modifier.size(20.dp),
                    )
                }

                // Close panel button
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(32.dp)
                        .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR))),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Terminal Panel",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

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
                        frozen = TerminalFreeze.isActive,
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
    if (command.couldExecute) connector.write("\n")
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
 * Creates and configures a JediTerm terminal widget with theme colors.
 */
internal fun createTerminalWidget(
    backgroundColor: Color,
    foregroundColor: Color,
    workDir: String,
): JediTermWidget {
    val settingsProvider = object : DefaultSettingsProvider() {
        private val hyperlinkColor = com.jediterm.core.Color(0x56, 0xA8, 0xFF)

        override fun getDefaultBackground(): TerminalColor = TerminalColor {
            com.jediterm.core.Color(backgroundColor.red, backgroundColor.green, backgroundColor.blue)
        }

        override fun getDefaultForeground(): TerminalColor = TerminalColor {
            com.jediterm.core.Color(foregroundColor.red, foregroundColor.green, foregroundColor.blue)
        }

        override fun getHyperlinkColor(): TextStyle = TextStyle(TerminalColor { hyperlinkColor }, null)

        override fun getHyperlinkHighlightingMode(): HyperlinkStyle.HighlightMode = HyperlinkStyle.HighlightMode.HOVER

        // Enable antialiasing for better text rendering
        override fun useAntialiasing(): Boolean = true

        // CRITICAL: Disable copy on select - this prevents automatic selection behavior
        override fun copyOnSelect(): Boolean = false

        // CRITICAL: Disable paste on middle mouse button
        override fun pasteOnMiddleMouseClick(): Boolean = false

        // Don't fill character backgrounds to prevent grid effect
        override fun shouldFillCharacterBackgroundIncludingLineSpacing(): Boolean = false

        // Set proper buffer size to prevent out of bounds errors
        override fun getBufferMaxLinesCount(): Int = 10000
    }

    return JediTermWidget(settingsProvider).apply {
        val ttyConnector = createTtyConnector(workDir)
        this.ttyConnector = ttyConnector
        addHyperlinkFilter(TerminalLinkFilter(File(workDir), ttyConnector.pid))

        // Force initial size to prevent buffer errors
        // This ensures the terminal buffer is properly initialized before rendering
        try {
            terminalPanel?.setSize(800, 600)

            // Apply theme colors to scrollbar
            terminalPanel?.let { panel ->
                applyThemeToScrollBar(panel, backgroundColor, foregroundColor)
            }
        } catch (_: Exception) {
            // Ignore if setting size fails
        }
    }
}

/**
 * Applies theme colors to JediTerm's scrollbar and other UI components.
 */
private fun applyThemeToScrollBar(panel: JComponent, bgColor: Color, fgColor: Color) {
    try {
        // Find and style the vertical scrollbar
        for (component in panel.components) {
            if (component is JScrollBar) {
                component.apply {
                    background = bgColor
                    foreground = fgColor

                    // Custom scrollbar UI with theme colors
                    setUI(object : BasicScrollBarUI() {
                        override fun configureScrollBarColors() {
                            // Thumb color (the draggable part)
                            thumbColor = Color(
                                (fgColor.red * 0.3 + bgColor.red * 0.7).toInt(),
                                (fgColor.green * 0.3 + bgColor.green * 0.7).toInt(),
                                (fgColor.blue * 0.3 + bgColor.blue * 0.7).toInt(),
                            )
                            thumbDarkShadowColor = thumbColor
                            thumbHighlightColor = thumbColor
                            thumbLightShadowColor = thumbColor

                            // Track color (the background)
                            trackColor = bgColor
                            trackHighlightColor = bgColor
                        }

                        override fun createDecreaseButton(orientation: Int) = JButton().apply { preferredSize = Dimension(0, 0) }

                        override fun createIncreaseButton(orientation: Int) = JButton().apply { preferredSize = Dimension(0, 0) }
                    })
                }
            }
        }

        // Calculate outline/border color (similar to AppComponents.outlineVariant)
        val outlineColor = Color(
            (fgColor.red * 0.15 + bgColor.red * 0.85).toInt(),
            (fgColor.green * 0.15 + bgColor.green * 0.85).toInt(),
            (fgColor.blue * 0.15 + bgColor.blue * 0.85).toInt(),
        )

        // Calculate surfaceVariant color (for text field background)
        val surfaceVariantColor = Color(
            (fgColor.red * 0.08 + bgColor.red * 0.92).toInt(),
            (fgColor.green * 0.08 + bgColor.green * 0.92).toInt(),
            (fgColor.blue * 0.08 + bgColor.blue * 0.92).toInt(),
        )

        // Calculate button background (subtle)
        val buttonBgColor = Color(
            (fgColor.red * 0.12 + bgColor.red * 0.88).toInt(),
            (fgColor.green * 0.12 + bgColor.green * 0.88).toInt(),
            (fgColor.blue * 0.12 + bgColor.blue * 0.88).toInt(),
        )

        // Set UIManager defaults for find dialog and other components
        UIManager.put("TextField.background", surfaceVariantColor)
        UIManager.put("TextField.foreground", fgColor)
        UIManager.put("TextField.caretForeground", fgColor)
        UIManager.put("TextField.border", BorderFactory.createLineBorder(outlineColor, 1))

        UIManager.put("Panel.background", bgColor)
        UIManager.put("Panel.foreground", fgColor)

        UIManager.put("Button.background", buttonBgColor)
        UIManager.put("Button.foreground", fgColor)

        // Checkbox styling for "Ignore Case" checkbox in find dialog
        UIManager.put("CheckBox.background", bgColor)
        UIManager.put("CheckBox.foreground", fgColor)
        UIManager.put("CheckBox.select", fgColor) // Checkmark color
        UIManager.put("CheckBox.border", BorderFactory.createLineBorder(outlineColor, 1))

        // Label styling (for "Find:" label)
        UIManager.put("Label.background", bgColor)
        UIManager.put("Label.foreground", fgColor)
    } catch (_: Exception) {
        // Ignore if theming fails
    }
}

/**
 * Creates a PTY connector for the terminal.
 * Automatically detects the shell based on the operating system.
 */
private fun createTtyConnector(workDir: String): PtyTtyConnector {
    val shell = getShellCommand()

    val envs = mutableMapOf<String, String>()
    envs.putAll(System.getenv())
    envs["TERM"] = "xterm-256color"

    // Fix DEVELOPER_DIR for macOS to avoid xcrun errors
    if (System.getProperty("os.name").lowercase().contains("mac")) {
        // Only set DEVELOPER_DIR if it's not already set or points to invalid path
        val currentDevDir = envs["DEVELOPER_DIR"]
        if (currentDevDir == null || !File(currentDevDir).exists()) {
            // Find valid developer directory by checking common paths directly
            val validPath = findXcodeDeveloperPath()
            if (validPath != null) {
                envs["DEVELOPER_DIR"] = validPath
            } else {
                // If no valid path found, remove DEVELOPER_DIR to avoid confusing error messages
                envs.remove("DEVELOPER_DIR")
            }
        }
    }

    val process = PtyProcessBuilder()
        .setCommand(arrayOf(shell))
        .setDirectory(workDir)
        .setEnvironment(envs)
        .start()

    return PtyTtyConnector(process)
}

/**
 * Finds the Xcode developer path on macOS by checking common locations.
 * Does NOT execute xcode-select to avoid triggering xcrun errors.
 */
private fun findXcodeDeveloperPath(): String? {
    // Check common paths in order of preference
    val commonPaths = listOf(
        "/Library/Developer/CommandLineTools", // Most common - Command Line Tools
        "/Applications/Xcode.app/Contents/Developer", // Full Xcode installation
        "/Applications/Xcode-beta.app/Contents/Developer", // Beta Xcode
    )

    return commonPaths.firstOrNull { path ->
        val dir = File(path)
        dir.exists() && dir.isDirectory
    }
}

/**
 * Determines the appropriate shell command based on the operating system.
 */
private fun getShellCommand(): String {
    val os = System.getProperty("os.name").lowercase()

    return when {
        os.contains("win") -> {
            // Try PowerShell first, fall back to cmd
            val pwsh = System.getenv("SystemRoot")?.let { "$it\\System32\\WindowsPowerShell\\v1.0\\powershell.exe" }
            if (pwsh != null && File(pwsh).exists()) {
                pwsh
            } else {
                "cmd.exe"
            }
        }

        os.contains("mac") -> {
            // macOS: prefer zsh (default since Catalina)
            System.getenv("SHELL") ?: "/bin/zsh"
        }

        else -> {
            // Linux/Unix: use user's default shell
            System.getenv("SHELL") ?: "/bin/bash"
        }
    }
}

/**
 * A command waiting to be injected into the active terminal tab.
 *
 * @param code          The script/command text to send.
 * @param couldExecute  When true the terminal submits immediately (appends \n).
 *                      When false the command is only pasted so the user can review it.
 */
data class PendingTerminalCommand(
    val code: String,
    val couldExecute: Boolean = false,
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

/**
 * Wrapper for PtyProcess to implement TtyConnector interface.
 */
private class PtyTtyConnector(private val process: PtyProcess) : TtyConnector {
    val pid: Long? get() = runCatching { process.pid() }.getOrNull()

    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        val bytes = ByteArray(length)
        val bytesRead = process.inputStream.read(bytes, 0, length)
        if (bytesRead <= 0) return bytesRead

        val str = String(bytes, 0, bytesRead, StandardCharsets.UTF_8)
        str.toCharArray(buf, offset, 0, minOf(str.length, length))
        return minOf(str.length, length)
    }

    override fun write(bytes: ByteArray) {
        process.outputStream.write(bytes)
        process.outputStream.flush()
    }

    override fun write(string: String) {
        write(string.toByteArray(StandardCharsets.UTF_8))
    }

    override fun isConnected(): Boolean = process.isAlive

    override fun waitFor(): Int = process.waitFor()

    override fun close() {
        process.destroy()
    }

    override fun getName(): String = "Local Terminal"

    override fun ready(): Boolean = true

    @Suppress("OVERRIDE_DEPRECATION")
    override fun resize(termWinSize: Dimension) {
        if (process.isAlive) {
            try {
                process.winSize = WinSize(termWinSize.width, termWinSize.height)
            } catch (_: Exception) {
                // Ignore resize errors
            }
        }
    }
}
