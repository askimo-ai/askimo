/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.service

import io.askimo.ui.common.export.ExportFormat
import kotlinx.coroutines.runBlocking
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.openpdf.text.pdf.PdfReader
import org.openpdf.text.pdf.parser.PdfTextExtractor
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MarkdownExportServiceTest {
    private val markdown = "# Heading\n\nBody with **bold** and $\\rightarrow$.\n\n- item"

    private fun withTempFile(extension: String, block: (File) -> Unit) {
        val dir = createTempDirectory("markdown-export-test").toFile()
        try {
            block(File(dir, "nested/out.$extension"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `markdown format writes source text unchanged`() {
        withTempFile(ExportFormat.MARKDOWN.extension) { file ->
            runBlocking { MarkdownExportService.export(markdown, ExportFormat.MARKDOWN, file) }
            assertEquals(markdown, file.readText())
        }
    }

    @Test
    fun `pdf format writes a readable pdf`() {
        withTempFile(ExportFormat.PDF.extension) { file ->
            runBlocking { MarkdownExportService.export(markdown, ExportFormat.PDF, file) }
            val reader = PdfReader(file.readBytes())
            try {
                val text = PdfTextExtractor(reader).getTextFromPage(1)
                assertContains(text, "Heading")
                assertContains(text, "→")
            } finally {
                reader.close()
            }
        }
    }

    @Test
    fun `word format writes a readable docx`() {
        withTempFile(ExportFormat.WORD.extension) { file ->
            runBlocking { MarkdownExportService.export(markdown, ExportFormat.WORD, file) }
            XWPFDocument(file.inputStream()).use { doc ->
                val text = doc.paragraphs.joinToString("\n") { it.text }
                assertContains(text, "Heading")
                assertContains(text, "→")
                assertFalse(text.contains("**"))
            }
        }
    }

    @Test
    fun `json is not a document format`() {
        assertFalse(ExportFormat.JSON in ExportFormat.documentFormats)
        assertTrue(ExportFormat.JSON in ExportFormat.sessionFormats)
        assertEquals(listOf("pdf", "docx", "md"), ExportFormat.documentFormats.map { it.extension })

        withTempFile("json") { file ->
            assertFailsWith<IllegalArgumentException> {
                runBlocking { MarkdownExportService.export(markdown, ExportFormat.JSON, file) }
            }
        }
    }
}
