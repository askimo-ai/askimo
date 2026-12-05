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

/** Covers the contextual-prefix helpers used for embedding (not storage/citation) — see `rag.md` Section 2. */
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
