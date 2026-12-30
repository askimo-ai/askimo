/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.domain.KnowledgeSourcePriority
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@AskimoTestHome
internal class IndexRegistryTest {
    private val collections: ResourceCollectionRepository = mock()
    private val resolver = ContainerResolver(mock(), collections)
    private val progress = IndexProgressTracker(collections, resolver)
    private val registry = IndexRegistry(progress)

    private val key = ContainerKey("reg-a", IndexingContainerType.PROJECT)
    private val otherKey = ContainerKey("reg-b", IndexingContainerType.PROJECT)

    private fun coordinator(address: String, status: IndexStatus = IndexStatus.READY) = FakeCoordinator(UrlKnowledgeSourceConfig(address), key.id, "A", key.type)
        .apply { setProgress(IndexProgress(status = status)) }

    @Test
    fun `a container nobody registered has no coordinators and is not fully indexed`() {
        assertNull(registry.coordinatorsFor(key))
        assertFalse(registry.isFullyIndexed(key))
    }

    @Test
    fun `registering replaces the coordinators unless it appends`() {
        val first = coordinator("https://a.test")
        val second = coordinator("https://b.test")
        val third = coordinator("https://c.test")

        registry.registerCoordinators(key, listOf(first), append = false)
        registry.registerCoordinators(key, listOf(second), append = true)
        assertEquals(listOf(first, second), registry.coordinatorsFor(key))

        registry.registerCoordinators(key, listOf(third), append = false)
        assertEquals(listOf(third), registry.coordinatorsFor(key))
    }

    @Test
    fun `appending to a container without coordinators just registers them`() {
        val only = coordinator("https://a.test")

        registry.registerCoordinators(key, listOf(only), append = true)

        assertEquals(listOf(only), registry.coordinatorsFor(key))
    }

    @Test
    fun `containers are tracked separately`() {
        registry.registerCoordinators(key, listOf(coordinator("https://a.test")), append = false)

        assertNull(registry.coordinatorsFor(otherKey))
        assertNull(registry.coordinatorsFor(key.copy(type = IndexingContainerType.RESOURCE_COLLECTION)))
    }

    @Test
    fun `a container is fully indexed only when every coordinator is ready or watching`() {
        registry.registerCoordinators(key, listOf(coordinator("https://a.test", IndexStatus.READY), coordinator("https://b.test", IndexStatus.WATCHING)), append = false)
        registry.registerCoordinators(otherKey, listOf(coordinator("https://a.test", IndexStatus.READY), coordinator("https://b.test", IndexStatus.INDEXING)), append = false)

        assertTrue(registry.isFullyIndexed(key))
        assertFalse(registry.isFullyIndexed(otherKey))
    }

    @Test
    fun `a container whose coordinator list is empty counts as fully indexed`() {
        registry.registerCoordinators(key, emptyList(), append = false)

        assertTrue(registry.isFullyIndexed(key))
    }

    @Test
    fun `a coordinator is found by its source identifier even if the config differs`() {
        val live = coordinator("https://a.test")
        registry.registerCoordinators(key, listOf(live, coordinator("https://b.test")), append = false)

        val sameSourceOtherConfig = UrlKnowledgeSourceConfig("https://a.test", priority = KnowledgeSourcePriority.HIGH)

        assertEquals(live, registry.findCoordinator(key, sameSourceOtherConfig))
        assertNull(registry.findCoordinator(key, UrlKnowledgeSourceConfig("https://missing.test")))
        assertNull(registry.findCoordinator(otherKey, sameSourceOtherConfig))
    }

    @Test
    fun `removing a source clears and closes only its coordinator`() {
        val removed = coordinator("https://a.test")
        val kept = coordinator("https://b.test")
        registry.registerCoordinators(key, listOf(removed, kept), append = false)

        assertTrue(registry.removeSource(key, UrlKnowledgeSourceConfig("https://a.test")))

        assertEquals(listOf("clearAll", "close"), removed.calls.toList())
        assertEquals(emptyList(), kept.calls.toList())
        assertEquals(listOf(kept), registry.coordinatorsFor(key))
    }

    @Test
    fun `removing a source nobody indexed reports that nothing was removed`() {
        val kept = coordinator("https://b.test")
        registry.registerCoordinators(key, listOf(kept), append = false)

        assertFalse(registry.removeSource(key, UrlKnowledgeSourceConfig("https://missing.test")))
        assertFalse(registry.removeSource(otherKey, UrlKnowledgeSourceConfig("https://b.test")))

        assertEquals(listOf(kept), registry.coordinatorsFor(key))
        assertEquals(emptyList(), kept.calls.toList())
    }

    @Test
    fun `wiping an index releases its coordinators and keeps its progress`() {
        val live = coordinator("https://a.test")
        registry.registerCoordinators(key, listOf(live), append = false)
        progress.update(key.id, key.type, IndexProgress(status = IndexStatus.READY, processedFiles = 4))

        registry.wipeIndex(key)

        assertEquals(listOf("clearAll", "close"), live.calls.toList())
        assertNull(registry.coordinatorsFor(key))
        assertEquals(4, progress.flow(key.id, key.type).value.processedFiles)
    }

    @Test
    fun `removing a container releases its coordinators and resets its progress`() {
        val live = coordinator("https://a.test")
        registry.registerCoordinators(key, listOf(live), append = false)
        progress.update(key.id, key.type, IndexProgress(status = IndexStatus.READY, processedFiles = 4))

        registry.remove(key.id, key.type, deleteContainerFolder = false)

        assertEquals(listOf("clearAll", "close"), live.calls.toList())
        assertNull(registry.coordinatorsFor(key))
        assertEquals(IndexStatus.NOT_STARTED, progress.flow(key.id, key.type).value.status)
    }

    @Test
    fun `a failing coordinator cleanup does not leave the container registered`() {
        val live = coordinator("https://a.test").also { it.clearFailure = IllegalStateException("locked") }
        registry.registerCoordinators(key, listOf(live), append = false)

        runCatching { registry.wipeIndex(key) }

        assertNull(registry.coordinatorsFor(key))
        assertEquals(listOf("clearAll"), live.calls.toList())
    }
}
