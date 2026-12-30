/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.layout.width
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.common.footer.LocalFooterSlot
import io.askimo.ui.common.footer.footerContentLayout
import io.askimo.ui.common.footer.rememberFooterSlot
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentFooterStatusTest {

    @Test
    fun `footer line opens dialog and requests a valid line`(@TempDir tempDir: Path) {
        val file = Files.writeString(tempDir.resolve("Target.kt"), "one\ntwo\nthree")
        val activePath = file.toFile().absoluteFile.normalize().path
        val session = AgentWorkspaceDocumentSessions.get(activePath)
        runBlocking { withTimeout(5_000.milliseconds) { session.state.first { it.isLoaded } } }
        var requestedLine: Int? = null

        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        val slot = rememberFooterSlot()
                        CompositionLocalProvider(LocalFooterSlot provides slot) {
                            agentFooterContent(
                                workspaceRoot = tempDir.toFile(),
                                activePath = activePath,
                                cursor = AgentEditorCursor(activePath, line = 2, column = 1),
                                onOpenFile = {},
                                onRevealFile = {},
                                onGoToLine = { requestedLine = it },
                            )
                            slot.content?.let { content ->
                                footerContentLayout(
                                    start = content.start,
                                    center = content.center,
                                    end = content.end,
                                    modifier = Modifier.width(500.dp),
                                )
                            }
                        }
                    }
                }

                onNodeWithText("Ln 2, Col 1").performClick()
                onNodeWithText("Go to Line").assertIsDisplayed()
                onNode(hasSetTextAction()).performTextReplacement("4")
                onNodeWithText("Go").performClick()
                onNodeWithText("Enter a line number between 1 and 3.").assertIsDisplayed()
                assertNull(requestedLine)

                onNode(hasSetTextAction()).performTextReplacement("3")
                onNodeWithText("Go").performClick()
                assertEquals(3, requestedLine)
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(activePath)
        }
    }
}
