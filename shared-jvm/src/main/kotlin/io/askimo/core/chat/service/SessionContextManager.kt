/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import dev.langchain4j.rag.content.retriever.ContentRetriever
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever
import io.askimo.core.cache.SynchronizedCache
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.repository.ChatSessionRepository
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.chat.repository.SessionMemoryRepository
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ModelChangedEvent
import io.askimo.core.event.internal.ReasoningEffortChangedEvent
import io.askimo.core.logging.logger
import io.askimo.core.memory.TokenAwareSummarizingMemory
import io.askimo.core.providers.ChatClient
import io.askimo.core.rag.KnowledgeSourceMinScoreResolver
import io.askimo.core.rag.KnowledgeSourcePriorityResolver
import io.askimo.core.rag.RagUtils
import io.askimo.core.rag.container.IndexingContainer
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.container.asIndexingContainer
import io.github.reactivecircus.cache4k.Cache
import io.github.reactivecircus.cache4k.CacheEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes

/**
 * Owns the per-session runtime state behind [ChatSessionService]: the cached
 * [SessionChatContext] (ChatClient + RAG retriever), the shared conversation memory,
 * and the web-search-in-RAG toggle.
 *
 * Contexts are dropped whenever their inputs change (model, reasoning effort, active
 * RAG container, web search); memory survives those changes so the conversation continues.
 * The memory factory is overridable so tests don't need a real AI provider.
 */
internal class SessionContextManager(
    private val appContext: AppContext,
    private val sessionRepository: ChatSessionRepository,
    private val projectRepository: ProjectRepository,
    private val resourceCollectionRepository: ResourceCollectionRepository,
    sessionMemoryRepository: SessionMemoryRepository,
    eventScope: CoroutineScope,
    private val memoryFactory: (sessionId: String) -> TokenAwareSummarizingMemory = { sessionId ->
        TokenAwareSummarizingMemory(
            appContext,
            sessionId = sessionId,
            sessionMemoryRepository = sessionMemoryRepository,
            userMemoryRepository = DatabaseManager.getInstance().getUserMemoryRepository(),
            summarizationTimeoutSeconds = AppConfig.models.requestTimeoutInSeconds,
        )
    },
) {
    private val log = logger<SessionContextManager>()

    /**
     * Cache of session contexts (ChatClient + memory). Each session can have two
     * contexts (regular + vision), keyed as "sessionId" / "sessionId_vision".
     * See [SynchronizedCache] for why this isn't a raw cache4k `Cache`.
     */
    private val sessionContextCache = SynchronizedCache(
        Cache.Builder<String, SessionChatContext>()
            .maximumCacheSize(CACHE_SIZE) // regular + vision clients
            .expireAfterAccess(30.minutes)
            .eventListener { event ->
                if (event.evictedValueOrNull() != null) {
                    log.debug("Evicting session context for session {} (event: {})", event.key, event::class.simpleName)
                }
            }
            .build(),
    )

    /**
     * Shared memory instances — regular and vision clients use the same memory
     * to keep conversation continuity. See [SynchronizedCache] for why this isn't
     * a raw cache4k `Cache`.
     */
    private val memoryCache = SynchronizedCache(
        Cache.Builder<String, TokenAwareSummarizingMemory>()
            .maximumCacheSize(CACHE_SIZE) // matches sessionContextCache's size
            .expireAfterAccess(30.minutes)
            .eventListener { event -> event.evictedValueOrNull()?.let { onMemoryEvicted(event.key, it) } }
            .build(),
    )

    /**
     * Per-session web-search-in-RAG toggle. Absent = false. Changing the value
     * invalidates the session context cache (memory cache is left untouched).
     */
    private val sessionWebSearchState = ConcurrentHashMap<String, Boolean>()

    init {
        eventScope.launch {
            EventBus.internalEvents
                .filterIsInstance<ModelChangedEvent>()
                .collect { event ->
                    log.info("Model changed to ${event.newModel} for provider ${event.provider}, clearing cached contexts")
                    invalidateAllContexts()
                }
        }
        eventScope.launch {
            EventBus.internalEvents
                .filterIsInstance<ReasoningEffortChangedEvent>()
                .collect { event ->
                    log.info("Reasoning effort changed to ${event.newEffort} for ${event.model} (${event.provider}), clearing cached contexts")
                    invalidateAllContexts()
                }
        }
    }

    /**
     * Skip summarization if nothing changed since the last cycle (avoids a wasteful
     * AI call, e.g. user opened a session and left without sending).
     */
    private fun onMemoryEvicted(sessionId: String, memory: TokenAwareSummarizingMemory) {
        if (memory.hasNewMessagesSinceLastSummary()) {
            log.debug("Memory evicted for session {}, triggering background summarization", sessionId)
            memory.triggerAsyncSummarization()
        } else {
            log.debug("Memory evicted for session {}, no new messages since last summary — skipping", sessionId)
        }
    }

    /** Enables/disables web search in RAG; rebuilds the context only when the value changes. */
    fun setWebSearch(sessionId: String, enabled: Boolean) {
        val wasEnabled = sessionWebSearchState.put(sessionId, enabled)
        if (wasEnabled != enabled) {
            sessionContextCache.invalidate(sessionId)
            log.debug(
                "Web search in RAG {} for session {}, context cache invalidated",
                if (enabled) "enabled" else "disabled",
                sessionId,
            )
        }
    }

    /** Drops the cached context for [sessionId] so the next send rebuilds it. Memory is kept. */
    fun invalidateContext(sessionId: String) {
        sessionContextCache.invalidate(sessionId)
    }

    /** Drops every cached context, e.g. after the model or reasoning effort changed. Memory is kept. */
    fun invalidateAllContexts() {
        sessionContextCache.invalidateAll()
    }

    /** Forgets everything cached for a deleted session; evicted memory may still summarize. */
    fun evictSession(sessionId: String) {
        sessionContextCache.invalidate(sessionId)
        sessionContextCache.invalidate("${sessionId}_vision")
        memoryCache.invalidate(sessionId)
        sessionWebSearchState.remove(sessionId)
    }

    fun getMemory(sessionId: String): TokenAwareSummarizingMemory? = memoryCache.get(sessionId)

    fun getOrCreateMemory(sessionId: String): TokenAwareSummarizingMemory = memoryCache.getOrPut(sessionId) { memoryFactory(sessionId) }

    fun getOrCreateContext(sessionId: String): SessionChatContext = sessionContextCache.getOrPut(sessionId) {
        // Reuse shared memory across regular and vision clients
        val sharedMemory = getOrCreateMemory(sessionId)
        val useWebSearch = sessionWebSearchState[sessionId] == true

        val retriever = resolveActiveContainer(sessionId)?.let { container ->
            log.debug("Session {} using RAG container: {} {}, useWebSearch={}", sessionId, container.type, container.id, useWebSearch)
            createRetrieverForContainer(appContext.createUtilityClient(), container, useWebSearch)
        }

        val chatClient = appContext.createStatefulChatSession(
            sessionId = sessionId,
            retriever = retriever,
            memory = sharedMemory,
        )

        SessionChatContext(chatClient, sharedMemory)
    }

    /** See [ChatSessionService.getActiveServerManagedCollectionIds]. */
    fun activeServerManagedCollectionIds(sessionId: String): List<String> {
        val container = resolveActiveContainer(sessionId)
        return if (container is IndexingContainer.ServerResourceCollectionContainer) {
            listOf(container.id)
        } else {
            emptyList()
        }
    }

    /**
     * Resolves the single RAG container backing [sessionId]'s retriever: a project's
     * sources take precedence; otherwise the session's chip-selected Resource
     * Collection (at most one is ever active — local or server-managed, see
     * [io.askimo.core.chat.domain.ResourceCollectionOrigin]). Only one container is
     * active at a time — combining both is a possible future enhancement.
     *
     * Shared by [getOrCreateContext] and [activeServerManagedCollectionIds] so the
     * two never drift on what "the active container" means for a session.
     */
    private fun resolveActiveContainer(sessionId: String): IndexingContainer? {
        val project = projectRepository.findProjectBySessionId(sessionId)
        return project?.asIndexingContainer()
            ?: sessionRepository.getSession(sessionId)
                ?.activeResourceCollectionIds
                ?.firstOrNull()
                ?.let { resourceCollectionRepository.getCollection(it) }
                ?.asIndexingContainer()
    }

    /**
     * Re-reads [container]'s knowledge sources so priority changes reach a session whose
     * retriever is already cached. Falls back to the sources the retriever was built with.
     */
    private fun currentKnowledgeSources(container: IndexingContainer): List<KnowledgeSourceConfig> = runCatching {
        when (container.type) {
            IndexingContainerType.PROJECT -> projectRepository.getProject(container.id)?.knowledgeSources
            IndexingContainerType.RESOURCE_COLLECTION -> resourceCollectionRepository.getCollection(container.id)?.knowledgeSources
        }
    }.getOrNull() ?: container.knowledgeSources

    /**
     * Build a [ContentRetriever] for any RAG-indexed [IndexingContainer] (a project or a
     * resource collection). Same pipeline for both — hybrid vector (JVector) + keyword
     * (Lucene) search with RRF fusion, optionally augmented with live web search.
     */
    private fun createRetrieverForContainer(
        classifierChatClient: ChatClient,
        container: IndexingContainer,
        useWebSearch: Boolean,
    ): ContentRetriever? {
        if (container is IndexingContainer.ServerResourceCollectionContainer) {
            // Server-managed collections have no local embedding store or Lucene index —
            // retrieval for these is performed entirely on the remote side. The active
            // collection id is instead surfaced via activeServerManagedCollectionIds() and
            // threaded through ProxyChatContext at send time (see SessionManager.kt).
            log.debug("Session container {} is server-managed — no local retriever built, remote side handles retrieval", container.id)
            return null
        }

        return try {
            val embeddingModel = appContext.getEmbeddingModel()
            val embeddingStore = RagUtils.getEmbeddingStore(container.id, embeddingModel)
            val ragConfig = AppConfig.rag

            // The stock vector retriever must use the loosest configured cutoff (global default
            // or any per-source override, whichever is lower), not the strict global default —
            // otherwise a source configured to be more lenient than the global default would have
            // its results dropped here before HybridContentRetriever ever sees them. The real
            // per-source (or global) cutoff is enforced downstream in HybridContentRetriever via
            // KnowledgeSourceMinScoreResolver.
            val configuredOverrides = currentKnowledgeSources(container).mapNotNull { it.minScoreOverride }
            val vectorRetrieverFloorMinScore = (configuredOverrides + ragConfig.vectorSearchMinScore).min()

            RagUtils.enrichContentRetrieverWithLucene(
                classifierChatClient,
                container.id,
                EmbeddingStoreContentRetriever.builder()
                    .embeddingStore(embeddingStore)
                    .embeddingModel(embeddingModel)
                    .maxResults(ragConfig.vectorSearchMaxResults)
                    .minScore(vectorRetrieverFloorMinScore)
                    .build(),
                container.knowledgeSources.map { it.resourceIdentifier },
                useWebSearch = useWebSearch,
                priorityResolver = KnowledgeSourcePriorityResolver { currentKnowledgeSources(container) },
                embeddingModel = embeddingModel,
                minScoreResolver = KnowledgeSourceMinScoreResolver { currentKnowledgeSources(container) },
            )
        } catch (e: Exception) {
            log.error("Failed to create content retriever for ${container.type} ${container.id}", e)
            null
        }
    }

    private companion object {
        const val CACHE_SIZE = 20L

        /**
         * Returns the value carried by this event if it represents an actual eviction
         * (explicit removal, expiry, or size-based eviction) — mirrors Caffeine's
         * `RemovalListener` semantics, which cache4k splits into separate event types.
         */
        fun <K : Any, V : Any> CacheEvent<K, V>.evictedValueOrNull(): V? = when (this) {
            is CacheEvent.Removed -> value
            is CacheEvent.Expired -> value
            is CacheEvent.Evicted -> value
            is CacheEvent.Created, is CacheEvent.Updated -> null
        }
    }
}
