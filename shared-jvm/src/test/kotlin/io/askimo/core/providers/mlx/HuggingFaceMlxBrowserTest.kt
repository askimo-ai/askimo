/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.mlx

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HuggingFaceMlxBrowserTest {

    @Test
    fun `turns mlx-community repos into MLX entries`() {
        val body = """
            [
              {"id":"mlx-community/Qwen2.5-3B-Instruct-4bit","likes":3,"downloads":18370,
               "pipeline_tag":"text-generation","createdAt":"2024-09-18T22:11:29.000Z"},
              {"id":"someone-else/Qwen2.5-3B-Instruct-4bit","downloads":1}
            ]
        """.trimIndent()

        val entries = HuggingFaceMlxBrowser.parseEntries(body)

        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals("Qwen2.5-3B-Instruct-4bit", entry.fileName)
        assertEquals("mlx-community/Qwen2.5-3B-Instruct-4bit", entry.sourceRepoId)
        assertEquals(18370L, entry.downloads)
        assertEquals(3L, entry.likes)
        assertEquals("text-generation", entry.pipelineTag)
        assertTrue(entry.isMlx)
    }
}
