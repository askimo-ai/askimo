/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.workspace

import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.repository.AgentWorkspaceStateRepository
import io.askimo.core.db.DatabaseManager
import io.askimo.core.logging.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File

data class WorkspaceStateContext(
    val workspaceId: String,
    val root: File,
) {
    constructor(workspace: Workspace) : this(workspace.id, File(workspace.path))
}

/**
 * One independently persisted slice of a workspace's UI state (editor tabs, terminals, ...).
 *
 * Only the latest value is stored. [version] identifies the JSON format so [decode] can read
 * older formats after the shape changes; throw from [decode] to fall back to [default].
 */
interface WorkspaceStateSection<T> {
    /** Stable storage id; never reuse it for a different shape. */
    val key: String
    val version: Int

    fun default(context: WorkspaceStateContext): T

    fun encode(value: T): String

    fun decode(stateJson: String, version: Int, context: WorkspaceStateContext): T
}

/**
 * Caches workspace state sections in memory and persists them on a background queue that
 * coalesces rapid updates so only the latest value per (workspace, section) is written.
 */
class WorkspaceStateStore(
    private val repository: AgentWorkspaceStateRepository,
) {
    private data class SectionKey(val workspaceId: String, val section: String)

    private data class CacheKey(val section: SectionKey, val root: String)

    private data class PendingSave(val version: Int, val stateJson: String)

    private val log = logger<WorkspaceStateStore>()
    private val lock = Any()
    private val writeLock = Any()
    private val cache = mutableMapOf<CacheKey, Any?>()
    private val pendingSaves = mutableMapOf<SectionKey, PendingSave>()
    private val queuedSaves = mutableSetOf<SectionKey>()
    private val saveRequests = Channel<SectionKey>(Channel.UNLIMITED)

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (key in saveRequests) {
                synchronized(lock) { queuedSaves.remove(key) }
                writePending(key)
            }
        }
    }

    fun <T> get(section: WorkspaceStateSection<T>, context: WorkspaceStateContext): T {
        val sectionKey = SectionKey(context.workspaceId, section.key)
        val cacheKey = CacheKey(sectionKey, normalizedRoot(context.root))
        synchronized(lock) {
            if (cacheKey in cache) {
                @Suppress("UNCHECKED_CAST")
                return cache[cacheKey] as T
            }
        }

        val stored = synchronized(lock) { pendingSaves[sectionKey] }
            ?: loadStored(sectionKey)
        val value = stored?.let { decodeOrDefault(section, it, context) } ?: section.default(context)
        synchronized(lock) {
            cache.keys.removeAll { it.section == sectionKey }
            cache[cacheKey] = value
        }
        return value
    }

    fun <T> set(section: WorkspaceStateSection<T>, context: WorkspaceStateContext, value: T) {
        val sectionKey = SectionKey(context.workspaceId, section.key)
        val pending = PendingSave(section.version, section.encode(value))
        synchronized(lock) {
            cache.keys.removeAll { it.section == sectionKey }
            cache[CacheKey(sectionKey, normalizedRoot(context.root))] = value
            pendingSaves[sectionKey] = pending
            if (queuedSaves.add(sectionKey) && !saveRequests.trySend(sectionKey).isSuccess) {
                queuedSaves.remove(sectionKey)
                log.error("Could not queue {} state persistence for workspace {}", section.key, context.workspaceId)
            }
        }
    }

    /** Drops cached and unsaved state for a deleted workspace; stored rows cascade with it. */
    fun forget(workspaceId: String) {
        synchronized(lock) {
            cache.keys.removeAll { it.section.workspaceId == workspaceId }
            pendingSaves.keys.removeAll { it.workspaceId == workspaceId }
        }
    }

    /** Writes every unsaved section synchronously, e.g. before the app exits. */
    fun flush() {
        val keys = synchronized(lock) { pendingSaves.keys.toList() }
        keys.forEach(::writePending)
    }

    private fun writePending(key: SectionKey) {
        synchronized(writeLock) {
            val pending = synchronized(lock) { pendingSaves[key] } ?: return
            try {
                repository.save(key.workspaceId, key.section, pending.version, pending.stateJson)
            } catch (error: Exception) {
                log.error("Failed to persist ${key.section} state for workspace ${key.workspaceId}", error)
                return
            }
            synchronized(lock) {
                if (pendingSaves[key] == pending) pendingSaves.remove(key)
            }
        }
    }

    private fun loadStored(key: SectionKey): PendingSave? = try {
        repository.find(key.workspaceId, key.section)?.let { PendingSave(it.version, it.stateJson) }
    } catch (error: Exception) {
        log.error("Failed to load ${key.section} state for workspace ${key.workspaceId}", error)
        null
    }

    private fun <T> decodeOrDefault(
        section: WorkspaceStateSection<T>,
        stored: PendingSave,
        context: WorkspaceStateContext,
    ): T = try {
        section.decode(stored.stateJson, stored.version, context)
    } catch (error: Exception) {
        log.error("Discarding unreadable ${section.key} state (v${stored.version}) for workspace ${context.workspaceId}", error)
        section.default(context)
    }

    private fun normalizedRoot(root: File): String = root.absoluteFile.normalize().path

    companion object {
        private val sharedStore = lazy {
            WorkspaceStateStore(DatabaseManager.getInstance().getAgentWorkspaceStateRepository()).also { store ->
                // Covers exits that bypass the hosts' quit handlers (e.g. exitProcess, macOS Cmd+Q).
                Runtime.getRuntime().addShutdownHook(Thread(store::flush))
            }
        }

        val shared: WorkspaceStateStore by sharedStore

        /** Flushes unsaved workspace state before exit without opening the database if nothing was used. */
        fun flushShared() {
            if (sharedStore.isInitialized()) sharedStore.value.flush()
        }
    }
}
