/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import io.askimo.core.agent.repository.AgentWorkspaceTabRepository
import io.askimo.core.db.DatabaseManager
import io.askimo.core.logging.logger
import io.askimo.core.util.JsonUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

internal class AgentWorkspaceTabStore(
    private val repository: AgentWorkspaceTabRepository,
) {
    private val log = logger<AgentWorkspaceTabStore>()

    fun load(workspaceId: String, workspaceRoot: File): AgentWorkspaceTabs {
        val savedState = repository.findStateByWorkspaceId(workspaceId) ?: return AgentWorkspaceTabs()
        return decode(savedState, workspaceId, workspaceRoot)
    }

    fun save(workspaceId: String, tabs: AgentWorkspaceTabs) {
        saveJson(workspaceId, encode(tabs))
    }

    fun saveJson(workspaceId: String, stateJson: String) {
        repository.saveState(workspaceId, stateJson)
    }

    fun encode(tabs: AgentWorkspaceTabs): String = buildJsonObject {
        put("paths", JsonArray(tabs.paths.map { JsonPrimitive(it) }))
        put("activePath", tabs.activePath?.let { JsonPrimitive(it) } ?: JsonNull)
        put("recentPaths", JsonArray(tabs.recentPaths.map { JsonPrimitive(it) }))
        put("closedPaths", JsonArray(tabs.closedPaths.map { JsonPrimitive(it) }))
    }.toString()

    fun decode(stateJson: String, workspaceId: String, workspaceRoot: File): AgentWorkspaceTabs = try {
        parse(stateJson).restoredIn(workspaceRoot)
    } catch (error: SerializationException) {
        log.error("Failed to decode saved editor tabs for workspace $workspaceId", error)
        AgentWorkspaceTabs()
    } catch (error: IllegalArgumentException) {
        log.error("Failed to decode saved editor tabs for workspace $workspaceId", error)
        AgentWorkspaceTabs()
    }

    private fun parse(stateJson: String): AgentWorkspaceTabs {
        val jsonObject = JsonUtils.json.parseToJsonElement(stateJson).jsonObject

        fun stringList(name: String): List<String> {
            val array = jsonObject[name] as? JsonArray
                ?: throw IllegalArgumentException("Saved editor tab field '$name' must be an array.")
            return array.map { value ->
                val primitive = value as? JsonPrimitive
                if (primitive == null || !primitive.isString) {
                    throw IllegalArgumentException("Saved editor tab field '$name' must contain only strings.")
                }
                primitive.content
            }
        }

        val activePath = when (val value = jsonObject["activePath"]) {
            JsonNull -> null

            is JsonPrimitive -> {
                if (!value.isString) {
                    throw IllegalArgumentException("Saved editor tab field 'activePath' must be a string or null.")
                }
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

internal object AgentWorkspaceTabSessions {
    private val log = logger<AgentWorkspaceTabSessions>()
    private val lock = Any()
    private val saveRequests = Channel<String>(Channel.UNLIMITED)
    private val pendingSaves = mutableMapOf<String, String>()
    private val queuedSaves = mutableSetOf<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy {
        AgentWorkspaceTabStore(DatabaseManager.getInstance().getAgentWorkspaceTabRepository())
    }

    private var currentWorkspaceId: String? = null
    private var currentWorkspaceRoot: String? = null
    private var currentTabs = AgentWorkspaceTabs()

    init {
        scope.launch {
            for (workspaceId in saveRequests) {
                while (true) {
                    val stateJson = synchronized(lock) {
                        pendingSaves[workspaceId].also {
                            if (it == null) queuedSaves.remove(workspaceId)
                        }
                    } ?: break
                    try {
                        store.saveJson(workspaceId, stateJson)
                    } catch (error: Exception) {
                        log.error("Failed to persist editor tabs for workspace $workspaceId", error)
                        val hasNewerState = synchronized(lock) {
                            if (pendingSaves[workspaceId] == stateJson) {
                                queuedSaves.remove(workspaceId)
                                false
                            } else {
                                true
                            }
                        }
                        if (!hasNewerState) break
                        continue
                    }

                    val savedLatestState = synchronized(lock) {
                        if (pendingSaves[workspaceId] == stateJson) {
                            pendingSaves.remove(workspaceId)
                            queuedSaves.remove(workspaceId)
                            true
                        } else {
                            false
                        }
                    }
                    if (savedLatestState) break
                }
            }
        }
    }

    fun get(workspaceId: String, workspaceRoot: String): AgentWorkspaceTabs = synchronized(lock) {
        val normalizedRoot = File(workspaceRoot).absoluteFile.normalize().path
        if (currentWorkspaceId == workspaceId && currentWorkspaceRoot == normalizedRoot) {
            return@synchronized currentTabs
        }

        val root = File(normalizedRoot)
        currentTabs = pendingSaves[workspaceId]?.let { store.decode(it, workspaceId, root) }
            ?: store.load(workspaceId, root)
        currentWorkspaceId = workspaceId
        currentWorkspaceRoot = normalizedRoot
        currentTabs
    }

    fun set(workspaceId: String, workspaceRoot: String, tabs: AgentWorkspaceTabs) {
        val stateJson = store.encode(tabs)
        synchronized(lock) {
            currentWorkspaceId = workspaceId
            currentWorkspaceRoot = File(workspaceRoot).absoluteFile.normalize().path
            currentTabs = tabs
            pendingSaves[workspaceId] = stateJson
            if (queuedSaves.add(workspaceId)) {
                check(saveRequests.trySend(workspaceId).isSuccess) {
                    queuedSaves.remove(workspaceId)
                    "Could not queue editor tab persistence for workspace $workspaceId."
                }
            }
        }
    }

    fun forget(workspaceId: String) {
        synchronized(lock) {
            pendingSaves.remove(workspaceId)
            if (currentWorkspaceId == workspaceId) {
                currentWorkspaceId = null
                currentWorkspaceRoot = null
                currentTabs = AgentWorkspaceTabs()
            }
        }
    }
}
