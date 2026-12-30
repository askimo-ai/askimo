/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.askimo.core.event.Event
import io.askimo.core.event.internal.ReasoningEffortChangedEvent
import io.askimo.core.event.internal.ThinkingSupportDetectedEvent
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The reasoning effort of one provider/model pair: whether the model supports thinking and the effort
 * chosen for it. A new instance is made whenever the active provider or model changes.
 */
@Stable
internal class ReasoningEffortState(
    private val gateway: PlanReasoningGateway,
    private val provider: ModelProvider?,
    private val model: String,
) {
    /** The provider, once there is also a model to go with it. */
    private val resolvedProvider: ModelProvider? = provider?.takeIf { model.isNotBlank() }

    var isSupported by mutableStateOf(resolvedProvider != null && gateway.supportsThinking(resolvedProvider, model))
        private set

    var effort by mutableStateOf(resolvedProvider?.let { gateway.reasoningLevel(it, model) } ?: ReasoningEffort.DEFAULT)
        private set

    /** Follows the detection of this model's thinking support for as long as the caller stays collecting. */
    suspend fun trackThinkingSupport() {
        gateway.events.collect { event -> onEvent(event) }
    }

    internal fun onEvent(event: Event) {
        if (event is ThinkingSupportDetectedEvent && event.provider == provider && event.model == model) {
            isSupported = event.isThinkingSupported
        }
    }

    /**
     * Applies the effort the user picked. Called only from the menu's click (rather than reacting to [effort]),
     * since [effort] also starts out from the stored level and only real user edits should be broadcast.
     */
    fun select(newEffort: ReasoningEffort, scope: CoroutineScope) {
        effort = newEffort
        val target = resolvedProvider ?: return
        if (!isSupported) return
        gateway.setReasoningLevel(target, model, newEffort)
        scope.launch {
            gateway.emit(
                ReasoningEffortChangedEvent(
                    provider = target,
                    model = model,
                    newEffort = newEffort,
                ),
            )
        }
    }
}

@Composable
internal fun rememberReasoningEffortState(gateway: PlanReasoningGateway): ReasoningEffortState {
    val provider = gateway.activeProvider()
    val model = gateway.activeModel()
    val state = remember(provider, model) { ReasoningEffortState(gateway, provider, model) }
    LaunchedEffect(state) { state.trackThinkingSupport() }
    return state
}
