/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.ResourceCollection
import io.askimo.core.chat.domain.ResourceCollectionOrigin
import io.askimo.core.chat.repository.ChatSessionRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.context.AppContext
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ModelChangedEvent
import io.askimo.core.event.internal.ReasoningEffortChangedEvent
import io.askimo.core.memory.TokenAwareSummarizingMemory
import io.askimo.core.providers.ChatClient
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import io.askimo.core.util.AskimoHome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.nio.file.Path

class SessionContextManagerTest {

    private lateinit var appContext: AppContext
    private lateinit var scope: CoroutineScope
    private lateinit var manager: SessionContextManager
    private val memories = mutableMapOf<String, TokenAwareSummarizingMemory>()

    @BeforeEach
    fun setUp() {
        appContext = mock()
        // A fresh client per call lets tests tell a cached context from a rebuilt one.
        whenever(appContext.createStatefulChatSession(any(), anyOrNull(), any())).thenAnswer { mock<ChatClient>() }
        whenever(appContext.createUtilityClient()).thenReturn(mock())
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        manager = SessionContextManager(
            appContext = appContext,
            sessionRepository = sessionRepository,
            projectRepository = databaseManager.getProjectRepository(),
            resourceCollectionRepository = resourceCollectionRepository,
            sessionMemoryRepository = databaseManager.getSessionMemoryRepository(),
            eventScope = scope,
            memoryFactory = { sessionId -> memories.getOrPut(sessionId) { mock() } },
        )
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        memories.clear()
        sessionRepository.deleteAll()
        resourceCollectionRepository.getAllCollections().forEach { resourceCollectionRepository.deleteCollection(it.id) }
    }

    companion object {
        private lateinit var testBaseScope: AskimoHome.TestBaseScope
        private lateinit var databaseManager: DatabaseManager
        private lateinit var sessionRepository: ChatSessionRepository
        private lateinit var resourceCollectionRepository: ResourceCollectionRepository

        @JvmStatic
        @BeforeAll
        fun setUpClass(@TempDir tempDir: Path) {
            testBaseScope = AskimoHome.withTestBase(tempDir)
            databaseManager = DatabaseManager.getInMemoryTestInstance(this)
            sessionRepository = databaseManager.getChatSessionRepository()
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

    private fun newSession(): String = sessionRepository.createSession(ChatSession(id = "", title = "Session")).id

    /** Event collectors run on another dispatcher hop, so wait briefly for the rebuild. */
    private fun awaitContextRebuilt(sessionId: String, previous: SessionChatContext) {
        val deadline = System.currentTimeMillis() + 2_000
        while (manager.getOrCreateContext(sessionId) === previous && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertNotSame(previous, manager.getOrCreateContext(sessionId))
    }

    @Test
    fun `context is cached and shares the session memory`() {
        val sessionId = newSession()

        val first = manager.getOrCreateContext(sessionId)

        assertSame(first, manager.getOrCreateContext(sessionId))
        assertSame(manager.getOrCreateMemory(sessionId), first.memory)
    }

    @Test
    fun `changing web search rebuilds the context but keeps memory`() {
        val sessionId = newSession()
        val before = manager.getOrCreateContext(sessionId)

        manager.setWebSearch(sessionId, true)
        val after = manager.getOrCreateContext(sessionId)

        assertNotSame(before, after)
        assertSame(before.memory, after.memory)
    }

    @Test
    fun `setting web search to its current value keeps the cached context`() {
        val sessionId = newSession()
        manager.setWebSearch(sessionId, false)
        val before = manager.getOrCreateContext(sessionId)

        manager.setWebSearch(sessionId, false)

        assertSame(before, manager.getOrCreateContext(sessionId))
    }

    @Test
    fun `invalidateContext only affects the given session`() {
        val target = newSession()
        val other = newSession()
        val targetBefore = manager.getOrCreateContext(target)
        val otherBefore = manager.getOrCreateContext(other)

        manager.invalidateContext(target)

        assertNotSame(targetBefore, manager.getOrCreateContext(target))
        assertSame(otherBefore, manager.getOrCreateContext(other))
    }

    @Test
    fun `model change event clears cached contexts but keeps memory`() {
        val sessionId = newSession()
        val before = manager.getOrCreateContext(sessionId)

        runBlocking { EventBus.emit(ModelChangedEvent(provider = ModelProvider.OPENAI, newModel = "gpt-test")) }

        awaitContextRebuilt(sessionId, before)
        assertSame(before.memory, manager.getOrCreateContext(sessionId).memory)
    }

    @Test
    fun `reasoning effort change event clears cached contexts`() {
        val sessionId = newSession()
        val before = manager.getOrCreateContext(sessionId)

        runBlocking {
            EventBus.emit(ReasoningEffortChangedEvent(provider = ModelProvider.OPENAI, model = "gpt-test", newEffort = ReasoningEffort.HIGH))
        }

        awaitContextRebuilt(sessionId, before)
    }

    @Test
    fun `evictSession drops memory and summarizes it when it has new messages`() {
        val sessionId = newSession()
        val memory = manager.getOrCreateMemory(sessionId)
        whenever(memory.hasNewMessagesSinceLastSummary()).thenReturn(true)

        manager.evictSession(sessionId)

        assertNull(manager.getMemory(sessionId))
        verify(memory).triggerAsyncSummarization()
    }

    @Test
    fun `evictSession skips summarization for unchanged memory`() {
        val sessionId = newSession()
        val memory = manager.getOrCreateMemory(sessionId)
        whenever(memory.hasNewMessagesSinceLastSummary()).thenReturn(false)

        manager.evictSession(sessionId)

        verify(memory, never()).triggerAsyncSummarization()
    }

    @Test
    fun `server-managed collection builds the client without a local retriever`() {
        val teamManaged = resourceCollectionRepository.createCollection(
            ResourceCollection(id = "", name = "HR", origin = ResourceCollectionOrigin.TEAM_MANAGED),
        )
        val sessionId = newSession()
        sessionRepository.updateSessionActiveResourceCollections(sessionId, listOf(teamManaged.id))

        manager.getOrCreateContext(sessionId)

        verify(appContext).createStatefulChatSession(eq(sessionId), isNull(), any())
        verify(appContext, never()).getEmbeddingModel()
    }
}
