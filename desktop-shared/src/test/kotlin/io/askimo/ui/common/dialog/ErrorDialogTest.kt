/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.dialog

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ErrorDialogTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    @Test
    fun `message expansion respects length and line boundaries`() = runComposeUiTest {
        var message by mutableStateOf("x".repeat(300))
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                errorDialog(title = "Error title", message = message, onDismiss = {})
            }
        }
        onNodeWithText(text("action.show.more")).assertDoesNotExist()
        runOnIdle { message = "one\ntwo\nthree\nfour" }
        onNodeWithText(text("action.show.more")).assertDoesNotExist()

        runOnIdle { message = "x".repeat(301) }
        onNodeWithText(text("action.show.more")).assertExists()
        assertEquals(4, onNodeWithText(message).layout().layoutInput.maxLines)
        onNodeWithText(text("action.show.more")).performClick()
        assertEquals(Int.MAX_VALUE, onNodeWithText(message).layout().layoutInput.maxLines)
        onNodeWithText(text("action.show.less")).performClick()
        assertEquals(4, onNodeWithText(message).layout().layoutInput.maxLines)

        runOnIdle { message = "one\ntwo\nthree\nfour\nfive" }
        onNodeWithText(text("action.show.more")).assertExists()
    }

    @Test
    fun `details and message expansion toggle independently`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                errorDialog(
                    title = "Error title",
                    message = "one\ntwo\nthree\nfour\nfive",
                    details = "Detailed cause",
                    onDismiss = {},
                )
            }
        }
        onNodeWithText("Detailed cause").assertDoesNotExist()
        onNodeWithText("Show details").performClick()
        onNodeWithText("Detailed cause").assertExists()
        onNodeWithText(text("action.show.more")).performClick()
        onNodeWithText("Hide details").performClick()
        onNodeWithText("Detailed cause").assertDoesNotExist()
        onNodeWithText(text("action.show.less")).assertExists()
        onNodeWithText("Show details").performClick()
        onNodeWithText("Detailed cause").assertExists()
        onNodeWithText(text("action.show.less")).performClick()
        onNodeWithText("Detailed cause").assertExists()
    }

    @Test
    fun `explicit link takes precedence over automatic links and partial links fall back`() = runComposeUiTest {
        val message = "Visit https://example.com/inline"
        var label by mutableStateOf<String?>(null)
        var url by mutableStateOf<String?>(null)
        val opened = mutableListOf<String>()
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    errorDialog(title = "Error title", message = message, onDismiss = {}, linkText = label, linkUrl = url)
                }
            }
        }
        fun messageText(): AnnotatedString = onNodeWithText(message, substring = true).annotatedText()
        fun urls(value: AnnotatedString): List<String> = value.getLinkAnnotations(0, value.length).map { (it.item as LinkAnnotation.Url).url }
        fun clickLink(fragment: String) {
            val node = onNodeWithText(message, substring = true)
            val layout = node.layout()
            val offset = layout.layoutInput.text.text.indexOf(fragment)
            val target = layout.getBoundingBox(offset).center
            node.performTouchInput { click(target) }
        }

        assertEquals(listOf("https://example.com/inline"), urls(messageText()))
        clickLink("https://example.com/inline")
        runOnIdle { assertEquals(listOf("https://example.com/inline"), opened) }
        runOnIdle { label = "Provider help" }
        assertEquals(message, messageText().text)
        assertEquals(listOf("https://example.com/inline"), urls(messageText()))
        runOnIdle { url = "https://example.com/help" }
        assertEquals("$message\n\nProvider help", messageText().text)
        assertEquals(listOf("https://example.com/help"), urls(messageText()))
        clickLink("Provider help")
        runOnIdle { assertEquals(listOf("https://example.com/inline", "https://example.com/help"), opened) }
        runOnIdle { label = null }
        assertEquals(message, messageText().text)
        assertEquals(listOf("https://example.com/inline"), urls(messageText()))
    }

    @Test
    fun `action requires label and callback and dismisses before invoking it`() = runComposeUiTest {
        var label by mutableStateOf<String?>("Configure")
        var action by mutableStateOf<(() -> Unit)?>(null)
        val order = mutableListOf<String>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                errorDialog(title = "Error title", message = "Failure", onDismiss = { order += "dismiss" }, actionLabel = label, action = action)
            }
        }
        onNodeWithText("Configure").assertDoesNotExist()
        runOnIdle {
            label = null
            action = { order += "action" }
        }
        onNodeWithText("Configure").assertDoesNotExist()
        runOnIdle { label = "Configure" }
        onNodeWithText("Configure").performClick()
        runOnIdle { assertEquals(listOf("dismiss", "action"), order) }
        onNodeWithText(text("action.ok")).performClick()
        runOnIdle { assertEquals(listOf("dismiss", "action", "dismiss"), order) }
    }

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertTrue(layouts.isNotEmpty())
        return layouts.first()
    }

    private fun SemanticsNodeInteraction.annotatedText(): AnnotatedString = fetchSemanticsNode().config[SemanticsProperties.Text].single()
}
