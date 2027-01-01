/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import io.askimo.core.providers.ModelDTO
import io.askimo.core.providers.ModelProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ModelListSupportTest {
    private val first = ModelDTO(ModelProvider.OPENAI, "id-1", "Fast Chat")
    private val second = ModelDTO(ModelProvider.GEMINI, "id-2", "Vision")
    private val third = ModelDTO(ModelProvider.OPENAI, "id-3", "Long Chat")
    private val models = listOf(first, second, third)

    @Test
    fun `search matches names and IDs case insensitively and keeps source order`() {
        assertEquals(listOf(first, third), filterModelsByQuery(models, "CHAT"))
        assertEquals(listOf(second), filterModelsByQuery(models, "ID-2"))
        assertEquals(models, filterModelsByQuery(models, "  "))
        assertEquals(emptyList<ModelDTO>(), filterModelsByQuery(models, "absent"))
    }

    @Test
    fun `searching and unavailable defaults leave the list unpinned`() {
        assertNull(pinnedDefaultModel(models, "id-1", "Fast"))
        assertNull(pinnedDefaultModel(models, "missing", ""))
        assertNull(pinnedDefaultModel(models, "", ""))
    }

    @Test
    fun `pinning removes the only model of a provider and takes scroll priority even in preview`() {
        val pinned = pinnedDefaultModel(models, "id-2", " ")
        val groups = ModelListGroups(models, pinned)

        assertEquals(second, groups.pinned)
        assertEquals(mapOf(ModelProvider.OPENAI to listOf(first, third)), groups.byProvider)
        assertFalse(groups.hasHeaders)
        assertEquals(0, groups.scrollTarget(isActiveInstance = false, currentModel = ""))
        assertEquals(0, groups.scrollTarget(isActiveInstance = true, currentModel = "id-3"))
    }

    @Test
    fun `scroll indices follow provider grouping and include every visible header`() {
        val groups = ModelListGroups(models, pinned = null)

        assertEquals(1, groups.scrollTarget(true, "id-1"))
        assertEquals(2, groups.scrollTarget(true, "id-3"))
        assertEquals(4, groups.scrollTarget(true, "id-2"))
    }

    @Test
    fun `a single group has no header and only a visible active model triggers scrolling`() {
        val groups = ModelListGroups(listOf(first, third), pinned = null)

        assertEquals(1, groups.scrollTarget(true, "id-3"))
        assertNull(groups.scrollTarget(false, "id-3"))
        assertNull(groups.scrollTarget(true, "id-2"))
        assertNull(groups.scrollTarget(true, ""))
        assertNull(ModelListGroups(emptyList(), pinned = null).scrollTarget(true, "id-1"))
    }
}
