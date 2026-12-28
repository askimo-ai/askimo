/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.ui.agent.git.model.WorkspaceGitDecoration
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalTestApi::class)
class WorkspaceGitStatusDecorationsTest {

    @Test
    fun `branch chip uses its categorical hue and detached head stays neutral`() = runComposeUiTest {
        val branch = "feature/colorful-branch"
        val label = "$branch ↑2 ↓1"
        var expectedBranchColor = Color.Transparent
        var expectedDetachedColor = Color.Transparent

        setContent {
            val colorScheme = lightColorScheme()
            askimoTheme(colorScheme, FontSettings()) {
                expectedBranchColor = AppColors.categoricalColors(
                    AppColors.CategoricalHue.forKey(branch),
                ).softContainer.compositeOver(colorScheme.surface)
                expectedDetachedColor = colorScheme.surfaceVariant.compositeOver(colorScheme.surface)
                Box(
                    modifier = Modifier
                        .size(width = 400.dp, height = 40.dp)
                        .background(colorScheme.surface)
                        .testTag("workspace-git-canvas"),
                ) {
                    workspaceGitRowLabel(
                        decoration = WorkspaceGitDecoration(
                            repo = VcsRepoInfo(Path.of("/workspace"), branch, ahead = 2, behind = 1),
                        ),
                        modifier = Modifier.fillMaxSize(),
                    ) {}
                }
            }
        }

        val branchPixel = branchChipPixel(label)
        assertColorNear(expectedBranchColor, branchPixel)

        setContent {
            val colorScheme = lightColorScheme()
            askimoTheme(colorScheme, FontSettings()) {
                Box(
                    modifier = Modifier
                        .size(width = 400.dp, height = 40.dp)
                        .background(colorScheme.surface)
                        .testTag("workspace-git-canvas"),
                ) {
                    workspaceGitRowLabel(
                        decoration = WorkspaceGitDecoration(
                            repo = VcsRepoInfo(Path.of("/workspace"), branch = null),
                        ),
                        modifier = Modifier.fillMaxSize(),
                    ) {}
                }
            }
        }

        assertColorNear(
            expectedDetachedColor,
            branchChipPixel(LocalizationManager.getString("agents.workspace.git.detached")),
        )
    }

    private fun androidx.compose.ui.test.ComposeUiTest.branchChipPixel(label: String): Color {
        waitForIdle()
        val bounds = onNodeWithText(label).fetchSemanticsNode().boundsInRoot
        val image = onNodeWithTag("workspace-git-canvas").captureToImage()
        val x = bounds.center.x.roundToInt().coerceIn(0, image.width - 1)
        val y = (bounds.top.roundToInt() + 1).coerceIn(0, image.height - 1)
        return image.toPixelMap()[x, y]
    }

    private fun assertColorNear(expected: Color, actual: Color) {
        assertTrue(abs(expected.red - actual.red) < 0.02f, "red: expected $expected, got $actual")
        assertTrue(abs(expected.green - actual.green) < 0.02f, "green: expected $expected, got $actual")
        assertTrue(abs(expected.blue - actual.blue) < 0.02f, "blue: expected $expected, got $actual")
    }
}
