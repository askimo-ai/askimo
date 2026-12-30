/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jediterm.terminal.TtyConnector
import com.jediterm.terminal.ui.JediTermWidget
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider
import io.askimo.core.db.DatabaseManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateStore
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import androidx.compose.ui.graphics.Color as ComposeColor
import java.awt.Color as AwtColor

private const val PANEL_TOP_DP = 300

/**
 * Drives [terminalPanelContent] with fake shells and a stand-in for the Swing terminal view, so the
 * panel's tabs, resizing, directory requests and command injection can be checked without a PTY.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class TerminalPanelTest {

    @TempDir
    lateinit var dir: File

    private lateinit var database: DatabaseManager
    private lateinit var root: File

    private class FakeConnector(var connected: Boolean = true) : TtyConnector {
        val written = mutableListOf<String>()

        override fun read(buf: CharArray, offset: Int, length: Int) = -1

        override fun write(bytes: ByteArray) {
            written += String(bytes)
        }

        override fun write(string: String) {
            written += string
        }

        override fun isConnected() = connected

        override fun waitFor() = 0

        override fun ready() = true

        override fun getName() = "fake"

        override fun close() {}
    }

    private class Shell(val directory: String, val background: AwtColor, val foreground: AwtColor, val connector: FakeConnector)

    private class ShownView(val tabId: String, val background: AwtColor, val foreground: AwtColor)

    private val shells = mutableListOf<Shell>()
    private val views = mutableListOf<ShownView>()
    private val toolColors = mutableListOf<Pair<AwtColor, AwtColor>>()
    private val consumed = mutableListOf<String>()
    private var closes = 0
    private var shellsAreConnected = true
    private var theme: ColorScheme? = null
    private var panelHeightPx by mutableStateOf(0)

    private var pending by mutableStateOf<PendingTerminalCommand?>(null)
    private var request by mutableStateOf<TerminalDirectoryRequest?>(null)

    @BeforeEach
    fun openWorkspace() {
        database = DatabaseManager.getInMemoryTestInstance(this)
        root = File(dir, "workspace").apply { mkdirs() }.canonicalFile
    }

    @AfterEach
    fun closeDatabase() {
        database.close()
    }

    private fun newState(): TerminalPanelState {
        val store = WorkspaceStateStore(database.getAgentWorkspaceStateRepository())
        val state = TerminalPanelState(store) { directory, background, foreground ->
            val connector = FakeConnector(connected = shellsAreConnected)
            shells += Shell(directory, background, foreground, connector)
            JediTermWidget(DefaultSettingsProvider()).apply { ttyConnector = connector }
        }
        state.bind(WorkspaceStateContext(database.getWorkspaceRepository().upsertByPath(root)), WorkspaceTerminalState())
        return state
    }

    private fun subDirectory(name: String) = File(root, name).apply { mkdirs() }

    private fun ComposeUiTest.show(state: TerminalPanelState, withToolHost: Boolean = false) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                theme = MaterialTheme.colorScheme
                // The spacer puts the panel's top edge at y = 300, like a panel docked under other content.
                Column {
                    Spacer(Modifier.height(PANEL_TOP_DP.dp))
                    terminalPanelContent(
                        state = state,
                        onClose = { closes++ },
                        pendingCommand = pending,
                        onPendingCommandConsumed = { consumed += it },
                        openDirectoryRequest = request,
                        modifier = Modifier.onSizeChanged { panelHeightPx = it.height },
                        toolRail = if (withToolHost) {
                            { Text("tool rail") }
                        } else {
                            null
                        },
                        toolContent = if (withToolHost) {
                            { background, foreground, modifier ->
                                toolColors += background to foreground
                                Box(modifier) { Text("tool content") }
                            }
                        } else {
                            null
                        },
                        terminalView = { tab, background, foreground ->
                            views += ShownView(tab.id, background, foreground)
                            Text("view of ${tab.title}")
                        },
                    )
                }
            }
        }
        waitForIdle()
    }

    private fun awt(color: ComposeColor) = AwtColor(color.toArgb())

    private fun TerminalPanelState.titles() = tabs.map { it.title }

    // ── tabs ─────────────────────────────────────────────────────────────────

    @Test
    fun `a panel without tabs opens a first terminal in the workspace directory`() = runComposeUiTest {
        val state = newState()

        show(state)

        assertEquals(listOf("Terminal 1"), state.titles())
        assertEquals(root.absolutePath, state.tabs.single().directory)
        assertEquals(state.tabs.single().id, state.selectedTabId)
        onNodeWithText("Terminal 1").assertExists()
        onNodeWithText("view of Terminal 1").assertExists()
        assertTrue(shells.isEmpty(), "showing the panel must not start a shell by itself")
    }

    @Test
    fun `the terminal view gets the surface colors of the theme`() = runComposeUiTest {
        show(newState())

        val view = views.last()
        assertEquals(awt(theme!!.surface), view.background)
        assertEquals(awt(theme!!.onSurface), view.foreground)
    }

    @Test
    fun `New Terminal adds a tab in the workspace directory and selects it`() = runComposeUiTest {
        val state = newState()
        show(state)

        onNodeWithContentDescription("New Terminal").performClick()
        waitForIdle()

        assertEquals(listOf("Terminal 1", "Terminal 2"), state.titles())
        assertEquals("Terminal 2", state.selectedTab?.title)
        assertEquals(root.absolutePath, state.tabs.last().directory)
        onNodeWithText("view of Terminal 2").assertExists()
    }

    @Test
    fun `clicking a tab selects it`() = runComposeUiTest {
        val state = newState()
        show(state)
        onNodeWithContentDescription("New Terminal").performClick()
        waitForIdle()

        onNodeWithText("Terminal 1").performClick()
        waitForIdle()

        assertEquals("Terminal 1", state.selectedTab?.title)
        onNodeWithText("view of Terminal 1").assertExists()
    }

    @Test
    fun `Close Terminal Panel reports the close`() = runComposeUiTest {
        show(newState())

        onNodeWithContentDescription("Close Terminal Panel").performClick()

        assertEquals(1, closes)
    }

    @Test
    fun `renaming through the tab menu renames only the tab that was clicked`() = runComposeUiTest {
        val state = newState()
        show(state)
        onNodeWithContentDescription("New Terminal").performClick()
        waitForIdle()

        onNodeWithText("Terminal 2").performMouseInput { rightClick() }
        onNodeWithText("Rename Session").performClick()
        val field = onNode(hasSetTextAction())
        field.performTextReplacement("Build server")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()

        assertEquals(listOf("Terminal 1", "Build server"), state.titles())
        onAllNodesWithText("Rename Session").assertCountEquals(0)
    }

    @Test
    fun `closing a tab from its menu closes that tab`() = runComposeUiTest {
        val state = newState()
        show(state)
        onNodeWithContentDescription("New Terminal").performClick()
        waitForIdle()

        onNodeWithText("Terminal 1").performMouseInput { rightClick() }
        onNodeWithText("Close").performClick()
        waitForIdle()

        assertEquals(listOf("Terminal 2"), state.titles())
    }

    // ── tool host ────────────────────────────────────────────────────────────

    @Test
    fun `a tool host replaces the terminal tabs but keeps one tab ready behind it`() = runComposeUiTest {
        val state = newState()

        show(state, withToolHost = true)

        onNodeWithText("tool rail").assertExists()
        onNodeWithText("tool content").assertExists()
        onAllNodesWithContentDescription("New Terminal").assertCountEquals(0)
        assertTrue(views.isEmpty())
        assertEquals(listOf("Terminal 1"), state.titles())
        assertEquals(listOf(awt(theme!!.surface) to awt(theme!!.onSurface)), toolColors.distinct())
    }

    @Test
    fun `without a tool host there is no rail`() = runComposeUiTest {
        show(newState())

        onAllNodesWithText("tool rail").assertCountEquals(0)
    }

    // ── directory requests ───────────────────────────────────────────────────

    @Test
    fun `a directory request opens a tab named after its directory and shows the terminal tool`() = runComposeUiTest {
        val state = newState()
        state.selectTool(TerminalPanelTool.QUICK_RUNS)
        val target = subDirectory("service")
        val asked = TerminalDirectoryRequest(target)
        request = asked

        show(state)

        assertEquals(listOf("Terminal: service"), state.titles())
        assertEquals(target.absolutePath, state.tabs.single().directory)
        assertEquals(TerminalPanelTool.TERMINAL, state.selectedTool)
        assertEquals(asked.id, state.lastHandledDirectoryRequestId)
    }

    @Test
    fun `a directory request title wins unless it is blank`() = runComposeUiTest {
        val state = newState()
        request = TerminalDirectoryRequest(subDirectory("service"), title = "Build")
        show(state)
        assertEquals(listOf("Build"), state.titles())

        request = TerminalDirectoryRequest(subDirectory("api"), title = "  ")
        waitForIdle()
        assertEquals(listOf("Build", "Terminal: api"), state.titles())
    }

    @Test
    fun `a request that was already handled does not open another tab`() = runComposeUiTest {
        val state = newState()
        val asked = TerminalDirectoryRequest(subDirectory("service"))
        state.lastHandledDirectoryRequestId = asked.id
        request = asked

        show(state)

        assertEquals(listOf("Terminal 1"), state.titles())
        assertEquals(root.absolutePath, state.tabs.single().directory)
    }

    @Test
    fun `a later request adds a tab next to the open ones`() = runComposeUiTest {
        val state = newState()
        show(state)

        request = TerminalDirectoryRequest(subDirectory("service"))
        waitForIdle()

        assertEquals(listOf("Terminal 1", "Terminal: service"), state.titles())
        assertEquals("Terminal: service", state.selectedTab?.title)
    }

    @Test
    fun `a request with a command starts a shell in its directory and runs the command`() = runComposeUiTest {
        val state = newState()
        val target = subDirectory("service")
        request = TerminalDirectoryRequest(target, initialCommand = "npm test")

        show(state)
        waitForIdle()

        val shell = shells.single()
        assertEquals(target.absolutePath, shell.directory)
        assertEquals(listOf("npm test", "\n"), shell.connector.written)
    }

    @Test
    fun `a request with a blank command starts no shell`() = runComposeUiTest {
        request = TerminalDirectoryRequest(subDirectory("service"), initialCommand = "   ")

        show(newState())
        waitForIdle()

        assertTrue(shells.isEmpty())
    }

    @Test
    fun `a shell that never becomes ready gets no command`() = runComposeUiTest {
        shellsAreConnected = false
        request = TerminalDirectoryRequest(subDirectory("service"), initialCommand = "npm test")
        mainClock.autoAdvance = false

        show(newState())
        mainClock.advanceTimeBy(16_000)

        assertTrue(shells.single().connector.written.isEmpty())
    }

    // ── pending commands ─────────────────────────────────────────────────────

    @Test
    fun `a pending command is pasted into the shell once it has had time to start`() = runComposeUiTest {
        val state = newState()
        state.selectTool(TerminalPanelTool.QUICK_RUNS)
        val command = PendingTerminalCommand("echo hi")
        pending = command
        mainClock.autoAdvance = false

        show(state)
        mainClock.advanceTimeBy(1_900)
        assertTrue(shells.single().connector.written.isEmpty(), "the shell needs about two seconds")
        assertTrue(consumed.isEmpty())

        mainClock.advanceTimeBy(300)

        val shell = shells.single()
        assertEquals(root.absolutePath, shell.directory)
        assertEquals(listOf("echo hi"), shell.connector.written)
        assertEquals(listOf(command.id), consumed)
        assertEquals(TerminalPanelTool.TERMINAL, state.selectedTool)
    }

    @Test
    fun `a pending command that can execute is submitted`() = runComposeUiTest {
        pending = PendingTerminalCommand("echo hi", canExecute = true)
        mainClock.autoAdvance = false

        show(newState())
        mainClock.advanceTimeBy(2_500)

        assertEquals(listOf("echo hi", "\n"), shells.single().connector.written)
    }

    @Test
    fun `a pending command is injected again only when its id changes`() = runComposeUiTest {
        val first = PendingTerminalCommand("one")
        pending = first
        mainClock.autoAdvance = false
        show(newState())
        mainClock.advanceTimeBy(2_500)

        pending = first.copy(code = "same id")
        mainClock.advanceTimeBy(2_500)
        assertEquals(listOf("one"), shells.single().connector.written)

        pending = PendingTerminalCommand("two")
        mainClock.advanceTimeBy(2_500)
        assertEquals(listOf("one", "two"), shells.single().connector.written)
        assertEquals(2, consumed.size)
    }

    @Test
    fun `without a pending command no shell is started`() = runComposeUiTest {
        mainClock.autoAdvance = false

        show(newState())
        mainClock.advanceTimeBy(3_000)

        assertTrue(shells.isEmpty())
        assertTrue(consumed.isEmpty())
    }

    @Test
    fun `a titled pending command runs in a new tab of that name and leaves the open terminal alone`() = runComposeUiTest {
        val state = newState()
        state.selectTool(TerminalPanelTool.QUICK_RUNS)
        pending = PendingTerminalCommand("npm run dev", canExecute = true)
        mainClock.autoAdvance = false
        show(state)
        mainClock.advanceTimeBy(2_500)

        val setup = PendingTerminalCommand("goose configure", canExecute = true, title = "Configuring Goose")
        pending = setup
        mainClock.advanceTimeBy(500)

        assertEquals(listOf("Terminal 1", "Configuring Goose"), state.titles())
        assertEquals("Configuring Goose", state.selectedTab?.title)
        assertEquals(TerminalPanelTool.TERMINAL, state.selectedTool)
        assertEquals(listOf("npm run dev", "\n"), shells[0].connector.written)
        assertEquals(root.absolutePath, shells[1].directory)
        assertEquals(listOf("goose configure", "\n"), shells[1].connector.written)
        assertEquals(setup.id, consumed.last())
    }

    @Test
    fun `a titled pending command in an empty panel opens only its own tab`() = runComposeUiTest {
        val state = newState()
        pending = PendingTerminalCommand("goose configure", canExecute = true, title = "Configuring Goose")

        show(state)
        waitForIdle()

        assertEquals(listOf("Configuring Goose"), state.titles())
        assertEquals(listOf("goose configure", "\n"), shells.single().connector.written)
    }

    // ── resizing ─────────────────────────────────────────────────────────────

    private fun ComposeUiTest.dragHandle(deltaY: Float, release: Boolean = true) {
        onRoot().performMouseInput {
            moveTo(Offset(100f, PANEL_TOP_DP + 2f))
            press()
            moveBy(Offset(0f, deltaY))
            if (release) release()
        }
        waitForIdle()
    }

    private fun assertHeight(expectedDp: Int, actual: Dp, message: String? = null) {
        // The drag distance goes through pixel math, which can leave a fraction of a dp.
        assertEquals(expectedDp.toFloat(), actual.value, 1f, message)
    }

    @Test
    fun `the panel starts at the saved height`() = runComposeUiTest {
        val state = newState()

        show(state)

        assertEquals(state.panelHeight.value.toInt(), panelHeightPx)
        assertEquals(DEFAULT_TERMINAL_PANEL_HEIGHT_DP, panelHeightPx)
    }

    @Test
    fun `dragging the top edge up resizes live and saves the height on release`() = runComposeUiTest {
        val state = newState()
        show(state)

        dragHandle(deltaY = -50f, release = false)
        assertEquals(DEFAULT_TERMINAL_PANEL_HEIGHT_DP + 50, panelHeightPx, "the panel follows the pointer")
        assertEquals(DEFAULT_TERMINAL_PANEL_HEIGHT_DP.dp, state.panelHeight, "nothing is saved mid-drag")

        onRoot().performMouseInput { release() }
        waitForIdle()

        assertHeight(DEFAULT_TERMINAL_PANEL_HEIGHT_DP + 50, state.panelHeight)
        assertEquals(DEFAULT_TERMINAL_PANEL_HEIGHT_DP + 50, panelHeightPx)
    }

    @Test
    fun `dragging down shrinks the panel but never below the minimum`() = runComposeUiTest {
        val state = newState()
        show(state)

        dragHandle(deltaY = 60f)
        assertHeight(DEFAULT_TERMINAL_PANEL_HEIGHT_DP - 60, state.panelHeight)

        dragHandle(deltaY = 400f)
        assertEquals(MIN_TERMINAL_PANEL_HEIGHT_DP.dp, state.panelHeight)
        assertEquals(MIN_TERMINAL_PANEL_HEIGHT_DP, panelHeightPx)
    }
}
