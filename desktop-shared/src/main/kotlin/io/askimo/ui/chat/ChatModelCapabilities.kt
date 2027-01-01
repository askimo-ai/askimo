/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ImageCapabilityDetectedEvent
import io.askimo.core.event.internal.ReasoningEffortChangedEvent
import io.askimo.core.event.internal.ThinkingSupportDetectedEvent
import io.askimo.core.event.internal.ToolSupportDetectedEvent
import io.askimo.core.providers.ModelCapabilitiesCache
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What the active model can do, as far as the chat input needs to know: reasoning, tool calling
 * and native image generation, plus its reasoning effort. Starts from [ModelCapabilitiesCache] and
 * follows capability probe results for this model via [onEvent].
 */
internal class ChatModelCapabilities(val provider: ModelProvider?, val model: String) {
    private val knownProvider: ModelProvider? = provider?.takeIf { model.isNotBlank() }

    var isReasoningSupported by mutableStateOf(knownProvider?.let { ModelCapabilitiesCache.supportsThinking(it, model) } == true)
        private set

    // Disabled only after a probe returns false; a model not probed yet optimistically keeps tools enabled.
    var canUseTools by mutableStateOf(
        knownProvider?.takeIf { ModelCapabilitiesCache.hasTestedToolSupport(it, model) }
            ?.let { ModelCapabilitiesCache.supportsTools(it, model) } != false,
    )
        private set

    var isNativeImageGenerationSupported by mutableStateOf(knownProvider?.let { ModelCapabilitiesCache.supportsImage(it, model) } == true)
        private set

    var reasoningEffort by mutableStateOf(knownProvider?.let { ModelCapabilitiesCache.getReasoningLevel(it, model) } ?: ReasoningEffort.DEFAULT)
        private set

    /** Applies a capability probe result when it's for this model. */
    fun onEvent(event: Event) {
        when (event) {
            is ThinkingSupportDetectedEvent -> if (isForThisModel(event.provider, event.model)) isReasoningSupported = event.isThinkingSupported
            is ToolSupportDetectedEvent -> if (isForThisModel(event.provider, event.model)) canUseTools = event.areToolsSupported
            is ImageCapabilityDetectedEvent -> if (isForThisModel(event.provider, event.model)) isNativeImageGenerationSupported = event.isNativeImageSupported
            else -> Unit
        }
    }

    /**
     * Sets the effort the user picked. Saved and broadcast only when the model supports reasoning; called
     * from the menu only, so session switches never broadcast.
     */
    fun updateReasoningEffort(effort: ReasoningEffort, scope: CoroutineScope) {
        reasoningEffort = effort
        val provider = knownProvider ?: return
        if (!isReasoningSupported) return
        ModelCapabilitiesCache.setReasoningLevel(provider, model, effort)
        scope.launch {
            EventBus.emit(ReasoningEffortChangedEvent(provider = provider, model = model, newEffort = effort))
        }
    }

    private fun isForThisModel(eventProvider: ModelProvider?, eventModel: String) = eventProvider == provider && eventModel == model
}

/** Capabilities of [provider]/[model], recreated when either changes. */
@Composable
internal fun rememberChatModelCapabilities(provider: ModelProvider?, model: String): ChatModelCapabilities {
    val capabilities = remember(provider, model) { ChatModelCapabilities(provider, model) }
    LaunchedEffect(capabilities) {
        EventBus.internalEvents.collect(capabilities::onEvent)
    }
    return capabilities
}
