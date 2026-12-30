/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import io.askimo.core.agent.domain.Workspace
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.time.Instant

class AgentMenuStateTest {

    private fun workspace(id: String, name: String, path: String, lastUsedSeconds: Long) = Workspace(
        id = id,
        name = name,
        path = path,
        lastUsedAt = Instant.fromEpochSeconds(lastUsedSeconds),
    )

    @Test
    fun `recent workspaces skip the current one and list the newest first up to the limit`() {
        val workspaces = listOf(
            workspace("a", "alpha", "/w/alpha", 10),
            workspace("b", "beta", "/w/beta", 40),
            workspace("c", "gamma", "/w/gamma", 30),
            workspace("d", "delta", "/w/delta", 20),
        )

        val recent = recentAgentMenuWorkspaces(workspaces, currentId = "b", isDirectory = { true }, limit = 2)

        assertEquals(listOf("gamma", "delta"), recent.map { it.name })
    }

    @Test
    fun `recent workspaces flag folders that are gone and qualify duplicate names with the parent folder`() {
        val workspaces = listOf(
            workspace("a", "app", "/team/app", 30),
            workspace("b", "app", "/oss/app", 20),
            workspace("c", "site", "/web/site", 10),
        )

        val recent = recentAgentMenuWorkspaces(workspaces, currentId = null, isDirectory = { it != "/oss/app" })

        assertEquals(
            listOf(
                AgentMenuWorkspace("app (team)", "/team/app", isMissing = false),
                AgentMenuWorkspace("app (oss)", "/oss/app", isMissing = true),
                AgentMenuWorkspace("site", "/web/site", isMissing = false),
            ),
            recent,
        )
    }
}
