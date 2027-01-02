/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.logging.logger
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AcpAgentOperationTest {

    @Test
    fun `discovery waits for a run to finish on the shared agent`() {
        val runEntered = CountDownLatch(1)
        val releaseRun = CountDownLatch(1)
        val discoveryEntered = CountDownLatch(1)
        val agent = TestAcpAgent(
            beforeRun = {
                runEntered.countDown()
                check(releaseRun.await(5, TimeUnit.SECONDS))
            },
        )
        val executor = Executors.newFixedThreadPool(2)
        val workDir = Files.createTempDirectory("askimo-acp-run-lock").toFile()
        try {
            val run = executor.submit<Result<String>> {
                agent.run(systemPrompt = "", userInput = "", workDir = workDir)
            }
            assertTrue(runEntered.await(5, TimeUnit.SECONDS))

            val discovery = executor.submit {
                agent.discoverExclusively { discoveryEntered.countDown() }
            }
            assertFalse(discoveryEntered.await(200, TimeUnit.MILLISECONDS))

            releaseRun.countDown()
            assertTrue(run.get(5, TimeUnit.SECONDS).isFailure)
            assertTrue(discoveryEntered.await(5, TimeUnit.SECONDS))
            discovery.get(5, TimeUnit.SECONDS)
        } finally {
            releaseRun.countDown()
            executor.shutdownNow()
            workDir.deleteRecursively()
        }
    }

    @Test
    fun `a run waits for discovery on the shared agent`() {
        val discoveryEntered = CountDownLatch(1)
        val releaseDiscovery = CountDownLatch(1)
        val runEntered = CountDownLatch(1)
        val agent = TestAcpAgent(beforeRun = { runEntered.countDown() })
        val executor = Executors.newFixedThreadPool(2)
        val workDir = Files.createTempDirectory("askimo-acp-discovery-lock").toFile()
        try {
            val discovery = executor.submit {
                agent.discoverExclusively {
                    discoveryEntered.countDown()
                    check(releaseDiscovery.await(5, TimeUnit.SECONDS))
                }
            }

            @Test
            fun `canceling a queued run does not cancel the active run`() {
                val activeEntered = CountDownLatch(1)
                val releaseActive = CountDownLatch(1)
                val activeCancellation = AgentRunCancellation()
                val queuedCancellation = AgentRunCancellation()
                val agent = TestAcpAgent(
                    beforeRun = {
                        activeEntered.countDown()
                        check(releaseActive.await(5, TimeUnit.SECONDS))
                    },
                )
                val executor = Executors.newFixedThreadPool(2)
                val workDir = Files.createTempDirectory("askimo-acp-scoped-cancel").toFile()
                try {
                    val active = executor.submit<Result<String>> {
                        agent.run(
                            systemPrompt = "",
                            userInput = "",
                            workDir = workDir,
                            options = AgentRunOptions(cancellation = activeCancellation),
                        )
                    }
                    assertTrue(activeEntered.await(5, TimeUnit.SECONDS))

                    val queued = executor.submit<Result<String>> {
                        agent.run(
                            systemPrompt = "",
                            userInput = "",
                            workDir = workDir,
                            options = AgentRunOptions(cancellation = queuedCancellation),
                        )
                    }
                    agent.cancel(queuedCancellation)

                    releaseActive.countDown()
                    assertTrue(active.get(5, TimeUnit.SECONDS).isFailure)
                    assertIs<AgentCancelledException>(queued.get(5, TimeUnit.SECONDS).exceptionOrNull())
                } finally {
                    releaseActive.countDown()
                    executor.shutdownNow()
                    workDir.deleteRecursively()
                }
            }
            assertTrue(discoveryEntered.await(5, TimeUnit.SECONDS))

            val run = executor.submit<Result<String>> {
                agent.run(systemPrompt = "", userInput = "", workDir = workDir)
            }
            assertFalse(runEntered.await(200, TimeUnit.MILLISECONDS))

            releaseDiscovery.countDown()
            discovery.get(5, TimeUnit.SECONDS)
            assertTrue(runEntered.await(5, TimeUnit.SECONDS))
            assertTrue(run.get(5, TimeUnit.SECONDS).isFailure)
        } finally {
            releaseDiscovery.countDown()
            executor.shutdownNow()
            workDir.deleteRecursively()
        }
    }

    private class TestAcpAgent(
        private val beforeRun: () -> Unit,
    ) : AcpExternalAgent() {
        override val log = logger<TestAcpAgent>()
        override val kind = AgentKind.CLAUDE
        override val name = "Test ACP agent"
        override val installUrl = ""

        override fun resolveAgentPath(): String = "/missing/askimo-test-agent"

        override fun beforeRun(userInput: String, workDir: File, options: AgentRunOptions) {
            beforeRun()
        }

        override fun launchCommand(agentPath: String, options: AgentRunOptions, workDir: File): List<String> = listOf(agentPath)

        override fun acpProfile(options: AgentRunOptions, workDir: File) = AcpAgentProfile(agentName = name)

        fun discoverExclusively(block: () -> Unit = {}) = withExclusiveOperation(block)
    }
}
