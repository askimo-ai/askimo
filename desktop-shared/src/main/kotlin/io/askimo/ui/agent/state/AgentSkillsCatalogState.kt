/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.event.Event
import io.askimo.core.event.internal.SkillCatalogChangedEvent
import io.askimo.core.logging.currentFileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class AgentSkillsCatalogSnapshot(
    val skills: List<SkillDefinition> = emptyList(),
    val isLoaded: Boolean = false,
)

/**
 * Loads Askimo's skill catalog once and serializes later reloads requested by settings changes.
 * A conflated request channel avoids redundant disk reads during bursts of edits.
 */
internal class AgentSkillsCatalogState(
    private val loadSkills: suspend () -> List<SkillDefinition>,
    events: Flow<Event>,
    scope: CoroutineScope,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val log = currentFileLogger()
    private val reloadRequests = Channel<Unit>(Channel.CONFLATED)
    private val mutableSnapshot = MutableStateFlow(AgentSkillsCatalogSnapshot())
    val snapshot = mutableSnapshot.asStateFlow()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            events.filterIsInstance<SkillCatalogChangedEvent>().collect {
                reloadRequests.trySend(Unit)
            }
        }
        scope.launch {
            reloadRequests.send(Unit)
            reloadRequests.receiveAsFlow().collect {
                try {
                    val skills = withContext(ioDispatcher) { loadSkills() }
                    mutableSnapshot.value = AgentSkillsCatalogSnapshot(skills = skills, isLoaded = true)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    log.warn("Could not reload Askimo's skill catalog: {}", error.message, error)
                }
            }
        }
    }
}
