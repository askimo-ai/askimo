/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.action

import io.askimo.core.vcs.VcsCloneBlock
import io.askimo.core.vcs.VcsCloneResult
import io.askimo.core.vcs.VcsOutputLine
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.nio.file.Paths

@AskimoTestHome
class GitCloneCoordinatorTest {
    private val parent: Path = Paths.get("/projects")

    @Test
    fun `a clone that works hands over the new folder, with git's output shown while it ran`() = runBlocking {
        val cloned = mutableListOf<Path>()
        val gate = CompletableDeferred<Unit>()
        val requests = mutableListOf<List<Any>>()

        coroutineScope {
            val coordinator = GitCloneCoordinator(
                clone = { url, dir, name, onOutput ->
                    requests += listOf(url, dir, name)
                    onOutput(VcsOutputLine("Receiving objects:  10% (1/10)", isRedrawn = true))
                    onOutput(VcsOutputLine("Receiving objects: 100% (10/10), done."))
                    gate.await()
                    VcsCloneResult.Done(dir.resolve(name))
                },
                scope = this,
                onCloned = { cloned.add(it) },
            )

            val job = coordinator.start("https://host/o/repo.git", parent, "repo")
            yield()

            assertTrue(coordinator.isRunning)
            assertEquals(listOf("Receiving objects: 100% (10/10), done."), coordinator.output)
            assertNull(coordinator.start("https://host/o/other.git", parent, "other"), "one clone at a time")

            gate.complete(Unit)
            job?.join()

            assertFalse(coordinator.isRunning)
            assertNull(coordinator.failure)
        }

        assertEquals(listOf(parent.resolve("repo")), cloned)
        assertEquals(listOf(listOf("https://host/o/repo.git", parent, "repo")), requests)
    }

    @Test
    fun `a clone that fails keeps git's message until the next clone starts`() = runBlocking {
        val results = ArrayDeque(
            listOf(
                VcsCloneResult.Failed("fatal: repository not found"),
                VcsCloneResult.Blocked(VcsCloneBlock.FOLDER_EXISTS),
            ),
        )
        val cloned = mutableListOf<Path>()

        coroutineScope {
            val coordinator = GitCloneCoordinator({ _, _, _, _ -> results.removeFirst() }, scope = this, onCloned = { cloned.add(it) })

            coordinator.start("https://host/o/repo.git", parent, "repo")?.join()
            assertEquals(GitCloneFailure.Git("fatal: repository not found"), coordinator.failure)
            assertFalse(coordinator.isRunning)

            coordinator.start("https://host/o/repo.git", parent, "repo")?.join()
            assertEquals(GitCloneFailure.Blocked(VcsCloneBlock.FOLDER_EXISTS), coordinator.failure)
        }

        assertTrue(cloned.isEmpty())
    }

    @Test
    fun `cancel stops a running clone without a failure, and the next clone can start`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        var isFirst = true

        coroutineScope {
            val coordinator = GitCloneCoordinator(
                clone = { _, dir, name, _ ->
                    if (isFirst) {
                        isFirst = false
                        started.complete(Unit)
                        try {
                            CompletableDeferred<Unit>().await()
                        } finally {
                            stopped.complete(Unit)
                        }
                    }
                    VcsCloneResult.Done(dir.resolve(name))
                },
                scope = this,
                onCloned = {},
            )

            val job = coordinator.start("https://host/o/repo.git", parent, "repo")
            started.await()
            coordinator.cancel()
            job?.join()
            stopped.await()

            assertFalse(coordinator.isRunning)
            assertNull(coordinator.failure)
            coordinator.start("https://host/o/repo.git", parent, "repo")?.join()
            assertNull(coordinator.failure)
        }
    }
}
