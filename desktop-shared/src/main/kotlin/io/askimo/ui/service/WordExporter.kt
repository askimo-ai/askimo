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
import org.apache.poi.common.usermodel.PictureType
import org.apache.poi.util.Units
import org.apache.poi.wp.usermodel.HeaderFooterType
import org.apache.poi.xwpf.usermodel.ParagraphAlignment
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFStyle
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBorder
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STShd
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblWidth
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import javax.imageio.ImageIO
import kotlin.math.min

/**
 * Generic markdown-to-Word (.docx) renderer using Apache POI.
 *
 * Mirrors [PdfExporter]: headings (H1–H6), horizontal rules, bullet and numbered lists,
 * code fences (with mermaid diagrams rendered to PNG when the Mermaid CLI is available),
 * blockquotes, GFM tables, LaTeX symbols and inline **bold** / *italic* / `code`.
 */
internal object WordExporter {

    private val log = logger<WordExporter>()

    private const val BODY_FONT = "Calibri"
    private const val CODE_FONT = "Courier New"
    private const val BODY_SIZE = 11
    private const val TABLE_SIZE = 10
    private const val CODE_SIZE = 9
    private const val MAX_IMAGE_WIDTH_PT = 451.0
    private const val CODE_BACKGROUND = "F5F6F8"
    private const val CODE_BORDER = "C8CAD2"
    private const val PARAGRAPH_SPACING = 120
    private const val LIST_SPACING = 40

    private data class HeadingSpec(
        val sizePt: Int,
        val color: String,
        val spacingBefore: Long,
        val spacingAfter: Long,
        val isItalic: Boolean = false,
        val bottomBorder: String? = null,
    )

    private val headingSpecs = listOf(
        HeadingSpec(20, "1E5AB4", 240, 80, bottomBorder = "4682C8"),
        HeadingSpec(15, "323232", 240, 80, bottomBorder = "C8C8C8"),
        HeadingSpec(12, "505050", 160, 40),
        HeadingSpec(11, "5A5A5A", 120, 40),
        HeadingSpec(10, "646464", 80, 20),
        HeadingSpec(10, "6E6E6E", 80, 20, isItalic = true),
    )

    private data class RunStyle(
        val sizePt: Int? = BODY_SIZE,
        val isBold: Boolean = false,
        val isItalic: Boolean = false,
        val isCode: Boolean = false,
        val color: String? = null,
    )

    suspend fun export(markdown: String, copyright: String, targetFile: File) {
        targetFile.parentFile?.mkdirs()

        val bos = ByteArrayOutputStream(65536)
        XWPFDocument().use { doc ->
            defineHeadingStyles(doc)
            addFooter(doc, copyright)
            setPageLayout(doc)
            renderMarkdown(doc, markdown)
            doc.write(bos)
        }

        withContext(Dispatchers.IO) {
            FileOutputStream(targetFile).use { bos.writeTo(it) }
        }
        log.debug("Word document written: {} bytes -> {}", bos.size(), targetFile.absolutePath)
    }

    private suspend fun renderMarkdown(doc: XWPFDocument, markdown: String) {
        val mermaidService by lazy { MermaidSvgService() }

        MarkdownBlockParser.parse(markdown).forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> addHeading(doc, block)
                MarkdownBlock.Rule -> doc.createParagraph().also { setBorder(it, top = false, bottom = true, color = "B4B4B4") }
                is MarkdownBlock.Bullet -> addListItem(doc, "\u2022", block.text, block.level)
                is MarkdownBlock.Numbered -> addListItem(doc, "${block.number}.", block.text, block.level)
                is MarkdownBlock.Quote -> addQuote(doc, block.text)
                is MarkdownBlock.Code -> addCode(doc, block, mermaidService)
                is MarkdownBlock.Table -> addTable(doc, block)
                MarkdownBlock.Blank -> Unit
                is MarkdownBlock.Paragraph -> addParagraph(doc, block.text)
            }
        }
    }

    private fun addParagraph(doc: XWPFDocument, text: String) {
        val p = doc.createParagraph()
        p.spacingAfter = PARAGRAPH_SPACING
        appendSpans(p, MarkdownInlineParser.parse(text), RunStyle())
    }

    private fun addHeading(doc: XWPFDocument, heading: MarkdownBlock.Heading) {
        val p = doc.createParagraph()
        p.style = "Heading${heading.level}"
        appendSpans(p, MarkdownInlineParser.parse(heading.text), RunStyle(sizePt = null))
    }

    private fun addListItem(doc: XWPFDocument, marker: String, text: String, level: Int) {
        val p = doc.createParagraph()
        p.indentationLeft = 360 + level * 360
        p.indentationHanging = 280
        p.spacingAfter = LIST_SPACING
        addRun(p, "$marker\t", RunStyle())
        appendSpans(p, MarkdownInlineParser.parse(text), RunStyle())
    }

    private fun addQuote(doc: XWPFDocument, text: String) {
        val p = doc.createParagraph()
        p.indentationLeft = 360
        p.spacingAfter = PARAGRAPH_SPACING
        val ppr = p.ctp.pPr ?: p.ctp.addNewPPr()
        (ppr.pBdr ?: ppr.addNewPBdr()).addNewLeft().apply {
            `val` = STBorder.SINGLE
            sz = BigInteger.valueOf(18)
            space = BigInteger.valueOf(8)
            color = "B4B4B4"
        }
        appendSpans(p, MarkdownInlineParser.parse(text), RunStyle(color = "555555"))
    }

    private fun addTable(doc: XWPFDocument, block: MarkdownBlock.Table) {
        val colCount = block.header.size.coerceAtLeast(1)
        val table = doc.createTable(1 + block.rows.size, colCount)
        val tblPr = table.ctTbl.tblPr
        (tblPr.tblW ?: tblPr.addNewTblW()).apply {
            type = STTblWidth.PCT
            w = BigInteger.valueOf(5000) // fiftieths of a percent -> 100%
        }
        table.setCellMargins(60, 100, 60, 100)
        val line = XWPFTable.XWPFBorderType.SINGLE
        table.setTopBorder(line, 4, 0, "B4B4B4")
        table.setBottomBorder(line, 4, 0, "B4B4B4")
        table.setLeftBorder(line, 4, 0, "B4B4B4")
        table.setRightBorder(line, 4, 0, "B4B4B4")
        table.setInsideHBorder(line, 4, 0, "C8C8C8")
        table.setInsideVBorder(line, 4, 0, "C8C8C8")

        fun fill(rowIndex: Int, cells: List<String>, header: Boolean) {
            val row = table.getRow(rowIndex)
            for (col in 0 until colCount) {
                val cell = row.getCell(col)
                if (header) cell.color = "E6EBF5"
                appendSpans(
                    cell.paragraphs.first(),
                    MarkdownInlineParser.parse(cells.getOrElse(col) { "" }),
                    RunStyle(sizePt = TABLE_SIZE, isBold = header),
                )
            }
        }
        fill(0, block.header, header = true)
        block.rows.forEachIndexed { index, row -> fill(index + 1, row, header = false) }

        // Keeps consecutive tables from being merged by Word
        doc.createParagraph().spacingAfter = 60
    }

    private suspend fun addCode(doc: XWPFDocument, code: MarkdownBlock.Code, mermaidService: MermaidSvgService) {
        if (code.language.lowercase() == "mermaid") {
            val png = MermaidPngRenderer.render(mermaidService, code.content)
            if (png != null && addPicture(doc, png)) return
        }
        addCodeBlock(doc, code.content)
    }

    private fun addPicture(doc: XWPFDocument, png: ByteArray): Boolean {
        val image: BufferedImage = runCatching { ImageIO.read(ByteArrayInputStream(png)) }.getOrNull() ?: return false
        val scale = min(1.0, MAX_IMAGE_WIDTH_PT / image.width)
        val p = doc.createParagraph()
        p.alignment = ParagraphAlignment.CENTER
        p.createRun().addPicture(
            ByteArrayInputStream(png),
            PictureType.PNG,
            "mermaid.png",
            Units.toEMU(image.width * scale),
            Units.toEMU(image.height * scale),
        )
        log.debug("Embedded mermaid diagram as PNG ({} bytes)", png.size)
        return true
    }

    /** Adjacent paragraphs with identical borders are drawn by Word as one framed block. */
    private fun addCodeBlock(doc: XWPFDocument, content: String) {
        content.lines().forEach { line ->
            val p = doc.createParagraph()
            p.spacingAfter = 0
            p.indentationLeft = 120
            p.indentationRight = 120
            val ppr = p.ctp.pPr ?: p.ctp.addNewPPr()
            ppr.addNewShd().apply {
                `val` = STShd.CLEAR
                color = "auto"
                fill = CODE_BACKGROUND
            }
            setBorder(p, top = true, bottom = true, color = CODE_BORDER, includeSides = true)
            val run = p.createRun()
            run.setText(line.ifEmpty { " " })
            run.fontFamily = CODE_FONT
            run.fontSize = CODE_SIZE
        }
        doc.createParagraph().spacingAfter = 0
    }

    private fun setBorder(p: XWPFParagraph, top: Boolean, bottom: Boolean, color: String, includeSides: Boolean = false) {
        val ppr: CTPPr = p.ctp.pPr ?: p.ctp.addNewPPr()
        val borders = ppr.pBdr ?: ppr.addNewPBdr()

        fun CTBorder.style() {
            `val` = STBorder.SINGLE
            sz = BigInteger.valueOf(4)
            space = BigInteger.valueOf(1)
            this.color = color
        }
        if (top) borders.addNewTop().style()
        if (bottom) borders.addNewBottom().style()
        if (includeSides) {
            borders.addNewLeft().style()
            borders.addNewRight().style()
        }
    }

    private fun appendSpans(p: XWPFParagraph, spans: List<InlineSpan>, style: RunStyle) {
        spans.forEach { span ->
            when (span) {
                is InlineSpan.Text -> addRun(p, span.text, style)
                is InlineSpan.Bold -> appendSpans(p, span.children, style.copy(isBold = true))
                is InlineSpan.Italic -> appendSpans(p, span.children, style.copy(isItalic = true))
                is InlineSpan.Code -> addRun(p, span.text, style.copy(isCode = true))
            }
        }
    }

    private fun addRun(p: XWPFParagraph, text: String, style: RunStyle) {
        val run = p.createRun()
        run.setText(text)
        run.fontFamily = if (style.isCode) CODE_FONT else BODY_FONT
        style.sizePt?.let { run.fontSize = if (style.isCode) min(it, CODE_SIZE + 1) else it }
        if (style.isBold) run.isBold = true
        if (style.isItalic) run.isItalic = true
        style.color?.let { run.color = it }
        if (style.isCode) {
            val rpr = run.ctr.rPr ?: run.ctr.addNewRPr()
            rpr.addNewShd().apply {
                `val` = STShd.CLEAR
                color = "auto"
                fill = "EEEEEE"
            }
        }
    }

    private fun defineHeadingStyles(doc: XWPFDocument) {
        val styles = doc.createStyles()
        headingSpecs.forEachIndexed { index, spec ->
            val level = index + 1
            val ctStyle = CTStyle.Factory.newInstance()
            ctStyle.styleId = "Heading$level"
            ctStyle.type = STStyleType.PARAGRAPH
            ctStyle.addNewName().`val` = "heading $level"
            ctStyle.addNewQFormat()
            ctStyle.addNewPPr().apply {
                addNewKeepNext()
                addNewSpacing().apply {
                    before = BigInteger.valueOf(spec.spacingBefore)
                    after = BigInteger.valueOf(spec.spacingAfter)
                }
                addNewOutlineLvl().`val` = BigInteger.valueOf(index.toLong())
                spec.bottomBorder?.let { color ->
                    addNewPBdr().addNewBottom().apply {
                        `val` = STBorder.SINGLE
                        sz = BigInteger.valueOf(6)
                        space = BigInteger.valueOf(1)
                        this.color = color
                    }
                }
            }
            ctStyle.addNewRPr().apply {
                addNewRFonts().ascii = BODY_FONT
                if (spec.isItalic) addNewI() else addNewB()
                addNewSz().`val` = BigInteger.valueOf(spec.sizePt * 2L)
                addNewColor().`val` = spec.color
            }
            styles.addStyle(XWPFStyle(ctStyle))
        }
    }

    private fun setPageLayout(doc: XWPFDocument) {
        val body = doc.document.body
        val sect = if (body.isSetSectPr) body.sectPr else body.addNewSectPr()
        sect.addNewPgSz().apply {
            w = BigInteger.valueOf(11906)
            h = BigInteger.valueOf(16838)
        }
        sect.addNewPgMar().apply {
            top = BigInteger.valueOf(1440)
            bottom = BigInteger.valueOf(1440)
            left = BigInteger.valueOf(1440)
            right = BigInteger.valueOf(1440)
            header = BigInteger.valueOf(708)
            footer = BigInteger.valueOf(708)
        }
    }

    /** Page footer on every page: copyright on the left-centre and the page number field. */
    private fun addFooter(doc: XWPFDocument, copyright: String) {
        val footer = doc.createFooter(HeaderFooterType.DEFAULT)
        val p = footer.createParagraph()
        p.alignment = ParagraphAlignment.CENTER
        setBorder(p, top = true, bottom = false, color = "C8C8C8")

        fun footerRun(text: String) = p.createRun().also { run ->
            run.setText(text)
            run.fontSize = 8
            run.isItalic = true
            run.color = "828282"
        }
        footerRun("$copyright  ·  Page ")
        val field = p.ctp.addNewFldSimple()
        field.instr = "PAGE"
        field.addNewR().addNewT().stringValue = "1"
    }
}
