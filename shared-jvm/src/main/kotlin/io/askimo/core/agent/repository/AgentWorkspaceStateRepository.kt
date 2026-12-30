/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.repository

import io.askimo.core.db.AbstractRepository
import io.askimo.core.db.DatabaseManager

/** Latest persisted JSON for one named section of a workspace's UI state. */
data class StoredWorkspaceSection(
    val version: Int,
    val stateJson: String,
)

class AgentWorkspaceStateRepository internal constructor(
    databaseManager: DatabaseManager = DatabaseManager.getInstance(),
) : AbstractRepository(databaseManager) {

    private val queries get() = db.agentWorkspaceStateQueries

    fun find(workspaceId: String, section: String): StoredWorkspaceSection? = queries.selectSection(workspaceId, section)
        .executeAsOneOrNull()
        ?.let { StoredWorkspaceSection(version = it.version.toInt(), stateJson = it.state_json) }

    fun save(workspaceId: String, section: String, version: Int, stateJson: String) {
        queries.upsertSection(
            workspaceId = workspaceId,
            section = section,
            version = version.toLong(),
            stateJson = stateJson,
            updatedAt = System.currentTimeMillis(),
        )
    }

    fun delete(workspaceId: String, section: String) {
        queries.deleteSection(workspaceId, section)
    }

    fun deleteAll(workspaceId: String) {
        queries.deleteByWorkspaceId(workspaceId)
    }
}
