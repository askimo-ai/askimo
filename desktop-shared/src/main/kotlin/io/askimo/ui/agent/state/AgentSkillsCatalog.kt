/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.core.agent.repository.SkillRepository
import io.askimo.core.event.EventBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Application-lifetime catalog shared by every open Agent window. */
internal object AgentSkillsCatalog {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = AgentSkillsCatalogState(
        loadSkills = { SkillRepository().getSkillsOnly() },
        events = EventBus.internalEvents,
        scope = scope,
    )

    val snapshot = state.snapshot
}
