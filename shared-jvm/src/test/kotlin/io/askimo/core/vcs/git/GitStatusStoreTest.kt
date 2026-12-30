/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GitStatusStoreTest {
    @Test
    fun `the published snapshot keeps every repository when batches of several repositories finish at once`() {
        val workspace = Path.of("/workspace").toAbsolutePath()
        val repos = (1..REPOSITORIES).map { workspace.resolve("repo-$it") }
        val executor = Executors.newFixedThreadPool(REPOSITORIES)
        try {
            repeat(ROUNDS) { round ->
                val store = GitStatusStore(workspace) { it in repos }
                val start = CountDownLatch(1)
                val tasks = repos.map { repo ->
                    executor.submit {
                        start.await()
                        store.apply(repo, listOf(repo), GitStatusParseResult(branch = "main"))
                    }
                }
                start.countDown()
                tasks.forEach { it.get(5, TimeUnit.SECONDS) }

                assertEquals(repos.toSet(), store.published.value.repos.keys, "round $round lost a repository")
            }
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    private companion object {
        const val REPOSITORIES = 8
        const val ROUNDS = 200
    }
}
