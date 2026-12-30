/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.event.Event
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.concurrent.CopyOnWriteArrayList

internal data class LevelWrite(val provider: ModelProvider, val model: String, val effort: ReasoningEffort)

/** Answers reasoning questions from fields a test sets, and records what the field persists and emits. */
internal class FakePlanReasoningGateway : PlanReasoningGateway {
    var provider: ModelProvider? by mutableStateOf(ModelProvider.OPENAI)
    var model: String by mutableStateOf("gpt-test")

    /** Models (by name) that support thinking; the default answers true for every model. */
    var thinkingSupportedFor: (ModelProvider, String) -> Boolean = { _, _ -> true }
    val levels = mutableMapOf<Pair<ModelProvider, String>, ReasoningEffort>()

    val eventFlow = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val levelWrites = CopyOnWriteArrayList<LevelWrite>()
    val emitted = CopyOnWriteArrayList<Event>()

    override fun activeProvider(): ModelProvider? = provider

    override fun activeModel(): String = model

    override fun supportsThinking(provider: ModelProvider, model: String): Boolean = thinkingSupportedFor(provider, model)

    override fun reasoningLevel(provider: ModelProvider, model: String): ReasoningEffort = levels[provider to model] ?: ReasoningEffort.DEFAULT

    override fun setReasoningLevel(provider: ModelProvider, model: String, effort: ReasoningEffort) {
        levelWrites.add(LevelWrite(provider, model, effort))
        levels[provider to model] = effort
    }

    override val events: Flow<Event> get() = eventFlow

    override suspend fun emit(event: Event) {
        emitted.add(event)
    }
}
