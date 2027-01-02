/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing

import io.askimo.core.context.AppContext
import io.askimo.core.context.ExecutionMode
import io.askimo.core.rag.indexing.splitter.ChunkSourceType
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Covers plain-text chunking and contextual prefixes used for embedding. */
@AskimoTestHome
class TextProcessorTest {

    private lateinit var textProcessor: TextProcessor

    @BeforeEach
    fun setup() {
        AppContext.reset()
        textProcessor = TextProcessor(AppContext.initialize(ExecutionMode.STATELESS_MODE))
    }

    @AfterEach
    fun tearDown() {
        AppContext.reset()
    }

    @Test
    fun `plain text preserves final newlines and skips blank content`() {
        assertEquals(emptyList(), textProcessor.chunkTextWithLineNumbers(" \n "))
        assertEquals(
            listOf(TextProcessor.ChunkWithLineNumbers("one\ntwo\n\n", 1, 3)),
            textProcessor.chunkTextWithLineNumbers("one\ntwo\n"),
        )
    }

    @Test
    fun `plain text splits long lines after emitting buffered lines`() {
        val long = "x".repeat(3001)
        assertEquals(
            listOf(
                TextProcessor.ChunkWithLineNumbers("before\n", 1, 1),
                TextProcessor.ChunkWithLineNumbers("x".repeat(3000), 2, 2),
                TextProcessor.ChunkWithLineNumbers("x\n", 2, 2),
                TextProcessor.ChunkWithLineNumbers("after\n", 3, 3),
            ),
            textProcessor.chunkTextWithLineNumbers("before\n$long\nafter"),
        )
    }

    @Test
    fun `plain text exactly at the chunk boundary is not split as a long line`() {
        val first = "x".repeat(2999)
        assertEquals(
            listOf(
                TextProcessor.ChunkWithLineNumbers("$first\n", 1, 1),
                TextProcessor.ChunkWithLineNumbers("\ny\n", 1, 2),
            ),
            textProcessor.chunkTextWithLineNumbers("$first\ny"),
        )
    }

    @Test
    fun `plain text overlap keeps whole trailing lines and existing line numbering`() {
        val first = "a".repeat(2950)
        val overlap = "b".repeat(30)
        val last = "c".repeat(40)
        assertEquals(
            listOf(
                TextProcessor.ChunkWithLineNumbers("$first\n$overlap\n", 1, 2),
                TextProcessor.ChunkWithLineNumbers("$overlap\n\n$last\n", 1, 3),
            ),
            textProcessor.chunkTextWithLineNumbers("$first\n$overlap\n$last"),
        )
    }

    @Test
    fun `markdown prefix includes section path when present`() {
        val prefix = textProcessor.buildEmbeddingPrefix("guide.md", ChunkSourceType.MARKDOWN, "Install > Prereqs")

        assertEquals("Doc: guide.md — Section: Install > Prereqs", prefix)
    }

    @Test
    fun `markdown prefix omits section label when section path is blank`() {
        val prefix = textProcessor.buildEmbeddingPrefix("guide.md", ChunkSourceType.MARKDOWN, null)

        assertEquals("Doc: guide.md", prefix)
    }

    @Test
    fun `code prefix uses File label and Function-Class section label`() {
        val prefix = textProcessor.buildEmbeddingPrefix("Repo.kt", ChunkSourceType.CODE, "UserRepository.save")

        assertEquals("File: Repo.kt — Function/Class: UserRepository.save", prefix)
    }

    @Test
    fun `plain prefix never includes a section label even when section path is provided`() {
        val prefix = textProcessor.buildEmbeddingPrefix("notes.txt", ChunkSourceType.PLAIN, "ignored")

        assertEquals("File: notes.txt", prefix)
    }

    @Test
    fun `buildEmbedInputText prepends prefix followed by a blank line`() {
        val result = textProcessor.buildEmbedInputText("the actual chunk body", "File: notes.txt")

        assertEquals("File: notes.txt\n\nthe actual chunk body", result)
    }
}
