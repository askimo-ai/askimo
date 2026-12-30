/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.service

import io.askimo.core.logging.logger
import io.askimo.ui.service.markdown.InlineSpan
import io.askimo.ui.service.markdown.MarkdownBlock
import io.askimo.ui.service.markdown.MarkdownBlockParser
import io.askimo.ui.service.markdown.MarkdownInlineParser
import io.askimo.ui.service.markdown.MermaidPngRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.openpdf.text.Chunk
import org.openpdf.text.Document
import org.openpdf.text.Element
import org.openpdf.text.Font
import org.openpdf.text.Image
import org.openpdf.text.PageSize
import org.openpdf.text.Paragraph
import org.openpdf.text.Phrase
import org.openpdf.text.Rectangle
import org.openpdf.text.pdf.BaseFont
import org.openpdf.text.pdf.PdfPCell
import org.openpdf.text.pdf.PdfPTable
import org.openpdf.text.pdf.PdfPageEventHelper
import org.openpdf.text.pdf.PdfWriter
import org.openpdf.text.pdf.draw.LineSeparator
import java.awt.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Generic markdown-to-PDF renderer using OpenPDF with full Unicode support.
 *
 * Fonts are loaded from bundled NotoSans TTF resources (src/main/resources/fonts/)
 * using IDENTITY_H encoding so that any Unicode character — including emoji,
 * CJK, Arabic, etc. — renders correctly instead of appearing as "?".
 *
 * Handles: headings (H1–H6), horizontal rules, bullet lists, code fences,
 * blockquotes, GFM tables, blank lines, and inline **bold** / *italic* / `code`.
 */
internal object PdfExporter {

    private val log = logger<PdfExporter>()

    // ── Unicode-capable base fonts loaded from bundled TTF resources ──────────
    private val baseFontRegular: BaseFont by lazy { loadBaseFont("/fonts/NotoSans-Regular.ttf") }
    private val baseFontBold: BaseFont by lazy { loadBaseFont("/fonts/NotoSans-Bold.ttf") }
    private val baseFontItalic: BaseFont by lazy { loadBaseFont("/fonts/NotoSans-Italic.ttf") }

    // NotoEmoji covers emoji codepoints as a fallback
    private val baseFontEmoji: BaseFont by lazy { loadBaseFont("/fonts/NotoEmoji-Regular.ttf") }
    private val baseFontMath: BaseFont by lazy { loadBaseFont("/fonts/NotoSansMath-Regular.ttf") }

    private fun loadBaseFont(resourcePath: String): BaseFont {
        val bytes = PdfExporter::class.java.getResourceAsStream(resourcePath)?.readBytes()
            ?: error("Bundled font not found: $resourcePath")
        return BaseFont.createFont(resourcePath, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, bytes, null)
    }

    // ── Font helpers — create a new Font wrapping the shared BaseFont ─────────
    private fun fontNormal(size: Float = 11f, color: Color = Color.BLACK) = Font(baseFontRegular, size, Font.NORMAL, color)

    private fun fontBold(size: Float = 11f, color: Color = Color.BLACK) = Font(baseFontBold, size, Font.BOLD, color)

    private fun fontItalic(size: Float = 11f, color: Color = Color.BLACK) = Font(baseFontItalic, size, Font.ITALIC, color)

    private fun fontH1() = Font(baseFontBold, 20f, Font.BOLD, Color(30, 90, 180))
    private fun fontH2() = Font(baseFontBold, 15f, Font.BOLD, Color(50, 50, 50))
    private fun fontH3() = Font(baseFontBold, 12f, Font.BOLD, Color(80, 80, 80))
    private fun fontH4() = Font(baseFontBold, 11f, Font.BOLD, Color(90, 90, 90))
    private fun fontH5() = Font(baseFontBold, 10f, Font.BOLD, Color(100, 100, 100))
    private fun fontH6() = Font(baseFontItalic, 10f, Font.ITALIC, Color(110, 110, 110))
    private fun fontCode() = Font(baseFontRegular, 9f, Font.NORMAL, Color(60, 60, 60))
    private fun fontFooter() = Font(baseFontItalic, 8f, Font.ITALIC, Color(130, 130, 130))

    /**
     * Builds a [Chunk] for [text] using [base], with per-character fallback to
     * [baseFontEmoji] or [baseFontMath] for codepoints not covered by the base font.
     *
     * OpenPDF doesn't support per-character font fallback natively, so we split
     * the string into runs of "base-font chars" vs "fallback chars" and
     * emit alternating Chunks.
     */
    private fun chunksWithFallback(text: String, base: BaseFont, font: Font): List<Chunk> {
        if (text.isEmpty()) return emptyList()
        val chunks = mutableListOf<Chunk>()
        val buf = StringBuilder()
        var fallbackFont: BaseFont? = null

        fun flush() {
            if (buf.isEmpty()) return
            val f = fallbackFont?.let { Font(it, font.size, font.style, font.color) } ?: font
            chunks.add(Chunk(buf.toString(), f))
            buf.clear()
        }

        text.codePoints().forEach { cp ->
            val ch = String(Character.toChars(cp))
            val nextFallbackFont = when {
                base.charExists(cp) -> null
                baseFontEmoji.charExists(cp) -> baseFontEmoji
                baseFontMath.charExists(cp) -> baseFontMath
                else -> null
            }
            if (nextFallbackFont !== fallbackFont) {
                flush()
                fallbackFont = nextFallbackFont
            }
            buf.append(ch)
        }
        flush()
        return chunks
    }

    /**
     * Adds a copyright + page-number footer to every PDF page via OpenPDF's event system.
     */
    private class FooterPageEvent(
        private val copyright: String,
        private val ftr: Font,
    ) : PdfPageEventHelper() {
        override fun onEndPage(writer: PdfWriter, document: Document) {
            val cb = writer.directContent
            val left = document.left()
            val right = document.right()
            val bottom = document.bottom() - 18f
            val width = right - left

            cb.setLineWidth(0.5f)
            cb.setColorStroke(Color(200, 200, 200))
            cb.moveTo(left, bottom + 10f)
            cb.lineTo(right, bottom + 10f)
            cb.stroke()

            val copyrightTable = PdfPTable(2).apply {
                totalWidth = width
                isLockedWidth = true
            }
            copyrightTable.addCell(
                PdfPCell(Phrase(copyright, ftr)).apply {
                    border = Rectangle.NO_BORDER
                    setPaddingTop(2f)
                },
            )
            copyrightTable.addCell(
                PdfPCell(Phrase("Page ${writer.pageNumber}", ftr)).apply {
                    border = Rectangle.NO_BORDER
                    horizontalAlignment = Element.ALIGN_RIGHT
                    setPaddingTop(2f)
                },
            )
            copyrightTable.writeSelectedRows(0, -1, left, bottom + 8f, cb)
        }
    }

    suspend fun export(markdown: String, copyright: String, targetFile: File) {
        targetFile.parentFile?.mkdirs()

        val bos = ByteArrayOutputStream(65536)
        val document = Document(PageSize.A4, 72f, 72f, 72f, 90f)
        val writer = PdfWriter.getInstance(document, bos)
        writer.pageEvent = FooterPageEvent(copyright, fontFooter())
        document.open()

        renderMarkdownToDocument(document, markdown)

        document.close()

        val bytes = bos.toByteArray()
        if (bytes.isEmpty()) error("PDF rendering produced 0 bytes")
        withContext(Dispatchers.IO) {
            FileOutputStream(targetFile).use { it.write(bytes) }
        }
        log.debug("PDF written: {} bytes -> {}", bytes.size, targetFile.absolutePath)
    }

    /**
     * Light normalisation — only fixes characters that cause layout bugs in OpenPDF
     * (e.g. NON-BREAKING HYPHEN collapses adjacent spaces). Unicode characters that
     * are simply "unsupported by Helvetica" are no longer replaced — NotoSans handles them.
     */
    internal fun normalizePdfText(text: String): String = text
        .replace('\u2011', '-') // NON-BREAKING HYPHEN — causes space collapsing in OpenPDF
        .replace('\u00A0', ' ') // NO-BREAK SPACE → regular space
        .replace('\u202F', ' ') // NARROW NO-BREAK SPACE
        .replace("\u200B", "") // ZERO WIDTH SPACE
        .replace("\u200C", "") // ZERO WIDTH NON-JOINER
        .replace("\u200D", "") // ZERO WIDTH JOINER
        .replace("\uFEFF", "") // BYTE ORDER MARK

    private suspend fun renderMarkdownToDocument(doc: Document, markdown: String) {
        val mermaidService by lazy { MermaidSvgService() }

        MarkdownBlockParser.parse(normalizePdfText(markdown)).forEach { block ->
            when (block) {
                is MarkdownBlock.Code -> addCode(doc, block, mermaidService)

                is MarkdownBlock.Table -> addTable(doc, block)

                is MarkdownBlock.Heading -> addHeading(doc, block)

                MarkdownBlock.Rule -> {
                    doc.add(
                        Paragraph(" ").apply {
                            spacingBefore = 4f
                            spacingAfter = 4f
                        },
                    )
                    doc.add(LineSeparator(0.5f, 100f, Color(180, 180, 180), Element.ALIGN_CENTER, 0f))
                }

                is MarkdownBlock.Bullet -> addListItem(doc, "•", block.text, block.level)

                is MarkdownBlock.Numbered -> addListItem(doc, "${block.number}.", block.text, block.level)

                is MarkdownBlock.Quote -> doc.add(
                    Paragraph(buildInlinePhrase(block.text)).apply {
                        indentationLeft = 20f
                        spacingBefore = 2f
                        spacingAfter = 2f
                    },
                )

                MarkdownBlock.Blank -> doc.add(Paragraph(" ").apply { spacingAfter = 4f })

                is MarkdownBlock.Paragraph -> doc.add(Paragraph(buildInlinePhrase(block.text)).apply { spacingAfter = 2f })
            }
        }
    }

    private fun addHeading(doc: Document, heading: MarkdownBlock.Heading) {
        val font = when (heading.level) {
            1 -> fontH1()
            2 -> fontH2()
            3 -> fontH3()
            4 -> fontH4()
            5 -> fontH5()
            else -> fontH6()
        }
        val (before, after) = when (heading.level) {
            1 -> 8f to 4f
            2 -> 12f to 4f
            3 -> 8f to 2f
            4 -> 6f to 2f
            else -> 4f to 1f
        }
        val p = Paragraph().apply {
            this.font = font
            spacingBefore = before
            spacingAfter = after
        }
        buildInlinePhrase(heading.text, font).forEach { p.add(it as Element) }
        doc.add(p)
        when (heading.level) {
            1 -> doc.add(LineSeparator(1.5f, 100f, Color(70, 130, 200), Element.ALIGN_LEFT, -2f))
            2 -> doc.add(LineSeparator(0.5f, 100f, Color(200, 200, 200), Element.ALIGN_LEFT, -2f))
        }
    }

    private fun addListItem(doc: Document, marker: String, text: String, level: Int) {
        val phrase = buildInlinePhrase(text)
        phrase.add(0, Chunk("$marker  ", fontNormal()))
        doc.add(
            Paragraph(phrase).apply {
                indentationLeft = 16f + level * 14f
                firstLineIndent = -12f
                spacingAfter = 2f
            },
        )
    }

    private fun addTable(doc: Document, tableBlock: MarkdownBlock.Table) {
        val colCount = tableBlock.header.size.coerceAtLeast(1)
        val table = PdfPTable(colCount).apply {
            widthPercentage = 100f
            setSpacingBefore(8f)
            setSpacingAfter(8f)
        }
        tableBlock.header.forEach { cell ->
            table.addCell(
                PdfPCell(buildInlinePhrase(cell, fontBold())).apply {
                    backgroundColor = Color(230, 235, 245)
                    setPadding(5f)
                    borderColor = Color(180, 180, 180)
                },
            )
        }
        tableBlock.rows.forEach { row ->
            val cells = if (row.size < colCount) {
                row + List(colCount - row.size) { "" }
            } else {
                row.take(colCount)
            }
            cells.forEach { cell ->
                table.addCell(
                    PdfPCell(buildInlinePhrase(cell)).apply {
                        setPadding(4f)
                        borderColor = Color(200, 200, 200)
                    },
                )
            }
        }
        doc.add(table)
    }

    private suspend fun addCode(doc: Document, code: MarkdownBlock.Code, mermaidService: MermaidSvgService) {
        val pngBytes = if (code.language.lowercase() == "mermaid") {
            MermaidPngRenderer.render(mermaidService, code.content)
        } else {
            null
        }
        if (pngBytes == null) {
            addCodeBlock(doc, code.content)
            return
        }

        val img = Image.getInstance(pngBytes)
        // Scale to fit page width (A4 usable = 72*2 margins → ~451pt)
        val maxWidth = doc.pageSize.width - doc.leftMargin() - doc.rightMargin()
        if (img.width > maxWidth) {
            img.scaleToFit(maxWidth, doc.pageSize.height)
        }
        img.alignment = Element.ALIGN_CENTER
        img.spacingBefore = 8f
        img.spacingAfter = 8f
        doc.add(img)
        log.debug("Embedded mermaid diagram as PNG ({} bytes)", pngBytes.size)
    }

    /**
     * Renders [content] as a framed monospaced code block (tech-book style).
     *
     * All lines go into a single PdfPTable with isSplitRows=true so OpenPDF
     * splits between rows at page boundaries and redraws cell borders on both
     * sides of the break automatically — no blank pages, no missing borders.
     */
    private fun addCodeBlock(doc: Document, content: String) {
        val codeLines = content.lines()
        if (codeLines.isEmpty()) return

        val bg = Color(245, 246, 248)
        val border = Color(200, 202, 210)
        val bw = 0.75f

        // Zero-height cap cell — used for top and bottom border lines
        fun capCell(topBorder: Boolean) = PdfPCell(Phrase(" ", fontCode())).apply {
            backgroundColor = bg
            paddingLeft = 8f
            paddingRight = 8f
            paddingTop = 0f
            paddingBottom = 0f
            fixedHeight = 0f
            borderWidthLeft = bw
            borderWidthRight = bw
            borderWidthTop = if (topBorder) bw else 0f
            borderWidthBottom = if (!topBorder) bw else 0f
            borderColorLeft = border
            borderColorRight = border
            borderColorTop = border
            borderColorBottom = border
        }

        // Content cell — left/right borders only so rows appear seamlessly joined
        fun lineCell(codeLine: String) = PdfPCell(Paragraph(Chunk(codeLine.ifEmpty { " " }, fontCode()))).apply {
            backgroundColor = bg
            paddingLeft = 8f
            paddingRight = 8f
            paddingTop = 1.5f
            paddingBottom = 1.5f
            borderWidthLeft = bw
            borderWidthRight = bw
            borderWidthTop = 0f
            borderWidthBottom = 0f
            borderColorLeft = border
            borderColorRight = border
        }

        val wrapper = PdfPTable(1).apply {
            widthPercentage = 100f
            setSpacingBefore(6f)
            setSpacingAfter(6f)
            isSplitRows = true
            isSplitLate = false
        }
        wrapper.addCell(capCell(topBorder = true))
        codeLines.forEach { wrapper.addCell(lineCell(it)) }
        wrapper.addCell(capCell(topBorder = false))
        doc.add(wrapper)
    }

    /**
     * Parses inline markdown and returns a [Phrase] with typed, Unicode-aware font runs.
     * Each text segment is split into base-font / emoji / math chunks via [chunksWithFallback].
     */
    private fun buildInlinePhrase(text: String, baseFont: Font = fontNormal()): Phrase {
        val phrase = Phrase()
        appendSpans(phrase, MarkdownInlineParser.parse(text), baseFont, bold = false, italic = false)
        return phrase
    }

    private fun appendSpans(phrase: Phrase, spans: List<InlineSpan>, baseFont: Font, bold: Boolean, italic: Boolean) {
        val color = baseFont.color ?: Color.BLACK
        val font = when {
            bold -> fontBold(baseFont.size, color)
            italic -> fontItalic(baseFont.size, color)
            else -> baseFont
        }
        spans.forEach { span ->
            when (span) {
                is InlineSpan.Text -> chunksWithFallback(span.text, font.baseFont, font).forEach { phrase.add(it) }
                is InlineSpan.Bold -> appendSpans(phrase, span.children, baseFont, bold = true, italic = italic)
                is InlineSpan.Italic -> appendSpans(phrase, span.children, baseFont, bold = bold, italic = true)
                is InlineSpan.Code -> phrase.add(Chunk(span.text, fontCode()))
            }
        }
    }
}
