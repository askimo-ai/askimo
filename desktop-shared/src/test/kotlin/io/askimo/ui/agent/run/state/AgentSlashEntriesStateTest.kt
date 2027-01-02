/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.SkillDefinition
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AgentSlashEntriesStateTest {

    private class DiscoveringAgent(
        override val isNativeSkillDiscoverySupported: Boolean = false,
        private val discover: (call: Int) -> Result<List<AgentSlashEntry>> = { call -> Result.success(listOf(slashEntry("command-$call"))) },
    ) : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Discovering"
        override val installUrl = ""
        var discoveries = 0
            private set
        var materialized = 0
            private set
        var cleanedUp = 0
            private set

        override fun isBinaryAvailable() = true

        override fun discoverSlashEntries(workDir: File, askimoSkills: List<SkillDefinition>): Result<List<AgentSlashEntry>> = discover(++discoveries)

        override fun materializeSkill(skill: SkillDefinition, workDir: File): AutoCloseable {
            materialized++
            return AutoCloseable { cleanedUp++ }
        }

        override fun run(
            systemPrompt: String,
            userInput: String,
            workDir: File?,
            resumeSessionId: String?,
            onToken: (String) -> Unit,
            onToolCall: (AgentToolCall) -> Unit,
            onStatus: (String) -> Unit,
            onThinking: (String) -> Unit,
            onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
            options: AgentRunOptions,
            onModeChanged: (AgentMode, String?) -> Unit,
        ): Result<String> = Result.success("")
    }

    private val failures = mutableListOf<Throwable>()
    private var isReady = true

    @Test
    fun `entries are reused for a minute unless the refresh is forced`() = runTest {
        val agent = DiscoveringAgent()
        val state = slashEntriesState()
        state.refresh(agent, emptyList())
        runCurrent()
        assertEquals(listOf("command-1"), state.entries.map { it.name })

        advanceTimeBy(59.seconds)
        state.refresh(agent, emptyList())
        runCurrent()
        assertEquals(1, agent.discoveries)

        state.refresh(agent, emptyList(), force = true)
        runCurrent()
        assertEquals(listOf("command-2"), state.entries.map { it.name })

        advanceTimeBy(61.seconds)
        state.refresh(agent, emptyList())
        runCurrent()
        assertEquals(listOf("command-3"), state.entries.map { it.name })
    }

    @Test
    fun `a changed skill set is discovered again`() = runTest {
        val agent = DiscoveringAgent()
        val state = slashEntriesState()
        state.refresh(agent, emptyList())
        runCurrent()

        state.refresh(agent, listOf(skill("review")))
        runCurrent()

        assertEquals(2, agent.discoveries)
    }

    @Test
    fun `skill invalidation removes Askimo entries but preserves agent-owned entries`() = runTest {
        val agent = DiscoveringAgent(
            discover = {
                Result.success(
                    listOf(
                        AgentSlashEntry(name = "askimo-review", source = AgentSlashSource.ASKIMO, isInvocable = true),
                        AgentSlashEntry(name = "project-review", source = AgentSlashSource.AGENT_PROJECT, isInvocable = true),
                        AgentSlashEntry(name = "native-command", source = AgentSlashSource.COMMAND, isInvocable = true),
                    ),
                )
            },
        )
        val state = slashEntriesState()
        state.refresh(agent, listOf(skill("askimo-review")))
        runCurrent()

        state.invalidateSkills()

        assertEquals(listOf("project-review", "native-command"), state.entries.map { it.name })
    }

    @Test
    fun `a failed discovery is retried after five seconds`() = runTest {
        val agent = DiscoveringAgent(
            discover = { call -> if (call == 1) Result.failure(IllegalStateException("offline")) else Result.success(listOf(slashEntry("review"))) },
        )
        val state = slashEntriesState()
        state.refresh(agent, emptyList())
        runCurrent()
        assertEquals("offline", state.discoveryError)
        assertEquals(listOf("offline"), failures.map { it.message })
        assertFalse(state.isLoading)

        advanceTimeBy(4.seconds)
        state.refresh(agent, emptyList())
        runCurrent()
        assertEquals(1, agent.discoveries)

        advanceTimeBy(2.seconds)
        state.refresh(agent, emptyList())
        runCurrent()
        assertEquals(listOf("review"), state.entries.map { it.name })
        assertNull(state.discoveryError)
    }

    @Test
    fun `skills placed for native discovery are removed even when discovery throws`() = runTest {
        val agent = DiscoveringAgent(isNativeSkillDiscoverySupported = true, discover = { throw IllegalStateException("crashed") })
        val state = slashEntriesState()

        state.refresh(agent, listOf(skill("first"), skill("second")))
        runCurrent()

        assertEquals("crashed", state.discoveryError)
        assertEquals(2, agent.materialized)
        assertEquals(2, agent.cleanedUp)
        assertFalse(state.isLoading)
    }

    @Test
    fun `a newer refresh replaces a discovery that has not run yet`() = runTest {
        val agent = DiscoveringAgent()
        val state = slashEntriesState()

        state.refresh(agent, emptyList())
        state.refresh(agent, listOf(skill("review")), force = true)
        assertTrue(state.isLoading)
        runCurrent()

        assertEquals(1, agent.discoveries)
        assertEquals(listOf("command-1"), state.entries.map { it.name })
        assertFalse(state.isLoading)
    }

    @Test
    fun `an agent that is not ready loses its entries and is not asked`() = runTest {
        val agent = DiscoveringAgent()
        val state = slashEntriesState()
        state.refresh(agent, emptyList())
        runCurrent()

        isReady = false
        state.refresh(agent, emptyList(), force = true)
        runCurrent()

        assertTrue(state.entries.isEmpty())
        assertEquals(1, agent.discoveries)
        assertFalse(state.isLoading)
    }

    @Test
    fun `no agent clears the entries and the error`() = runTest {
        val agent = DiscoveringAgent(discover = { Result.failure(IllegalStateException("offline")) })
        val state = slashEntriesState()
        state.refresh(agent, emptyList())
        runCurrent()

        state.refresh(null, emptyList())

        assertTrue(state.entries.isEmpty())
        assertNull(state.discoveryError)
    }

    private fun TestScope.slashEntriesState() = AgentSlashEntriesState(
        scope = backgroundScope,
        workDir = File("."),
        isReady = { isReady },
        onDiscoveryFailed = { _, error -> failures += error },
        ioDispatcher = StandardTestDispatcher(testScheduler),
        clock = { testScheduler.currentTime },
    )

    private companion object {
        fun slashEntry(name: String) = AgentSlashEntry(name = name, source = AgentSlashSource.COMMAND, isInvocable = true)

        fun skill(name: String) = SkillDefinition(relativePath = "$name/skill.md", name = name, content = "Do $name", absolutePath = Path.of("$name/skill.md"))
    }
}
