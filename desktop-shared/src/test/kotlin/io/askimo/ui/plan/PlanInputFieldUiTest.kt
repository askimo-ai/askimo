/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.event.internal.ReasoningEffortChangedEvent
import io.askimo.core.event.internal.ThinkingSupportDetectedEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pins the behavior of [planInputFieldWithGateway] through its UI: the text field with its send
 * button, and the reasoning effort chip that appears only for models that support thinking.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class PlanInputFieldUiTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    private val chipLabel get() = text("chat.reasoning.effort.label") + ":"

    private fun label(effort: ReasoningEffort) = text("chat.reasoning.effort.${effort.value}")

    private fun ComposeUiTest.show(
        gateway: FakePlanReasoningGateway,
        value: String = "",
        onValueChange: (TextFieldValue) -> Unit = {},
        onSend: () -> Unit = {},
        placeholder: String = "",
        enabled: Boolean = true,
        isLoading: Boolean = false,
        error: String? = null,
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                planInputFieldWithGateway(
                    gateway = gateway,
                    value = TextFieldValue(value),
                    onValueChange = onValueChange,
                    onSend = onSend,
                    placeholder = placeholder,
                    enabled = enabled,
                    isLoading = isLoading,
                    error = error,
                    sendContentDescription = "Send it",
                )
            }
        }
    }

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.chipShown() = exists(chipLabel)

    private fun ComposeUiTest.openMenu() {
        onNodeWithText(chipLabel).performClick()
        waitUntil(timeoutMillis = 30_000) { exists(label(ReasoningEffort.OFF)) }
    }

    private fun ComposeUiTest.choose(effort: ReasoningEffort) {
        onNode(hasClickAction() and hasText(label(effort))).performClick()
    }

    // The menu is drawn after the chip, so its text is the last one with the label.
    private fun ComposeUiTest.menuItemWeight(effort: ReasoningEffort): FontWeight? {
        val layouts = mutableListOf<TextLayoutResult>()
        onAllNodes(hasText(label(effort)), useUnmergedTree = true).onLast()
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().layoutInput.style.fontWeight
    }

    private fun ComposeUiTest.detectThinking(gateway: FakePlanReasoningGateway, provider: ModelProvider, model: String, supported: Boolean) {
        waitUntil(timeoutMillis = 30_000) { gateway.eventFlow.subscriptionCount.value > 0 }
        gateway.eventFlow.tryEmit(ThinkingSupportDetectedEvent(provider = provider, model = model, isThinkingSupported = supported))
    }

    // ── text field and send ──────────────────────────────────────────────────

    @Test
    fun `shows the placeholder while the field is empty`() = runComposeUiTest {
        show(FakePlanReasoningGateway(), placeholder = "Ask the plan")

        assertTrue(exists("Ask the plan"))
    }

    @Test
    fun `typing reports the new text`() = runComposeUiTest {
        var typed = ""
        show(FakePlanReasoningGateway(), onValueChange = { typed = it.text })

        onNode(hasSetTextAction()).performTextInput("hello")

        assertEquals("hello", typed)
    }

    @Test
    fun `send is disabled for blank text`() = runComposeUiTest {
        show(FakePlanReasoningGateway(), value = "  ")
        onNodeWithContentDescription("Send it").assertIsNotEnabled()
    }

    @Test
    fun `send fires for non blank text`() = runComposeUiTest {
        var sends = 0
        show(FakePlanReasoningGateway(), value = "go", onSend = { sends++ })

        onNodeWithContentDescription("Send it").assertIsEnabled().performClick()

        assertEquals(1, sends)
    }

    @Test
    fun `an error is displayed under the field`() = runComposeUiTest {
        show(FakePlanReasoningGateway(), error = "Something is wrong")

        assertTrue(exists("Something is wrong"))
    }

    // ── chip visibility ──────────────────────────────────────────────────────

    @Test
    fun `no chip when the model does not support thinking`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway().apply { thinkingSupportedFor = { _, _ -> false } }
        show(gateway)

        waitForIdle()
        assertFalse(chipShown())
    }

    @Test
    fun `no chip without an active provider`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway().apply { provider = null }
        show(gateway)

        waitForIdle()
        assertFalse(chipShown())
    }

    @Test
    fun `no chip for a blank model name`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway().apply { model = " " }
        show(gateway)

        waitForIdle()
        assertFalse(chipShown())
    }

    @Test
    fun `the chip shows the effort stored for the model`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway().apply { levels[ModelProvider.OPENAI to "gpt-test"] = ReasoningEffort.HIGH }
        show(gateway)

        waitUntil(timeoutMillis = 30_000) { exists(label(ReasoningEffort.HIGH)) }
        assertTrue(chipShown())
    }

    @Test
    fun `the chip falls back to the default effort when none is stored`() = runComposeUiTest {
        show(FakePlanReasoningGateway())

        waitUntil(timeoutMillis = 30_000) { exists(label(ReasoningEffort.DEFAULT)) }
        assertTrue(chipShown())
    }

    // ── thinking support detected later ──────────────────────────────────────

    @Test
    fun `detecting thinking support for the active model reveals the chip`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway().apply { thinkingSupportedFor = { _, _ -> false } }
        show(gateway)
        assertFalse(chipShown())

        detectThinking(gateway, ModelProvider.OPENAI, "gpt-test", supported = true)

        waitUntil(timeoutMillis = 30_000) { chipShown() }
    }

    @Test
    fun `detecting that thinking is not supported hides the chip`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway()
        show(gateway)
        assertTrue(chipShown())

        detectThinking(gateway, ModelProvider.OPENAI, "gpt-test", supported = false)

        waitUntil(timeoutMillis = 30_000) { !chipShown() }
    }

    @Test
    fun `detection for another model is ignored`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway().apply { thinkingSupportedFor = { _, _ -> false } }
        show(gateway)

        detectThinking(gateway, ModelProvider.OPENAI, "another-model", supported = true)
        detectThinking(gateway, ModelProvider.ANTHROPIC, "gpt-test", supported = true)

        waitForIdle()
        Thread.sleep(200)
        waitForIdle()
        assertFalse(chipShown())
    }

    @Test
    fun `switching the active model re-reads the effort`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway().apply {
            levels[ModelProvider.OPENAI to "gpt-test"] = ReasoningEffort.LOW
            levels[ModelProvider.OPENAI to "other"] = ReasoningEffort.HIGH
        }
        show(gateway)
        waitUntil(timeoutMillis = 30_000) { exists(label(ReasoningEffort.LOW)) }

        runOnIdle { gateway.model = "other" }

        waitUntil(timeoutMillis = 30_000) { exists(label(ReasoningEffort.HIGH)) }
        assertFalse(exists(label(ReasoningEffort.LOW)))
    }

    @Test
    fun `switching to a model without thinking support hides the chip`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway().apply { thinkingSupportedFor = { _, model -> model == "gpt-test" } }
        show(gateway)
        assertTrue(chipShown())

        runOnIdle { gateway.model = "other" }

        waitUntil(timeoutMillis = 30_000) { !chipShown() }
    }

    @Test
    fun `switching to a model with thinking support shows the chip`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway().apply { thinkingSupportedFor = { _, model -> model == "other" } }
        show(gateway)
        assertFalse(chipShown())

        runOnIdle { gateway.model = "other" }

        waitUntil(timeoutMillis = 30_000) { chipShown() }
    }

    // ── the menu ─────────────────────────────────────────────────────────────

    @Test
    fun `clicking the chip lists every effort level`() = runComposeUiTest {
        show(FakePlanReasoningGateway())

        openMenu()

        ReasoningEffort.entries.forEach { effort ->
            assertTrue(onAllNodesWithText(label(effort)).fetchSemanticsNodes().isNotEmpty(), "missing ${effort.name}")
        }
    }

    @Test
    fun `choosing a level updates the chip, persists it, announces it and closes the menu`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway()
        show(gateway)
        openMenu()

        choose(ReasoningEffort.LOW)

        waitUntil(timeoutMillis = 30_000) { gateway.emitted.isNotEmpty() }
        assertEquals(listOf(LevelWrite(ModelProvider.OPENAI, "gpt-test", ReasoningEffort.LOW)), gateway.levelWrites.toList())
        val event = gateway.emitted.single() as ReasoningEffortChangedEvent
        assertEquals(ModelProvider.OPENAI, event.provider)
        assertEquals("gpt-test", event.model)
        assertEquals(ReasoningEffort.LOW, event.newEffort)
        waitUntil(timeoutMillis = 30_000) { !exists(label(ReasoningEffort.OFF)) }
        assertEquals(1, onAllNodesWithText(label(ReasoningEffort.LOW)).fetchSemanticsNodes().size)
    }

    @Test
    fun `choosing the level already shown is still persisted and announced`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway()
        show(gateway)
        waitUntil(timeoutMillis = 30_000) { exists(label(ReasoningEffort.DEFAULT)) }
        openMenu()

        onAllNodes(hasClickAction() and hasText(label(ReasoningEffort.DEFAULT))).onLast().performClick()

        waitUntil(timeoutMillis = 30_000) { gateway.emitted.isNotEmpty() }
        assertEquals(listOf(LevelWrite(ModelProvider.OPENAI, "gpt-test", ReasoningEffort.DEFAULT)), gateway.levelWrites.toList())
    }

    @Test
    fun `the menu shows only the current level in bold`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway()
        gateway.levels[ModelProvider.OPENAI to "gpt-test"] = ReasoningEffort.HIGH
        show(gateway)
        openMenu()

        assertEquals(FontWeight.Bold, menuItemWeight(ReasoningEffort.HIGH))
        assertEquals(FontWeight.Normal, menuItemWeight(ReasoningEffort.LOW))
    }

    @Test
    fun `merely opening the menu persists and announces nothing`() = runComposeUiTest {
        val gateway = FakePlanReasoningGateway()
        show(gateway)

        openMenu()

        assertTrue(gateway.levelWrites.isEmpty())
        assertTrue(gateway.emitted.isEmpty())
    }

    @Test
    fun `the chip does not open the menu while the field is disabled`() = runComposeUiTest {
        show(FakePlanReasoningGateway(), enabled = false)

        onNodeWithText(chipLabel).performClick()

        waitForIdle()
        assertFalse(exists(label(ReasoningEffort.OFF)))
    }

    @Test
    fun `the chip does not open the menu while loading`() = runComposeUiTest {
        show(FakePlanReasoningGateway(), isLoading = true)

        onNodeWithText(chipLabel).performClick()

        waitForIdle()
        assertFalse(exists(label(ReasoningEffort.OFF)))
    }
}
