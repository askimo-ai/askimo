/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.event.Event
import io.askimo.core.event.internal.SkillCatalogChangedEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentSkillsCatalogStateTest {

    @Test
    fun `loads once initially and reloads after a catalog event`() = runTest {
        val events = MutableSharedFlow<Event>(extraBufferCapacity = 8)
        var currentSkills = listOf(skill("first"))
        var loadCount = 0
        val state = AgentSkillsCatalogState(
            loadSkills = {
                loadCount++
                currentSkills
            },
            events = events,
            scope = backgroundScope,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        runCurrent()
        assertTrue(state.snapshot.value.isLoaded)
        assertEquals(listOf("first"), state.snapshot.value.skills.map { it.name })
        assertEquals(1, loadCount)

        currentSkills = listOf(skill("updated"))
        events.emit(SkillCatalogChangedEvent())
        runCurrent()

        assertEquals(listOf("updated"), state.snapshot.value.skills.map { it.name })
        assertEquals(2, loadCount)
    }

    @Test
    fun `coalesces multiple invalidations while preserving the latest catalog`() = runTest {
        val events = MutableSharedFlow<Event>(extraBufferCapacity = 8)
        var currentSkills = listOf(skill("initial"))
        var loadCount = 0
        var holdLoad = false
        val loadStarted = CompletableDeferred<Unit>()
        val releaseLoad = CompletableDeferred<Unit>()
        val state = AgentSkillsCatalogState(
            loadSkills = {
                loadCount++
                if (holdLoad) {
                    loadStarted.complete(Unit)
                    releaseLoad.await()
                }
                currentSkills
            },
            events = events,
            scope = backgroundScope,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        runCurrent()

        holdLoad = true
        currentSkills = listOf(skill("latest"))
        events.emit(SkillCatalogChangedEvent())
        runCurrent()
        loadStarted.await()
        events.emit(SkillCatalogChangedEvent())
        events.emit(SkillCatalogChangedEvent())
        runCurrent()
        releaseLoad.complete(Unit)
        runCurrent()

        assertEquals(listOf("latest"), state.snapshot.value.skills.map { it.name })
        assertEquals(3, loadCount)
    }

    @Test
    fun `a failed reload retains the last successful snapshot and later events retry`() = runTest {
        val events = MutableSharedFlow<Event>(extraBufferCapacity = 8)
        var shouldFail = false
        var currentSkill = "available"
        val state = AgentSkillsCatalogState(
            loadSkills = {
                if (shouldFail) error("disk unavailable")
                listOf(skill(currentSkill))
            },
            events = events,
            scope = backgroundScope,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        runCurrent()

        shouldFail = true
        events.emit(SkillCatalogChangedEvent())
        runCurrent()
        assertEquals(listOf("available"), state.snapshot.value.skills.map { it.name })
        assertTrue(state.snapshot.value.isLoaded)

        shouldFail = false
        currentSkill = "restored"
        events.emit(SkillCatalogChangedEvent())
        runCurrent()
        assertEquals(listOf("restored"), state.snapshot.value.skills.map { it.name })
    }

    private companion object {
        fun skill(name: String) = SkillDefinition(
            relativePath = "$name/skill.md",
            name = name,
            content = "Instructions for $name",
            absolutePath = Path.of("$name/skill.md"),
        )
    }
}
