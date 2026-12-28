/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentRunCacheTest {

    private class Run(var isRunning: Boolean = false) {
        var cancelled = 0
        var closed = false
    }

    private fun cache(maxSize: Int = 3) = AgentRunCache<Run>(
        maxSize = maxSize,
        isRunning = { it.isRunning },
        cancelRun = {
            it.cancelled++
            it.isRunning = false
        },
        close = { it.closed = true },
    )

    @Test
    fun `a workspace stays open until every host showing it has closed`() {
        val cache = cache()

        cache.markOpen("api")
        cache.markOpen("api")
        cache.markClosed("api")
        assertTrue(cache.isOpen("api"))

        cache.markClosed("api")
        assertFalse(cache.isOpen("api"))

        cache.markClosed("api")
        cache.markOpen("api")
        assertTrue(cache.isOpen("api"))
    }

    @Test
    fun `eviction at capacity skips open and running workspaces and takes the oldest other one`() {
        val cache = cache(maxSize = 4)
        val open = Run()
        val running = Run(isRunning = true)
        val idleOld = Run()
        val idleNew = Run()
        cache["open"] = open
        cache["running"] = running
        cache["idleOld"] = idleOld
        cache["idleNew"] = idleNew
        cache.markOpen("open")

        assertEquals("idleOld", cache.evictOneIfFull())
        assertTrue(idleOld.closed)
        assertNull(cache["idleOld"])
        assertEquals(3, cache.size)

        assertNull(cache.evictOneIfFull(), "below capacity nothing is evicted")
    }

    @Test
    fun `the cache grows past capacity while every workspace is open or running`() {
        val cache = cache(maxSize = 2)
        cache["api"] = Run()
        cache["web"] = Run(isRunning = true)
        cache.markOpen("api")

        assertNull(cache.evictOneIfFull())
        cache["cli"] = Run()
        assertEquals(3, cache.size)

        cache.markClosed("api")
        assertEquals("api", cache.evictOneIfFull())
    }

    @Test
    fun `cancelling stops runs but keeps their entries`() {
        val cache = cache()
        val api = Run(isRunning = true)
        val web = Run(isRunning = true)
        val idle = Run()
        cache["api"] = api
        cache["web"] = web
        cache["idle"] = idle
        assertEquals(2, cache.runningCount())

        cache.cancelRuns("api")
        assertFalse(cache.isWorkspaceRunning("api"))
        assertTrue(cache.isWorkspaceRunning("web"))
        assertEquals(api, cache["api"])

        cache.cancelAllRuns()
        assertEquals(0, cache.runningCount())
        assertEquals(listOf(1, 1, 0), listOf(api, web, idle).map { it.cancelled })
        assertEquals(3, cache.size)
        assertFalse(api.closed)
    }
}
