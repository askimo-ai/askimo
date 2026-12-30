/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.domain.ResourceCollection
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.rag.container.IndexingContainerType
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

internal class ContainerResolverTest {
    private val projects: ProjectRepository = mock()
    private val collections: ResourceCollectionRepository = mock()
    private val resolver = ContainerResolver(projects, collections)

    @Test
    fun `a project id is looked up among projects only`() {
        whenever(projects.getProject("p1")).thenReturn(Project(id = "p1", name = "Project", knowledgeSources = emptyList()))
        whenever(collections.getCollection("p1")).thenReturn(ResourceCollection(id = "p1", name = "Collection"))

        val container = resolver.resolve("p1", IndexingContainerType.PROJECT)

        assertEquals("Project", container?.name)
        assertEquals(IndexingContainerType.PROJECT, container?.type)
    }

    @Test
    fun `a collection id is looked up among collections only`() {
        whenever(projects.getProject("c1")).thenReturn(Project(id = "c1", name = "Project", knowledgeSources = emptyList()))
        whenever(collections.getCollection("c1")).thenReturn(ResourceCollection(id = "c1", name = "Collection"))

        val container = resolver.resolve("c1", IndexingContainerType.RESOURCE_COLLECTION)

        assertEquals("Collection", container?.name)
        assertEquals(IndexingContainerType.RESOURCE_COLLECTION, container?.type)
    }

    @Test
    fun `a container that no longer exists resolves to nothing`() {
        assertNull(resolver.resolve("gone", IndexingContainerType.PROJECT))
        assertNull(resolver.resolve("gone", IndexingContainerType.RESOURCE_COLLECTION))
        assertNull(resolver.resolveOrNull("gone", IndexingContainerType.PROJECT, "indexing"))
    }

    @Test
    fun `resolving lets a repository failure through`() {
        whenever(projects.getProject("p1")).doThrow(IllegalStateException("db down"))

        assertFailsWith<IllegalStateException> { resolver.resolve("p1", IndexingContainerType.PROJECT) }
    }

    @Test
    fun `resolving or null turns a repository failure into null`() {
        whenever(projects.getProject("p1")).doThrow(IllegalStateException("db down"))

        assertNull(resolver.resolveOrNull("p1", IndexingContainerType.PROJECT, "indexing"))
    }

    @Test
    fun `resolving or null still returns an existing container`() {
        whenever(collections.getCollection("c1")).thenReturn(ResourceCollection(id = "c1", name = "Collection"))

        assertEquals("Collection", resolver.resolveOrNull("c1", IndexingContainerType.RESOURCE_COLLECTION, "indexing")?.name)
    }
}
