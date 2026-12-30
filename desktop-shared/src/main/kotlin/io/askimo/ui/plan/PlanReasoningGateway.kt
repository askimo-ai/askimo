/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.context.AppContext
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.providers.ModelCapabilitiesCache
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import kotlinx.coroutines.flow.Flow

/** What the plan input field needs to know about, and tell, the active model's reasoning support. */
internal interface PlanReasoningGateway {
    /** The provider in use, or null when none is configured yet. */
    fun activeProvider(): ModelProvider?

    fun activeModel(): String

    fun supportsThinking(provider: ModelProvider, model: String): Boolean

    fun reasoningLevel(provider: ModelProvider, model: String): ReasoningEffort

    fun setReasoningLevel(provider: ModelProvider, model: String, effort: ReasoningEffort)

    /** Application wide internal events, among them the detection of a model's thinking support. */
    val events: Flow<Event>

    suspend fun emit(event: Event)
}

internal object CorePlanReasoningGateway : PlanReasoningGateway {
    override fun activeProvider(): ModelProvider? = AppContext.getInstance().params.activeProviderType.takeIf { it != ModelProvider.UNKNOWN }

    override fun activeModel(): String = AppContext.getInstance().params.model

    override fun supportsThinking(provider: ModelProvider, model: String): Boolean = ModelCapabilitiesCache.supportsThinking(provider, model)

    override fun reasoningLevel(provider: ModelProvider, model: String): ReasoningEffort = ModelCapabilitiesCache.getReasoningLevel(provider, model)

    override fun setReasoningLevel(provider: ModelProvider, model: String, effort: ReasoningEffort) {
        ModelCapabilitiesCache.setReasoningLevel(provider, model, effort)
    }

    override val events: Flow<Event> get() = EventBus.internalEvents

    override suspend fun emit(event: Event) {
        EventBus.emit(event)
    }
}
