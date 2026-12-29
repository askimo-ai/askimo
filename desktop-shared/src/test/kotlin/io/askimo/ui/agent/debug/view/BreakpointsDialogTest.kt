/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.db.DatabaseManager
import io.askimo.core.debug.Breakpoint
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class BreakpointsDialogTest {

    @Test
    fun `lists the breakpoints by file with their code, and turns them on or off, removes and opens them`(@TempDir tempDir: Path) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@BreakpointsDialogTest)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val root = tempDir.toFile().canonicalFile.toPath()
            val app = write(root.resolve("App.java"), "class App {\n    int a = 1;\n    int b = 2;\n}\n")
            val lib = write(root.resolve("lib/Lib.java"), "class Lib {}\n")
            val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root.toFile())
            val store = BreakpointStore(WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository()), MutableStateFlow(workspace), scope)
            withTimeout(5_000) { store.isReady.first { it } }
            store.toggle(app.toFile(), 2)
            store.toggle(app.toFile(), 3)
            store.toggle(lib.toFile(), 1)
            store.setEnabled(listOf(Breakpoint(app, 3)), isEnabled = false)
            val opened = mutableListOf<Breakpoint>()
            var dismissed = 0

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        breakpointsDialog(store, root, onOpen = { opened += it }, onDismiss = { dismissed++ })
                    }
                }
                waitUntil(timeoutMillis = 5_000) { exists(hasText("int b = 2;")) }
                onNodeWithText("lib/Lib.java").assertExists()
                onNodeWithTag(breakpointFileTestTag("App.java")).assert(hasToggleState(ToggleableState.Indeterminate))
                checkbox("App.java", 2).assertIsOn()
                checkbox("App.java", 3).assertIsOff()

                onNodeWithTag(breakpointFileTestTag("App.java")).performClick()
                waitForIdle()
                assertEquals(listOf(Breakpoint(app, 2), Breakpoint(app, 3), Breakpoint(lib, 1)), store.breakpoints.value)

                checkbox("App.java", 2).performClick()
                waitForIdle()
                assertEquals(listOf(Breakpoint(app, 3), Breakpoint(lib, 1)), store.breakpoints.value)
                onNodeWithTag(breakpointFileTestTag("App.java")).assert(hasToggleState(ToggleableState.Indeterminate))

                onNode(hasAnyAncestor(hasTestTag(breakpointRowTestTag("lib/Lib.java", 1))) and hasContentDescription("Remove breakpoint"))
                    .performClick()
                waitForIdle()
                assertEquals(listOf(Breakpoint(app, 2), Breakpoint(app, 3)), store.entries.value.map { it.breakpoint })
                assertEquals(false, exists(hasText("lib/Lib.java")))

                onNodeWithText("Line 3").performClick()
                assertEquals(listOf(Breakpoint(app, 3)), opened)

                onNodeWithTag(BREAKPOINTS_REMOVE_ALL_TEST_TAG).performClick()
                onNodeWithText("This removes all 2 breakpoints", substring = true).assertExists()
                onNode(hasText("Remove All") and !hasTestTag(BREAKPOINTS_REMOVE_ALL_TEST_TAG)).performClick()
                waitForIdle()
                assertEquals(emptyList<Breakpoint>(), store.entries.value.map { it.breakpoint })
                onNodeWithText("No breakpoints yet", substring = true).assertExists()
                onNodeWithTag(BREAKPOINTS_REMOVE_ALL_TEST_TAG).assertIsNotEnabled()

                onNodeWithText("Done").performClick()
                assertEquals(1, dismissed)
            }
        } finally {
            scope.cancel()
            databaseManager.close()
        }
    }

    private fun ComposeUiTest.checkbox(path: String, line: Int) = onNode(hasAnyAncestor(hasTestTag(breakpointRowTestTag(path, line))) and isToggleable())

    private fun ComposeUiTest.exists(matcher: SemanticsMatcher): Boolean = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun hasToggleState(state: ToggleableState) = SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, state)

    private fun write(file: Path, text: String): Path {
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
        return file
    }
}
