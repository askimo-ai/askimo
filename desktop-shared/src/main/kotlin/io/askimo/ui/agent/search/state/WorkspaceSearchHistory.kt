/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.state

import io.askimo.core.config.WorkspaceSearchConfig
import io.askimo.core.util.JsonUtils
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateSection
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

internal object WorkspaceSearchHistorySection : WorkspaceStateSection<List<String>> {
    override val key = "search.history"
    override val version = 1

    override fun default(context: WorkspaceStateContext) = emptyList<String>()

    override fun encode(value: List<String>): String = JsonArray(value.map(::JsonPrimitive)).toString()

    override fun decode(stateJson: String, version: Int, context: WorkspaceStateContext): List<String> {
        require(version == this.version) { "Unsupported search history format v$version." }
        val parsed = try {
            JsonUtils.json.parseToJsonElement(stateJson)
        } catch (_: SerializationException) {
            throw SerializationException("Saved search history JSON is malformed.")
        }
        val entries = parsed as? JsonArray
            ?: throw IllegalArgumentException("Saved search history must be an array.")
        val strings = entries.map { value ->
            val primitive = value as? JsonPrimitive
            require(primitive != null && primitive.isString) { "Saved search history must contain only strings." }
            primitive.content
        }
        return normalize(strings)
    }

    fun normalize(values: List<String>): List<String> = values
        .filter(String::isNotEmpty)
        .distinct()
        .take(WorkspaceSearchConfig.SEARCH_HISTORY_LIMIT)
}

internal interface WorkspaceSearchHistory {
    fun load(): List<String>

    fun record(query: String): List<String>

    fun clear()
}

internal class StoredWorkspaceSearchHistory(
    private val context: WorkspaceStateContext,
    private val store: WorkspaceStateStore,
) : WorkspaceSearchHistory {
    override fun load(): List<String> = synchronized(lock) {
        store.get(WorkspaceSearchHistorySection, context)
    }

    override fun record(query: String): List<String> = synchronized(lock) {
        val current = store.get(WorkspaceSearchHistorySection, context)
        if (query.isEmpty()) return current
        val next = WorkspaceSearchHistorySection.normalize(listOf(query) + current.filterNot { it == query })
        if (next != current) store.set(WorkspaceSearchHistorySection, context, next)
        next
    }

    override fun clear() {
        synchronized(lock) {
            store.set(WorkspaceSearchHistorySection, context, emptyList())
        }
    }

    private companion object {
        val lock = Any()
    }
}
