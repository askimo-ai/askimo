/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GitStatusSchedulerTest {
    private val repoA = Path.of("/ws/a")
    private val repoB = Path.of("/ws/b")
    private val repoOf: (Path) -> Path? = { path ->
        when {
            path.startsWith(repoA) -> repoA
            path.startsWith(repoB) -> repoB
            else -> null
        }
    }

    @Test
    fun `open files come first and each repo gets at most one batch`() {
        val scheduler = GitStatusScheduler(repoOf, maxPathsPerBatch = 2)
        scheduler.setVisible(listOf(repoA.resolve("v1"), repoA.resolve("v2"), repoB.resolve("v3")), emptyList())
        scheduler.setOpenFiles(listOf(repoA.resolve("open")), active = repoA.resolve("open"))

        val batches = scheduler.nextBatches(slots = 1)

        assertEquals(listOf(GitStatusScheduler.Batch(repoA, listOf(repoA.resolve("open"), repoA.resolve("v1")))), batches)
    }

    @Test
    fun `repo in flight is skipped until complete, and stale paths are re-queued once`() {
        val scheduler = GitStatusScheduler(repoOf)
        val file = repoA.resolve("f")
        scheduler.setVisible(listOf(file), emptyList())
        val first = scheduler.nextBatches(2).single()

        scheduler.markStale(file)
        scheduler.markStale(file)
        assertTrue(scheduler.nextBatches(2).isEmpty(), "repo still in flight")

        scheduler.complete(first, success = true)
        assertEquals(listOf(GitStatusScheduler.Batch(repoA, listOf(file))), scheduler.nextBatches(2))
    }

    @Test
    fun `change in a collapsed folder re-checks the nearest visible ancestor`() {
        val scheduler = GitStatusScheduler(repoOf)
        val folder = repoA.resolve("src")
        scheduler.setVisible(emptyList(), listOf(folder))
        scheduler.complete(scheduler.nextBatches(1).single(), success = true)

        scheduler.markStale(folder.resolve("deep/hidden.kt"))

        assertEquals(listOf(GitStatusScheduler.Batch(repoA, listOf(folder))), scheduler.nextBatches(1))
    }

    @Test
    fun `paths covered by a folder in the same batch are dropped`() {
        val scheduler = GitStatusScheduler(repoOf)
        scheduler.setVisible(listOf(repoA.resolve("src/a.kt")), listOf(repoA.resolve("src")))

        assertEquals(listOf(repoA.resolve("src")), scheduler.nextBatches(1).single().paths)
    }

    @Test
    fun `paths outside repos are never queried and failing repos pause`() {
        val scheduler = GitStatusScheduler(repoOf, maxFailures = 2)
        scheduler.setVisible(listOf(Path.of("/ws/loose.txt"), repoA.resolve("f")), emptyList())

        val pauseEvents = List(2) {
            val batch = scheduler.nextBatches(1).single()
            assertEquals(repoA, batch.repoRoot)
            scheduler.complete(batch, success = false)
        }
        assertEquals(listOf(false, true), pauseEvents, "only the failure that pauses the repo is reported")
        assertTrue(scheduler.nextBatches(1).isEmpty(), "paused after repeated failures")

        scheduler.markRepoStale(repoA)
        assertEquals(repoA, scheduler.nextBatches(1).single().repoRoot)
    }
}
