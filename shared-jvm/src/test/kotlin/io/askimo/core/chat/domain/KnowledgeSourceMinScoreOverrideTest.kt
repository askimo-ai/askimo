/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.domain

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Mirrors [KnowledgeSourcePriorityTest] — same back-compat/round-trip shape, for
 *  [KnowledgeSourceConfig.minScoreOverride] (`rag.md` Section 4). */
class KnowledgeSourceMinScoreOverrideTest {

    @Test
    fun `sources saved before minScoreOverride existed decode as null`() {
        val saved = KnowledgeSourceSerializer.serialize(
            listOf(
                LocalFoldersKnowledgeSourceConfig("/repo/src", shouldWatchForChanges = false),
                LocalFilesKnowledgeSourceConfig("/repo/spec.pdf"),
                UrlKnowledgeSourceConfig("https://example.com/docs"),
            ),
        )
        val withoutOverride = saved.replace(Regex(""","minScoreOverride":[^,}]+"""), "")
        assertFalse(withoutOverride.contains("minScoreOverride"))

        val sources = KnowledgeSourceSerializer.deserialize(withoutOverride)

        assertEquals(3, sources.size)
        assertTrue(sources.all { it.minScoreOverride == null })
    }

    @Test
    fun `legacy path array decodes with no override`() {
        val sources = KnowledgeSourceSerializer.deserialize("""["/repo/src", "/repo/docs"]""")

        assertTrue(sources.all { it.minScoreOverride == null })
    }

    @Test
    fun `minScoreOverride survives a save and load`() {
        val sources = listOf(
            LocalFoldersKnowledgeSourceConfig("/repo/src", minScoreOverride = 0.6),
            UrlKnowledgeSourceConfig("https://example.com/docs", minScoreOverride = 0.1),
            LocalFilesKnowledgeSourceConfig("/repo/spec.pdf"),
        )

        assertEquals(sources, KnowledgeSourceSerializer.deserialize(KnowledgeSourceSerializer.serialize(sources)))
    }

    @Test
    fun `withMinScoreOverride keeps the source type and its other fields`() {
        val folder = LocalFoldersKnowledgeSourceConfig("/repo/src", shouldWatchForChanges = false, config = mapOf("excludePatterns" to "build"))

        val updated = folder.withMinScoreOverride(0.75)

        assertEquals(folder.copy(minScoreOverride = 0.75), updated)
    }

    @Test
    fun `withMinScoreOverride can clear an override back to null`() {
        val folder = LocalFoldersKnowledgeSourceConfig("/repo/src", minScoreOverride = 0.75)

        val cleared = folder.withMinScoreOverride(null)

        assertNull(cleared.minScoreOverride)
    }
}
