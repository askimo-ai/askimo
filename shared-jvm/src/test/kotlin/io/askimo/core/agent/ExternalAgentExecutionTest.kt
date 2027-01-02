/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.logging.logger
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.BufferedWriter
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ExternalAgentExecutionTest {

    @Test
    fun `reported agent error takes precedence over process exit`() {
        val agent = ScriptAgent("printf 'error\\n'; printf 'stderr detail\\n' >&2; exit 7")
        val result = agent.run("", "")
        assertEquals("agent error", result.exceptionOrNull()?.message)
    }

    @Test
    fun `process exit failure includes stderr`() {
        val agent = ScriptAgent("printf 'stderr detail\\n' >&2; exit 7")
        val error = agent.run("", "").exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("exited with code 7: stderr detail"))
    }

    @Test
    fun `closed stdin does not prevent concurrent stdout and stderr draining`() {
        val agent = ScriptAgent("exec 0<&-; i=0; while [ \"\$i\" -lt 2000 ]; do echo line; echo diagnostic >&2; i=\$((i + 1)); done")
        var tokens = 0
        val result = agent.run("", "x".repeat(1_000_000), onToken = { tokens++ })
        assertTrue(result.isSuccess, result.exceptionOrNull()?.toString())
        assertEquals(2_000, tokens)
    }

    @Test
    fun `cancellation before startup aborts the run`() {
        val agent = ScriptAgent("exit 0")
        agent.cancel()
        assertIs<AgentCancelledException>(agent.run("", "").exceptionOrNull())
    }

    @Test
    fun `cancellation after output takes precedence over agent error`() {
        val agent = ScriptAgent("printf 'error\\n'; exit 7")
        val result = agent.run("", "", onStatus = {
            val field = ExternalAgentTemplate::class.java.getDeclaredField("currentProcess").apply { isAccessible = true }
            val process = field.get(agent) as Process
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
            agent.cancel()
        })
        assertIs<AgentCancelledException>(result.exceptionOrNull())
    }

    @Test
    fun `cancellation while reading stdout is not reported as a stream failure`() {
        val agent = ScriptAgent("printf 'error\\n'; read ignored")
        val result = agent.run("", "", onStatus = { agent.cancel() })
        assertIs<AgentCancelledException>(result.exceptionOrNull())
    }

    @Test
    fun `ACP cancellation during setup stops the started process and clears tracking`() {
        val agent = CancellingAcpAgent()
        val result = agent.run("", "")
        assertIs<AgentCancelledException>(result.exceptionOrNull())
        assertTrue(agent.commandBuilt)
        assertEquals(null, agent.trackedProcess())
        assertEquals(null, agent.currentClient)
    }

    @Test
    fun `ACP failure clears client and process tracking`() {
        val agent = FailingAcpAgent()
        val result = agent.run("", "")
        assertTrue(result.isFailure)
        assertTrue(agent.startedProcess != null)
        assertTrue(agent.startedProcess?.isAlive == false)
        assertEquals(null, agent.trackedProcess())
        assertEquals(null, agent.currentClient)
    }

    private class FailingAcpAgent : AcpExternalAgent() {
        init {
            assumeTrue(File("/bin/sh").canExecute())
        }

        var startedProcess: Process? = null
        override val log = logger<FailingAcpAgent>()
        override val kind = AgentKind.CLAUDE
        override val name = "Test ACP agent"
        override val installUrl = ""
        override fun resolveAgentPath() = "/bin/sh"
        override fun launchCommand(agentPath: String, options: AgentRunOptions, workDir: File) = listOf(agentPath, "-c", "printf 'diagnostic\\n' >&2; exit 1")

        override fun acpProfile(options: AgentRunOptions, workDir: File): AcpAgentProfile {
            startedProcess = currentProcess
            return AcpAgentProfile(agentName = name)
        }

        fun trackedProcess() = currentProcess
    }

    private class CancellingAcpAgent : AcpExternalAgent() {
        init {
            assumeTrue(File("/bin/sh").canExecute())
        }

        var commandBuilt = false
        override val log = logger<CancellingAcpAgent>()
        override val kind = AgentKind.CLAUDE
        override val name = "Test ACP agent"
        override val installUrl = ""
        override fun resolveAgentPath() = "/bin/sh"
        override fun beforeRun(userInput: String, workDir: File, options: AgentRunOptions) = cancel()
        override fun launchCommand(agentPath: String, options: AgentRunOptions, workDir: File): List<String> {
            commandBuilt = true
            return listOf(agentPath, "-c", "read ignored")
        }

        override fun acpProfile(options: AgentRunOptions, workDir: File) = AcpAgentProfile(agentName = name)
        fun trackedProcess() = currentProcess
    }

    private class ScriptAgent(private val script: String) : ExternalAgentTemplate() {
        init {
            assumeTrue(File("/bin/sh").canExecute())
        }

        override val log = logger<ScriptAgent>()
        override val kind = AgentKind.CLAUDE
        override val name = "Test agent"
        override val installUrl = ""
        override val shouldKeepStdinOpen = true
        override fun resolveAgentPath() = "/bin/sh"
        override fun buildCommand(agentPath: String, systemPrompt: String, userInput: String, effectiveWorkDir: File, resumeSessionId: String?) = listOf(agentPath, "-c", script)

        override fun writeStdin(writer: BufferedWriter, systemPrompt: String, userInput: String) {
            writer.write(userInput)
        }

        override fun parseStdoutLine(
            line: String,
            onToken: (String) -> Unit,
            onToolCall: (AgentToolCall) -> Unit,
            onStatus: (String) -> Unit,
            onThinking: (String) -> Unit,
            output: StringBuilder,
        ) {
            if (line == "error") {
                reportResultError("agent error")
                onStatus("reported error")
            } else {
                output.append(line)
                onToken(line)
            }
        }
    }
}
