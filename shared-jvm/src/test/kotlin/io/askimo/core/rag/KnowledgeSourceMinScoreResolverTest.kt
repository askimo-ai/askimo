/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.rag.content.Content
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFilesKnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Mirrors [KnowledgeSourcePriorityResolverTest] — same [SourcePathMatcher]-backed matching,
 *  applied to [KnowledgeSourceConfig.minScoreOverride] instead of priority. */
class KnowledgeSourceMinScoreResolverTest {

    @TempDir
    lateinit var root: Path

    private fun content(metadata: Map<String, Any>): Content = Content.from(TextSegment.from("chunk", Metadata.from(metadata)))

    private fun fileChunk(path: Path): Content = content(mapOf("file_path" to path.toAbsolutePath().toString().replace('\\', '/')))

    private fun resolver(vararg sources: KnowledgeSourceConfig, ignoreCase: Boolean = false) = KnowledgeSourceMinScoreResolver(ignoreCase) { sources.toList() }

    @Test
    fun `snapshot is null when no source configures an override`() {
        val folder = root.resolve("docs")
        val snapshot = resolver(LocalFoldersKnowledgeSourceConfig(folder.toString())).snapshot()

        assertNull(snapshot)
    }

    @Test
    fun `chunks from a folder get that folder's override`() {
        val code = root.resolve("code")
        val resolve = resolver(LocalFoldersKnowledgeSourceConfig(code.toString(), minScoreOverride = 0.6)).snapshot()!!

        assertEquals(0.6, resolve(fileChunk(code.resolve("src/Main.kt"))))
    }

    @Test
    fun `folder prefix only matches on a path boundary`() {
        val docs = root.resolve("docs")
        val resolve = resolver(LocalFoldersKnowledgeSourceConfig(docs.toString(), minScoreOverride = 0.8)).snapshot()!!

        assertNull(resolve(fileChunk(root.resolve("docs-old/readme.md"))))
    }

    @Test
    fun `nested folder wins over its parent`() {
        val project = root.resolve("project")
        val resolve = resolver(
            LocalFoldersKnowledgeSourceConfig(project.toString(), minScoreOverride = 0.6),
            LocalFoldersKnowledgeSourceConfig(project.resolve("generated").toString(), minScoreOverride = 0.9),
        ).snapshot()!!

        assertEquals(0.9, resolve(fileChunk(project.resolve("generated/Api.kt"))))
        assertEquals(0.6, resolve(fileChunk(project.resolve("src/Main.kt"))))
    }

    @Test
    fun `file sources match their exact path`() {
        val spec = root.resolve("spec.pdf")
        val resolve = resolver(LocalFilesKnowledgeSourceConfig(spec.toString(), minScoreOverride = 0.1)).snapshot()!!

        assertEquals(0.1, resolve(fileChunk(spec)))
        assertNull(resolve(fileChunk(root.resolve("other.pdf"))))
    }

    @Test
    fun `url sources match their exact url`() {
        val resolve = resolver(UrlKnowledgeSourceConfig("https://example.com/docs", minScoreOverride = 0.2)).snapshot()!!

        assertEquals(0.2, resolve(content(mapOf("source_type" to "url", "url" to "https://example.com/docs"))))
    }

    @Test
    fun `sources without an override fall back to null (caller applies the global default)`() {
        val code = root.resolve("code")
        val docs = root.resolve("docs")
        val resolve = resolver(
            LocalFoldersKnowledgeSourceConfig(code.toString(), minScoreOverride = 0.9),
            LocalFoldersKnowledgeSourceConfig(docs.toString()),
        ).snapshot()!!

        assertEquals(0.9, resolve(fileChunk(code.resolve("Main.kt"))))
        assertNull(resolve(fileChunk(docs.resolve("readme.md"))))
    }

    @Test
    fun `chunks without a known source resolve to null`() {
        val resolve = resolver(LocalFoldersKnowledgeSourceConfig(root.resolve("code").toString(), minScoreOverride = 0.5)).snapshot()!!

        assertNull(resolve(fileChunk(root.resolve("elsewhere/a.kt"))))
        assertNull(resolve(content(emptyMap())))
    }

    @Test
    fun `each snapshot reads the current sources`() {
        val code = root.resolve("code")
        var sources = listOf<KnowledgeSourceConfig>(LocalFoldersKnowledgeSourceConfig(code.toString()))
        val resolver = KnowledgeSourceMinScoreResolver { sources }
        val chunk = fileChunk(code.resolve("Main.kt"))

        assertNull(resolver.snapshot())
        sources = listOf(LocalFoldersKnowledgeSourceConfig(code.toString(), minScoreOverride = 0.7))
        assertEquals(0.7, resolver.snapshot()!!(chunk))
    }
}
