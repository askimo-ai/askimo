/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.embedding.Embedding
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.model.output.Response
import dev.langchain4j.store.embedding.EmbeddingStore
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.context.AppContext
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.indexing.IndexingCoordinator
import io.askimo.core.rag.indexing.IndexingCoordinatorProvider
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CopyOnWriteArrayList

/** An embedding model that returns constant vectors of [dimension] floats, or fails on demand. */
internal class FakeEmbeddingModel(@Volatile var dimension: Int = 4) : EmbeddingModel {
    @Volatile var failure: Exception? = null

    override fun embedAll(textSegments: List<TextSegment>): Response<List<Embedding>> {
        failure?.let { throw it }
        return Response.from(textSegments.map { Embedding.from(FloatArray(dimension) { 0.5f }) })
    }
}

/**
 * A coordinator whose outcome the test controls. [startIndexing] reports INDEXING, waits on
 * [gate] if one is set, then either throws [failure], or finishes with [succeeds].
 */
internal class FakeCoordinator(
    override val knowledgeSourceConfig: KnowledgeSourceConfig,
    val containerId: String,
    val containerName: String,
    val containerType: IndexingContainerType,
) : IndexingCoordinator<KnowledgeSourceConfig> {
    private val state = MutableStateFlow(IndexProgress())
    override val progress: StateFlow<IndexProgress> = state

    val calls = CopyOnWriteArrayList<String>()

    @Volatile var succeeds = true

    @Volatile var failure: Throwable? = null

    @Volatile var gate: CompletableDeferred<Unit>? = null

    @Volatile var processedFiles = 0

    @Volatile var skippedFileNames: List<String> = emptyList()

    @Volatile var error: String? = null

    @Volatile var watchFailure: Exception? = null

    @Volatile var clearFailure: Exception? = null

    @Volatile var watchScope: CoroutineScope? = null

    val identifier: String get() = knowledgeSourceConfig.resourceIdentifier

    fun count(call: String) = calls.count { it == call }

    fun setProgress(progress: IndexProgress) {
        state.value = progress
    }

    override suspend fun startIndexing(): Boolean {
        calls += "startIndexing"
        state.value = IndexProgress(status = IndexStatus.INDEXING)
        try {
            gate?.await()
        } catch (e: CancellationException) {
            calls += "cancelled"
            throw e
        }
        failure?.let { throw it }
        state.value = if (succeeds) {
            IndexProgress(
                status = IndexStatus.READY,
                processedFiles = processedFiles,
                totalFiles = processedFiles,
                skippedFileNames = skippedFileNames,
            )
        } else {
            IndexProgress(status = IndexStatus.FAILED, error = error)
        }
        return succeeds
    }

    override fun startWatching(scope: CoroutineScope) {
        calls += "startWatching"
        watchFailure?.let { throw it }
        watchScope = scope
        state.value = state.value.copy(status = IndexStatus.WATCHING)
    }

    override fun stopWatching() {
        calls += "stopWatching"
    }

    override fun markQueued() {
        calls += "markQueued"
    }

    override fun clearAll() {
        calls += "clearAll"
        clearFailure?.let { throw it }
    }

    override fun close() {
        calls += "close"
    }
}

/** Hands out [FakeCoordinator]s for one knowledge source type and remembers every one it made. */
internal class FakeCoordinatorProvider(
    private val type: Class<out KnowledgeSourceConfig>,
) : IndexingCoordinatorProvider {
    val created = CopyOnWriteArrayList<FakeCoordinator>()

    /** Runs on each coordinator right after it is made, before it is handed to the indexer. */
    @Volatile var configure: (FakeCoordinator) -> Unit = {}

    /** When set, creating a coordinator for the source throws what this returns. */
    @Volatile var createFailure: (KnowledgeSourceConfig) -> Throwable? = { null }

    /** Everything the indexer passed to [createCoordinator], in call order. */
    val requests = CopyOnWriteArrayList<CreateRequest>()

    data class CreateRequest(
        val containerId: String,
        val containerName: String,
        val containerType: IndexingContainerType,
        val knowledgeSource: KnowledgeSourceConfig,
        val embeddingStore: EmbeddingStore<TextSegment>,
        val embeddingModel: EmbeddingModel,
        val appContext: AppContext,
    )

    override fun supportedType(): Class<out KnowledgeSourceConfig> = type

    override fun createCoordinator(
        containerId: String,
        containerName: String,
        containerType: IndexingContainerType,
        knowledgeSource: KnowledgeSourceConfig,
        embeddingStore: EmbeddingStore<TextSegment>,
        embeddingModel: EmbeddingModel,
        appContext: AppContext,
    ): IndexingCoordinator<KnowledgeSourceConfig> {
        requests += CreateRequest(containerId, containerName, containerType, knowledgeSource, embeddingStore, embeddingModel, appContext)
        createFailure(knowledgeSource)?.let { throw it }
        return FakeCoordinator(knowledgeSource, containerId, containerName, containerType)
            .also(configure)
            .also { created += it }
    }
}
