/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.domain.ResourceCollection
import io.askimo.core.chat.domain.ResourceCollectionOrigin
import io.askimo.core.chat.repository.ChatSessionRepository
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.context.AppContext
import io.askimo.core.context.AppContextParams
import io.askimo.core.db.DatabaseManager
import io.askimo.core.providers.ChatClient
import io.askimo.core.providers.ModelProvider
import io.askimo.core.util.AskimoHome
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.nio.file.Path

/**
 * Regression coverage for [ChatSessionService.getActiveServerManagedCollectionIds] — must share
 * [ChatSessionService]'s exact "project → chip" precedence rule with
 * [ChatSessionService.getOrCreateContextForSession] (via the shared private
 * `resolveActiveContainer` helper) so the two never drift, and must only ever return ids for
 * team-managed collections (never local ones, never when a project is active).
 */
class ChatSessionServiceTeamCollectionTest {

    private lateinit var service: ChatSessionService

    @AfterEach
    fun tearDown() {
        sessionRepository.deleteAll()
        resourceCollectionRepository.getAllCollections().forEach { resourceCollectionRepository.deleteCollection(it.id) }
        projectRepository.getAllProjects().forEach { projectRepository.deleteProject(it.id) }
    }

    companion object {
        private lateinit var testBaseScope: AskimoHome.TestBaseScope
        private lateinit var databaseManager: DatabaseManager
        private lateinit var sessionRepository: ChatSessionRepository
        private lateinit var projectRepository: ProjectRepository
        private lateinit var resourceCollectionRepository: ResourceCollectionRepository

        @JvmStatic
        @BeforeAll
        fun setUpClass(@TempDir tempDir: Path) {
            testBaseScope = AskimoHome.withTestBase(tempDir)
            databaseManager = DatabaseManager.getInMemoryTestInstance(this)

            sessionRepository = databaseManager.getChatSessionRepository()
            projectRepository = databaseManager.getProjectRepository()
            resourceCollectionRepository = databaseManager.getResourceCollectionRepository()
        }

        @JvmStatic
        @AfterAll
        fun tearDownClass() {
            if (::databaseManager.isInitialized) databaseManager.close()
            DatabaseManager.reset()
            if (::testBaseScope.isInitialized) testBaseScope.close()
        }
    }

    private fun newService(appContext: AppContext = mock()): ChatSessionService = ChatSessionService(
        sessionRepository = sessionRepository,
        messageRepository = databaseManager.getChatMessageRepository(),
        sessionMemoryRepository = databaseManager.getSessionMemoryRepository(),
        projectRepository = projectRepository,
        resourceCollectionRepository = resourceCollectionRepository,
        appContext = appContext,
    )

    /** An [AppContext] that can build sessions: a fresh client per call, plus what memory creation needs. */
    private fun chatCapableAppContext(): AppContext {
        val params = mock<AppContextParams>()
        whenever(params.model).thenReturn("gpt-test")
        return mock<AppContext>().also { appContext ->
            whenever(appContext.createUtilityClient()).thenReturn(mock())
            whenever(appContext.getActiveProvider()).thenReturn(ModelProvider.OPENAI)
            whenever(appContext.params).thenReturn(params)
            whenever(appContext.buildUserMemoryPrefix()).thenReturn("")
            whenever(appContext.createStatefulChatSession(any(), anyOrNull(), any())).thenAnswer { mock<ChatClient>() }
        }
    }

    @Test
    fun `changing active collections rebuilds the cached context but keeps memory`() {
        service = newService(chatCapableAppContext())
        val teamManaged = resourceCollectionRepository.createCollection(
            ResourceCollection(id = "", name = "HR", origin = ResourceCollectionOrigin.TEAM_MANAGED),
        )
        val session = sessionRepository.createSession(ChatSession(id = "", title = "Switching chips"))
        val before = service.getOrCreateContextForSession(session.id)

        service.updateSessionActiveResourceCollections(session.id, listOf(teamManaged.id))
        val after = service.getOrCreateContextForSession(session.id)

        assertNotSame(before, after)
        assertSame(before.memory, after.memory)
        after.memory.close()
    }

    @Test
    fun `returns empty when no collection is active`() {
        service = newService()
        val session = sessionRepository.createSession(ChatSession(id = "", title = "No collection"))

        assertTrue(service.getActiveServerManagedCollectionIds(session.id).isEmpty())
    }

    @Test
    fun `returns empty when the active chip-selected collection is local`() {
        service = newService()
        val local = resourceCollectionRepository.createCollection(
            ResourceCollection(id = "", name = "Local Docs", origin = ResourceCollectionOrigin.LOCAL),
        )
        val session = sessionRepository.createSession(ChatSession(id = "", title = "Local chip"))
        sessionRepository.updateSessionActiveResourceCollections(session.id, listOf(local.id))

        assertTrue(service.getActiveServerManagedCollectionIds(session.id).isEmpty())
    }

    @Test
    fun `returns the id when the active chip-selected collection is team-managed`() {
        service = newService()
        val teamManaged = resourceCollectionRepository.createCollection(
            ResourceCollection(id = "", name = "HR", origin = ResourceCollectionOrigin.TEAM_MANAGED),
        )
        val session = sessionRepository.createSession(ChatSession(id = "", title = "Team chip"))
        sessionRepository.updateSessionActiveResourceCollections(session.id, listOf(teamManaged.id))

        assertEquals(listOf(teamManaged.id), service.getActiveServerManagedCollectionIds(session.id))
    }

    @Test
    fun `returns empty when a project is active, even if a team-managed collection is also chip-selected`() {
        service = newService()
        val teamManaged = resourceCollectionRepository.createCollection(
            ResourceCollection(id = "", name = "HR", origin = ResourceCollectionOrigin.TEAM_MANAGED),
        )
        val project = projectRepository.createProject(Project(id = "", name = "My Project", knowledgeSources = emptyList()))
        val session = sessionRepository.createSession(
            ChatSession(id = "", title = "Project session", projectId = project.id),
        )
        sessionRepository.updateSessionActiveResourceCollections(session.id, listOf(teamManaged.id))

        // Project takes precedence over the chip, per resolveActiveContainer's precedence rule —
        // same rule getOrCreateContextForSession applies when building the local retriever.
        assertTrue(service.getActiveServerManagedCollectionIds(session.id).isEmpty())
    }
}
