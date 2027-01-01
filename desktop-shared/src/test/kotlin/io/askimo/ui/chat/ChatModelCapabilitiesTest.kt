/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.event.internal.ImageCapabilityDetectedEvent
import io.askimo.core.event.internal.ThinkingSupportDetectedEvent
import io.askimo.core.event.internal.ToolSupportDetectedEvent
import io.askimo.core.providers.ModelCapabilitiesCache
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

@AskimoTestHome
class ChatModelCapabilitiesTest {
    private val provider = ModelProvider.OPENAI
    private val model = "capabilities-test-model"

    @AfterEach
    fun clearCache() = ModelCapabilitiesCache.clear()

    @Nested
    inner class Capabilities {
        @Test
        fun `a model not probed yet keeps tools enabled but has no reasoning or native images`() {
            val capabilities = ChatModelCapabilities(provider, model)
            assertTrue(capabilities.canUseTools)
            assertFalse(capabilities.isReasoningSupported)
            assertFalse(capabilities.isNativeImageGenerationSupported)
        }

        @Test
        fun `cached probe results are used`() {
            ModelCapabilitiesCache.setToolSupport(provider, model, false)
            ModelCapabilitiesCache.setThinkingSupport(provider, model, true)
            ModelCapabilitiesCache.setReasoningLevel(provider, model, ReasoningEffort.HIGH)

            val capabilities = ChatModelCapabilities(provider, model)
            assertFalse(capabilities.canUseTools)
            assertTrue(capabilities.isReasoningSupported)
            assertEquals(ReasoningEffort.HIGH, capabilities.reasoningEffort)
        }

        @Test
        fun `no provider means the defaults`() {
            val capabilities = ChatModelCapabilities(null, "")
            assertTrue(capabilities.canUseTools)
            assertFalse(capabilities.isReasoningSupported)
            assertEquals(ReasoningEffort.DEFAULT, capabilities.reasoningEffort)
        }

        @Test
        fun `probe results for this model are applied`() {
            val capabilities = ChatModelCapabilities(provider, model)
            capabilities.onEvent(ThinkingSupportDetectedEvent(provider, model, isThinkingSupported = true))
            capabilities.onEvent(ToolSupportDetectedEvent(provider, model, areToolsSupported = false))
            capabilities.onEvent(ImageCapabilityDetectedEvent(provider, model, isNativeImageSupported = true))

            assertTrue(capabilities.isReasoningSupported)
            assertFalse(capabilities.canUseTools)
            assertTrue(capabilities.isNativeImageGenerationSupported)
        }

        @Test
        fun `probe results for another model are ignored`() {
            val capabilities = ChatModelCapabilities(provider, model)
            capabilities.onEvent(ThinkingSupportDetectedEvent(provider, "other-model", isThinkingSupported = true))
            capabilities.onEvent(ToolSupportDetectedEvent(ModelProvider.ANTHROPIC, model, areToolsSupported = false))

            assertFalse(capabilities.isReasoningSupported)
            assertTrue(capabilities.canUseTools)
        }
    }

    @Nested
    inner class ReasoningEffortUpdates {
        @Test
        fun `the picked effort is saved when the model supports reasoning`() {
            val capabilities = ChatModelCapabilities(provider, model)
            capabilities.onEvent(ThinkingSupportDetectedEvent(provider, model, isThinkingSupported = true))

            capabilities.updateReasoningEffort(ReasoningEffort.LOW, TestScope())

            assertEquals(ReasoningEffort.LOW, capabilities.reasoningEffort)
            assertEquals(ReasoningEffort.LOW, ModelCapabilitiesCache.getReasoningLevel(provider, model))
        }

        @Test
        fun `the picked effort is shown but not saved when the model doesn't support reasoning`() {
            val capabilities = ChatModelCapabilities(provider, model)
            val saved = ModelCapabilitiesCache.getReasoningLevel(provider, model)

            capabilities.updateReasoningEffort(ReasoningEffort.HIGH, TestScope())

            assertEquals(ReasoningEffort.HIGH, capabilities.reasoningEffort)
            assertEquals(ReasoningEffort.MEDIUM, saved)
            assertEquals(saved, ModelCapabilitiesCache.getReasoningLevel(provider, model))
        }
    }
}
