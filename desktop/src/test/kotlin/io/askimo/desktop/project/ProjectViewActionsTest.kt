/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.event.internal.ProjectRefreshEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexStatus
import io.askimo.desktop.knowledgesource.KnowledgeSourceItem
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

@AskimoTestHome
class ProjectViewActionsTest {
    private val events = CopyOnWriteArrayList<Event>()
    private val collector = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @BeforeEach
    fun setUp() {
        DatabaseManager.reset()
        DatabaseManager.initializeWithDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        collector.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.collect { events += it }
        }
    }

    @AfterEach
    fun tearDown() {
        collector.cancel()
        DatabaseManager.reset()
    }

    @Test
    fun `Re-index is ignored without an embedding model, asks while indexing, and starts otherwise`() {
        IndexStatus.entries.forEach { status ->
            assertEquals(ProjectReIndex.IGNORED, projectReIndex(isEmbeddingModelConfigured = false, indexStatus = status))
        }
        assertEquals(ProjectReIndex.CONFIRM, projectReIndex(isEmbeddingModelConfigured = true, indexStatus = IndexStatus.INDEXING))
        (IndexStatus.entries - IndexStatus.INDEXING).forEach { status ->
            assertEquals(ProjectReIndex.START, projectReIndex(isEmbeddingModelConfigured = true, indexStatus = status))
        }
    }

    @Test
    fun `added sources are merged into the project, indexed when an embedding model is set, and the project is refreshed`() {
        val existing = UrlKnowledgeSourceConfig(resourceIdentifier = "https://example.com/existing")
        val project = DatabaseManager.getInstance().getProjectRepository().createProject(
            Project(id = "", name = "Demo", description = "about demo", knowledgeSources = listOf(existing)),
        )
        val added = KnowledgeSourceItem.Url(id = "u1", url = "https://example.com/new", isValid = true)

        addProjectKnowledgeSources(project, listOf(added), isEmbeddingModelConfigured = true)
        awaitEvents { it.any { event -> event is ProjectRefreshEvent } && it.any { event -> event is IndexingRequestedEvent } }

        val stored = DatabaseManager.getInstance().getProjectRepository().getProject(project.id)!!
        assertEquals("Demo", stored.name)
        assertEquals("about demo", stored.description)
        assertEquals(
            listOf("https://example.com/existing", "https://example.com/new"),
            stored.knowledgeSources.map { it.resourceIdentifier }.sorted(),
        )
        val requested = events.filterIsInstance<IndexingRequestedEvent>().single()
        assertEquals(project.id, requested.containerId)
        assertEquals(IndexingContainerType.PROJECT, requested.containerType)
        assertEquals(listOf("https://example.com/new"), requested.knowledgeSources!!.map { it.resourceIdentifier })
        assertTrue(requested.shouldWatchForChanges)
        val refresh = events.filterIsInstance<ProjectRefreshEvent>().single()
        assertEquals(project.id, refresh.projectId)
    }

    private fun awaitEvents(condition: (List<Event>) -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition(events.toList())) {
            check(System.currentTimeMillis() < deadline) { "Events not posted: $events" }
            Thread.sleep(10)
        }
    }
}
