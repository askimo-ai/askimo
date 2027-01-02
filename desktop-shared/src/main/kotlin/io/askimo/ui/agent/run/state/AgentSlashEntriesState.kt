/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.logging.currentFileLogger
import io.askimo.ui.agent.run.model.mergeAskimoSlashEntries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

private val log = currentFileLogger()

/**
 * Slash-picker entries of the selected agent in one workspace: discovers them in the background,
 * caches them per agent and skill set, and waits before retrying a failed discovery.
 *
 * A discovery that a newer one superseded never applies its result.
 */
internal class AgentSlashEntriesState(
    private val scope: CoroutineScope,
    private val workDir: File,
    private val isReady: (ExternalAgent) -> Boolean,
    private val onDiscoveryFailed: (ExternalAgent, Throwable) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var entries by mutableStateOf<List<AgentSlashEntry>>(emptyList())
        private set

    var isLoading by mutableStateOf(false)
        private set

    var discoveryError by mutableStateOf<String?>(null)
        private set

    private var agentId: String? = null
    private var skillsSignature: String? = null
    private var requestedSignature: String? = null
    private var updatedAtMillis = 0L
    private var attemptedAtMillis = 0L
    private var job: Job? = null
    private val generation = AtomicLong()

    /** Rediscovers [agent]'s entries unless the cached ones are still fresh; [force] skips the cache and the retry wait. */
    fun refresh(agent: ExternalAgent?, skills: List<SkillDefinition>, force: Boolean = false) {
        if (agent == null) {
            stopDiscovery()
            agentId = null
            return
        }
        val signature = skillsSignature(skills)
        val previousAgentId = agentId
        if (previousAgentId != null && previousAgentId != agent.id) {
            entries = emptyList()
            skillsSignature = null
        }
        if (!isReady(agent)) {
            stopDiscovery()
            agentId = agent.id
            skillsSignature = signature
            updatedAtMillis = clock()
            return
        }
        val now = clock()
        if (!force && isUpToDate(agent, signature, now)) return
        startDiscovery(agent, skills, signature, now)
    }

    /** Drops the entries of the previous agent; the next [refresh] discovers the new agent's. */
    fun forgetAgent() {
        entries = emptyList()
        agentId = null
    }

    /** Makes the next [refresh] rediscover, because the skill catalog changed. */
    fun invalidateSkills() {
        skillsSignature = null
        entries = entries.filter { it.source != AgentSlashSource.ASKIMO }
    }

    /** Clears a failure that may have been caused by [agentId] not being signed in yet. */
    fun onAgentSetUp(agentId: String) {
        if (this.agentId == agentId) {
            discoveryError = null
            skillsSignature = null
        }
    }

    private fun stopDiscovery() {
        generation.incrementAndGet()
        job?.cancel()
        entries = emptyList()
        isLoading = false
        discoveryError = null
    }

    private fun isUpToDate(agent: ExternalAgent, signature: String, now: Long): Boolean {
        val isCached = agentId == agent.id && skillsSignature == signature && now - updatedAtMillis < CACHE_MS
        val isWaitingToRetry = discoveryError != null && now - attemptedAtMillis < RETRY_MS
        val isAlreadyLoading = isLoading && agentId == agent.id && requestedSignature == signature
        return isCached || isWaitingToRetry || isAlreadyLoading
    }

    private fun startDiscovery(agent: ExternalAgent, skills: List<SkillDefinition>, signature: String, now: Long) {
        val discoveryGeneration = generation.incrementAndGet()
        job?.cancel()
        agentId = agent.id
        requestedSignature = signature
        attemptedAtMillis = now
        isLoading = true
        discoveryError = null
        job = scope.launch { discover(agent, skills, signature, discoveryGeneration) }
    }

    private suspend fun discover(agent: ExternalAgent, skills: List<SkillDefinition>, signature: String, discoveryGeneration: Long) {
        val materialized = mutableListOf<AutoCloseable>()
        try {
            if (agent.isNativeSkillDiscoverySupported) {
                skills.forEach { skill -> materialized += agent.materializeSkill(skill, workDir) }
            }
            val result = withContext(ioDispatcher) { agent.discoverSlashEntries(workDir, skills) }
            result.fold(
                onSuccess = { discovered ->
                    if (discoveryGeneration == generation.get()) {
                        entries = mergeAskimoSlashEntries(discovered, skills, agent.isNativeSkillDiscoverySupported)
                        skillsSignature = signature
                        updatedAtMillis = clock()
                        discoveryError = null
                    }
                },
                onFailure = { error -> reportFailure(agent, error, discoveryGeneration) },
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            reportFailure(agent, error, discoveryGeneration)
        } finally {
            materialized.asReversed().forEach { handle ->
                runCatching { handle.close() }
                    .onFailure { error -> log.warn("Could not clean up temporary agent skill: {}", error.message, error) }
            }
            if (discoveryGeneration == generation.get()) isLoading = false
        }
    }

    private fun reportFailure(agent: ExternalAgent, error: Throwable, discoveryGeneration: Long) {
        log.warn("Could not discover slash entries for agent {}: {}", agent.id, error.message, error)
        if (discoveryGeneration == generation.get()) {
            discoveryError = error.message
            onDiscoveryFailed(agent, error)
        }
    }

    private companion object {
        const val CACHE_MS = 60_000L
        const val RETRY_MS = 5_000L
    }
}

private fun skillsSignature(skills: List<SkillDefinition>): String = skills.joinToString("|") {
    "${it.relativePath}:${it.name}:${it.description}:${it.absolutePath}:${it.content.hashCode()}"
}
