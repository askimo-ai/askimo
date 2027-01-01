/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import io.askimo.ui.common.dialog.errorDialog
import io.askimo.ui.common.i18n.stringResource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class AppComponentsAlertDialogTest {

    @Test
    fun `close button dismisses the dialog by default`() = runComposeUiTest {
        var dismissed = 0
        setContent { themed { sampleDialog(onDismissRequest = { dismissed++ }) } }

        onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).performClick()

        assertEquals(1, dismissed)
    }

    @Test
    fun `close button uses its own request and can be hidden`() = runComposeUiTest {
        var dismissed = 0
        var closed = 0
        var closable by mutableStateOf(true)
        val close: () -> Unit = { closed++ }
        setContent {
            themed {
                sampleDialog(
                    onDismissRequest = { dismissed++ },
                    onCloseRequest = if (closable) close else null,
                )
            }
        }

        onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).performClick()
        assertEquals(1, closed)
        assertEquals(0, dismissed)

        closable = false
        waitForIdle()
        onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun `scaffold dialog close defaults to dismiss`() = runComposeUiTest {
        var dismissed = 0
        setContent {
            themed {
                AppComponents.scaffoldDialog(
                    onDismissRequest = { dismissed++ },
                    title = { Text("Settings") },
                ) {
                    Text("Content")
                }
            }
        }

        onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `lazy scaffold keeps header and actions visible and routes close separately from dismiss`() = runComposeUiTest {
        var dismissed = 0
        var closed = 0
        setContent {
            themed {
                AppComponents.scaffoldDialogLazyColumn(
                    onDismissRequest = { dismissed++ },
                    onCloseRequest = { closed++ },
                    stickyHeader = { Text("Search") },
                    actions = { Text("Done") },
                ) {
                    items(100) { index -> Text("Row $index") }
                }
            }
        }

        onNodeWithText("Row 0").assertIsDisplayed()
        onNode(hasScrollToIndexAction()).performScrollToIndex(99)
        onNodeWithText("Row 99").assertIsDisplayed()
        onNodeWithText("Search").assertIsDisplayed()
        onNodeWithText("Done").assertIsDisplayed()
        onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).performClick()
        assertEquals(1, closed)
        assertEquals(0, dismissed)
    }

    @Test
    fun `scaffold dialog close can be hidden`() = runComposeUiTest {
        setContent {
            themed {
                AppComponents.scaffoldDialog(
                    onDismissRequest = {},
                    onCloseRequest = null,
                    title = { Text("Settings") },
                ) {
                    Text("Content")
                }
            }
        }

        onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun `close button sits at the top right without widening a small dialog`() = runComposeUiTest {
        setContent { themed { sampleDialog() } }

        val dialog = dialogBounds()
        val close = onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).getUnclippedBoundsInRoot()

        assertEquals(MATERIAL_MIN_DIALOG_WIDTH, dialog.width.value, 0.5f)
        assertTrue(close.top - dialog.top < 24.dp, "close button $close is not at the top of $dialog")
        assertTrue(dialog.right - close.right < 24.dp, "close button $close is not at the right of $dialog")
        assertTrue(close.width <= 48.dp, "close button $close is stretched")
    }

    @Test
    fun `title keeps clear of the close button`() = runComposeUiTest {
        setContent {
            themed { sampleDialog(title = { Text("Delete session?", Modifier.fillMaxWidth().testTag("title")) }) }
        }

        val title = onNodeWithTag("title").getUnclippedBoundsInRoot()
        val close = onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).getUnclippedBoundsInRoot()

        assertTrue(title.right <= close.left, "title $title runs under the close button $close")
    }

    @Test
    fun `buttons end at the content edge with confirm to the right of dismiss`() = runComposeUiTest {
        setContent { themed { sampleDialog() } }

        val dialog = dialogBounds()
        val confirm = onNodeWithTag("confirm").getUnclippedBoundsInRoot()
        val dismiss = onNodeWithTag("dismiss").getUnclippedBoundsInRoot()

        assertEquals(24f, (dialog.right - confirm.right).value, 0.5f)
        assertTrue(dismiss.right <= confirm.left, "dismiss $dismiss is not left of confirm $confirm")
    }

    @Test
    fun `error dialog has a single close button that dismisses it`() = runComposeUiTest {
        var dismissed = 0
        lateinit var closeLabel: String
        setContent {
            themed {
                closeLabel = stringResource("dialog.close")
                errorDialog(title = "Failed", message = "Something went wrong", onDismiss = { dismissed++ })
            }
        }

        onAllNodesWithContentDescription(closeLabel).assertCountEquals(1)
        onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).performClick()

        assertEquals(1, dismissed)
    }

    @Test
    fun `alert and scaffold dialogs render a plain title in the dialog title style`() = runComposeUiTest {
        lateinit var expected: TextStyle
        setContent {
            themed {
                expected = AppTextStyles.dialogTitle
                sampleDialog(title = { Text("Delete session?", Modifier.testTag("alertTitle")) })
                AppComponents.scaffoldDialog(
                    onDismissRequest = {},
                    title = { Text("Settings", Modifier.testTag("scaffoldTitle")) },
                ) {
                    Text("Content")
                }
            }
        }

        listOf("alertTitle", "scaffoldTitle").forEach { tag ->
            val style = textStyle(onNodeWithTag(tag))
            assertEquals(expected.fontSize, style.fontSize, tag)
            assertEquals(FontWeight.SemiBold, style.fontWeight, tag)
        }
    }

    private fun ComposeUiTest.dialogBounds(): DpRect = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle))
        .getUnclippedBoundsInRoot()

    private fun textStyle(node: SemanticsNodeInteraction): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single().layoutInput.style
    }

    @Composable
    private fun themed(content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings(), content)
    }

    @Composable
    private fun sampleDialog(
        onDismissRequest: () -> Unit = {},
        onCloseRequest: (() -> Unit)? = onDismissRequest,
        title: @Composable () -> Unit = { Text("Delete session?") },
    ) {
        AppComponents.alertDialog(
            onDismissRequest = onDismissRequest,
            onCloseRequest = onCloseRequest,
            title = title,
            text = { Text("This cannot be undone.") },
            confirmButton = { TextButton(onClick = {}, modifier = Modifier.testTag("confirm")) { Text("Delete") } },
            dismissButton = { TextButton(onClick = {}, modifier = Modifier.testTag("dismiss")) { Text("Cancel") } },
        )
    }

    private companion object {
        const val MATERIAL_MIN_DIALOG_WIDTH = 280f
    }
}
