/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.event.internal.ReasoningEffortChangedEvent
import io.askimo.core.event.internal.ThinkingSupportDetectedEvent
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReasoningEffortStateTest {
    private val gateway = FakePlanReasoningGateway()

    // Runs the emit of a selection right where it is called, so no waiting is needed.
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun state(provider: ModelProvider? = ModelProvider.OPENAI, model: String = "gpt-test") = ReasoningEffortState(gateway, provider, model)

    private fun detected(provider: ModelProvider, model: String, supported: Boolean) = ThinkingSupportDetectedEvent(provider = provider, model = model, isThinkingSupported = supported)

    // ── initial state ────────────────────────────────────────────────────────

    @Test
    fun `starts supported with the stored effort`() {
        gateway.levels[ModelProvider.OPENAI to "gpt-test"] = ReasoningEffort.HIGH

        val state = state()

        assertTrue(state.isSupported)
        assertEquals(ReasoningEffort.HIGH, state.effort)
    }

    @Test
    fun `starts unsupported when the model does not think`() {
        gateway.thinkingSupportedFor = { _, _ -> false }

        assertFalse(state().isSupported)
    }

    @Test
    fun `without a provider nothing is looked up and the default effort is shown`() {
        gateway.thinkingSupportedFor = { _, _ -> error("must not be asked without a provider") }

        val state = state(provider = null)

        assertFalse(state.isSupported)
        assertEquals(ReasoningEffort.DEFAULT, state.effort)
    }

    @Test
    fun `without a model nothing is looked up and the default effort is shown`() {
        gateway.thinkingSupportedFor = { _, _ -> error("must not be asked without a model") }

        val state = state(model = "  ")

        assertFalse(state.isSupported)
        assertEquals(ReasoningEffort.DEFAULT, state.effort)
    }

    // ── onEvent ──────────────────────────────────────────────────────────────

    @Test
    fun `detecting support for this model turns support on`() {
        gateway.thinkingSupportedFor = { _, _ -> false }
        val state = state()

        state.onEvent(detected(ModelProvider.OPENAI, "gpt-test", supported = true))

        assertTrue(state.isSupported)
    }

    @Test
    fun `detecting no support for this model turns support off`() {
        val state = state()

        state.onEvent(detected(ModelProvider.OPENAI, "gpt-test", supported = false))

        assertFalse(state.isSupported)
    }

    @Test
    fun `detection for another model is ignored`() {
        gateway.thinkingSupportedFor = { _, _ -> false }
        val state = state()

        state.onEvent(detected(ModelProvider.OPENAI, "other-model", supported = true))

        assertFalse(state.isSupported)
    }

    @Test
    fun `detection for another provider is ignored`() {
        gateway.thinkingSupportedFor = { _, _ -> false }
        val state = state()

        state.onEvent(detected(ModelProvider.ANTHROPIC, "gpt-test", supported = true))

        assertFalse(state.isSupported)
    }

    @Test
    fun `other events are ignored`() {
        val state = state()

        state.onEvent(ReasoningEffortChangedEvent(ModelProvider.OPENAI, "gpt-test", ReasoningEffort.LOW))

        assertTrue(state.isSupported)
        assertEquals(ReasoningEffort.DEFAULT, state.effort)
    }

    @Test
    fun `tracking applies the events the gateway publishes`() = runBlocking {
        gateway.thinkingSupportedFor = { _, _ -> false }
        val state = state()

        val tracking = launch { state.trackThinkingSupport() }
        withTimeout(10_000) { while (gateway.eventFlow.subscriptionCount.value == 0) delay(10) }
        gateway.eventFlow.emit(detected(ModelProvider.OPENAI, "gpt-test", supported = true))
        withTimeout(10_000) { while (!state.isSupported) delay(10) }
        tracking.cancel()

        assertTrue(state.isSupported)
    }

    // ── select ───────────────────────────────────────────────────────────────

    @Test
    fun `selecting shows the effort, saves it and announces it`() {
        val state = state()

        state.select(ReasoningEffort.LOW, scope)

        assertEquals(ReasoningEffort.LOW, state.effort)
        assertEquals(listOf(LevelWrite(ModelProvider.OPENAI, "gpt-test", ReasoningEffort.LOW)), gateway.levelWrites.toList())
        val event = gateway.emitted.single() as ReasoningEffortChangedEvent
        assertEquals(ModelProvider.OPENAI, event.provider)
        assertEquals("gpt-test", event.model)
        assertEquals(ReasoningEffort.LOW, event.newEffort)
    }

    @Test
    fun `selecting on an unsupported model only shows the effort`() {
        gateway.thinkingSupportedFor = { _, _ -> false }
        val state = state()

        state.select(ReasoningEffort.HIGH, scope)

        assertEquals(ReasoningEffort.HIGH, state.effort)
        assertTrue(gateway.levelWrites.isEmpty())
        assertTrue(gateway.emitted.isEmpty())
    }

    @Test
    fun `selecting without a provider only shows the effort`() {
        val state = state(provider = null)

        state.select(ReasoningEffort.HIGH, scope)

        assertEquals(ReasoningEffort.HIGH, state.effort)
        assertTrue(gateway.levelWrites.isEmpty())
        assertTrue(gateway.emitted.isEmpty())
    }

    @Test
    fun `selecting without a model only shows the effort`() {
        val state = state(model = "")

        state.select(ReasoningEffort.OFF, scope)

        assertEquals(ReasoningEffort.OFF, state.effort)
        assertTrue(gateway.levelWrites.isEmpty())
        assertTrue(gateway.emitted.isEmpty())
    }

    @Test
    fun `selecting after support is detected saves the effort`() {
        gateway.thinkingSupportedFor = { _, _ -> false }
        val state = state()
        state.onEvent(detected(ModelProvider.OPENAI, "gpt-test", supported = true))

        state.select(ReasoningEffort.OFF, scope)

        assertEquals(listOf(LevelWrite(ModelProvider.OPENAI, "gpt-test", ReasoningEffort.OFF)), gateway.levelWrites.toList())
    }

    // ── label keys ───────────────────────────────────────────────────────────

    @Test
    fun `every effort has its own label and description key`() {
        assertEquals("chat.reasoning.effort.off", reasoningLabelKey(ReasoningEffort.OFF))
        assertEquals("chat.reasoning.effort.low", reasoningLabelKey(ReasoningEffort.LOW))
        assertEquals("chat.reasoning.effort.medium", reasoningLabelKey(ReasoningEffort.MEDIUM))
        assertEquals("chat.reasoning.effort.high", reasoningLabelKey(ReasoningEffort.HIGH))
        assertEquals("chat.reasoning.effort.off.description", reasoningDescriptionKey(ReasoningEffort.OFF))
        assertEquals("chat.reasoning.effort.low.description", reasoningDescriptionKey(ReasoningEffort.LOW))
        assertEquals("chat.reasoning.effort.medium.description", reasoningDescriptionKey(ReasoningEffort.MEDIUM))
        assertEquals("chat.reasoning.effort.high.description", reasoningDescriptionKey(ReasoningEffort.HIGH))
    }
}
