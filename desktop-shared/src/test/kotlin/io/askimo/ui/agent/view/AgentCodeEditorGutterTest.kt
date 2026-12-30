/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity
import io.askimo.core.vcs.diff.LineChange
import io.askimo.core.vcs.diff.LineChangeType
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentCodeEditorGutterTest {

    @Test
    fun `a changed line's marker sits on the right border of the line numbers, not on the gutter's left edge`(@TempDir root: Path) {
        val file = root.resolve("notes.txt")
        Files.writeString(file, "one\ntwo\nthree\n")
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        try {
            runBlocking { withTimeout(10_000.milliseconds) { session.state.first { it.isLoaded } } }
            var addedColor = Color.Unspecified

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        addedColor = AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS)
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "notes.txt",
                            session = session,
                            lineChanges = listOf(LineChange(LineChangeType.ADDED, startLine = 0, endLine = 3)),
                        )
                    }
                }
                waitForIdle()
                val gutter = onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG).captureToImage()
                val pixels = gutter.toPixelMap()
                val y = with(density) { (8.dp + 4.dp).roundToPx() }
                val inset = with(density) { 1.dp.roundToPx() }

                val right = pixels[gutter.width - 1 - inset, y]
                val left = pixels[inset, y]
                assertTrue(right.isNear(addedColor), "expected the marker at the right border, got $right")
                assertFalse(left.isNear(addedColor), "expected no marker at the left edge, got $left")
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    private fun Color.isNear(other: Color) = abs(red - other.red) < 0.02f && abs(green - other.green) < 0.02f && abs(blue - other.blue) < 0.02f
}
