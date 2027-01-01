/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.core.util.JsonUtils
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateSection
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

/** Open editor tabs of a workspace, restored against the files that still exist. */
internal object EditorTabsSection : WorkspaceStateSection<AgentWorkspaceTabs> {
    override val key = "editor.tabs"
    override val version = 1

    override fun default(context: WorkspaceStateContext) = AgentWorkspaceTabs()

    override fun encode(value: AgentWorkspaceTabs): String = buildJsonObject {
        put("paths", JsonArray(value.paths.map { JsonPrimitive(it) }))
        put("activePath", value.activePath?.let { JsonPrimitive(it) } ?: JsonNull)
        put("recentPaths", JsonArray(value.recentPaths.map { JsonPrimitive(it) }))
        put("closedPaths", JsonArray(value.closedPaths.map { JsonPrimitive(it) }))
    }.toString()

    override fun decode(stateJson: String, version: Int, context: WorkspaceStateContext): AgentWorkspaceTabs {
        require(version == 1) { "Unsupported editor tabs format v$version." }
        return parse(stateJson).restoredIn(context.root)
    }

    private fun parse(stateJson: String): AgentWorkspaceTabs {
        val jsonObject = JsonUtils.json.parseToJsonElement(stateJson).jsonObject

        fun stringList(name: String): List<String> {
            val array = jsonObject[name] as? JsonArray
                ?: throw IllegalArgumentException("Saved editor tab field '$name' must be an array.")
            return array.map { value ->
                val primitive = value as? JsonPrimitive
                require(primitive != null && primitive.isString) {
                    "Saved editor tab field '$name' must contain only strings."
                }
                primitive.content
            }
        }

        val activePath = when (val value = jsonObject["activePath"]) {
            JsonNull -> null

            is JsonPrimitive -> {
                require(value.isString) { "Saved editor tab field 'activePath' must be a string or null." }
                value.content
            }

            else -> throw IllegalArgumentException("Saved editor tab field 'activePath' is missing or invalid.")
        }

        return AgentWorkspaceTabs(
            paths = stringList("paths"),
            activePath = activePath,
            recentPaths = stringList("recentPaths"),
            closedPaths = stringList("closedPaths"),
        )
    }
}

/** Keeps each workspace's editor tabs. */
internal interface AgentWorkspaceTabStore {
    fun get(workspaceId: String, workspaceRoot: String): AgentWorkspaceTabs

    fun set(workspaceId: String, workspaceRoot: String, tabs: AgentWorkspaceTabs)
}

internal object AgentWorkspaceTabSessions : AgentWorkspaceTabStore {
    override fun get(workspaceId: String, workspaceRoot: String): AgentWorkspaceTabs = WorkspaceStateStore.shared.get(EditorTabsSection, WorkspaceStateContext(workspaceId, File(workspaceRoot)))

    override fun set(workspaceId: String, workspaceRoot: String, tabs: AgentWorkspaceTabs) {
        WorkspaceStateStore.shared.set(EditorTabsSection, WorkspaceStateContext(workspaceId, File(workspaceRoot)), tabs)
    }
}
