/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.service

import kotlinx.coroutines.runBlocking
import org.openpdf.text.pdf.PdfReader
import org.openpdf.text.pdf.parser.PdfTextExtractor
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfExporterTest {
    @Test
    fun `renders latex symbols in inline math and preserves code spans`() = runBlocking {
        val targetFile = File.createTempFile("pdf-exporter-test", ".pdf")
        try {
            PdfExporter.export(
                """Arrows: $\rightarrow$, $\leftarrow$, $\Rightarrow$; Greek: $\alpha$; compare: $\neq$. `\rightarrow`""",
                "Copyright",
                targetFile,
            )

            val reader = PdfReader(targetFile.readBytes())
            try {
                val text = PdfTextExtractor(reader).getTextFromPage(1)
                assertContains(text, "→")
                assertContains(text, "←")
                assertContains(text, "⇒")
                assertContains(text, "α")
                assertContains(text, "≠")
                assertTrue(text.contains("rightarrow"))
                assertFalse(text.contains("$\\rightarrow$"))
            } finally {
                reader.close()
            }
        } finally {
            targetFile.delete()
        }
    }
}
