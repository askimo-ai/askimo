/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.repository

import io.askimo.core.db.AbstractRepository
import io.askimo.core.db.DatabaseManager

class AgentWorkspaceTabRepository internal constructor(
    databaseManager: DatabaseManager = DatabaseManager.getInstance(),
) : AbstractRepository(databaseManager) {

    private val queries get() = db.agentWorkspaceTabsQueries

    fun findStateByWorkspaceId(workspaceId: String): String? = queries.selectStateByWorkspaceId(workspaceId).executeAsOneOrNull()

    fun saveState(workspaceId: String, stateJson: String) {
        queries.upsertState(workspaceId = workspaceId, stateJson = stateJson)
    }

    fun deleteStateByWorkspaceId(workspaceId: String) {
        queries.deleteStateByWorkspaceId(workspaceId)
    }
}
