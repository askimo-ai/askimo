/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import io.askimo.core.logging.currentFileLogger
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.util.Locale

private val log = currentFileLogger()

private val IMAGE_WITH_TRANSFORM = Regex("""<(?:[\w.-]+:)?image\b[^>]*\stransform\s*=""")
private val FOREIGN_OBJECT = Regex("""<(?:[\w.-]+:)?foreignObject\b""", RegexOption.IGNORE_CASE)
private val CSS_LENGTH = Regex("""^(-?\d*\.?\d+)\s*(px|pt|em|rem|%)?$""", RegexOption.IGNORE_CASE)
private val WHITESPACE = Regex("""\s+""")
private val VIEW_BOX_SEPARATOR = Regex("""[\s,]+""")
private val ROOT_SVG_TAG = Regex("""<(?:[\w.-]+:)?svg\b[^>]*>""")
private val FONT_FAMILY_LIST = Regex("""font-family[^;>}]*?\s,|font-family[^;>}]*?,\s""", RegexOption.IGNORE_CASE)
private val CSS_FONT_FAMILY = Regex("""(font-family\s*:\s*)((?:[^;}"']|"[^"]*"|'[^']*')*)""", RegexOption.IGNORE_CASE)
private val FONT_FAMILY_SEPARATOR = Regex("""\s*,\s*""")

private val UNSUPPORTED_FOREIGN_CONTENT = setOf(
    "img", "svg", "canvas", "video", "audio", "iframe", "object", "embed", "table", "input", "textarea", "select",
    "button", "math",
)
private val BLOCK_TAGS = setOf(
    "div", "p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "ul", "ol", "section", "header", "footer", "blockquote",
    "pre",
)

private const val DEFAULT_FONT_SIZE = 16f
private const val NORMAL_LINE_HEIGHT = 1.2f

// Typical sans-serif (Arial/Helvetica) metrics, used to place the baseline inside a CSS line box.
private const val FONT_ASCENT = 0.905f
private const val FONT_DESCENT = 0.212f

/**
 * Rewrites SVG constructs that JSVG renders incorrectly or not at all into equivalent ones it supports.
 * Returns the input unchanged when nothing needs rewriting.
 */
internal fun preprocessSvgForJsvg(svg: ByteArray): ByteArray {
    val text = String(svg, Charsets.UTF_8)
    val hasImageTransforms = IMAGE_WITH_TRANSFORM.containsMatchIn(text)
    val hasForeignObjects = FOREIGN_OBJECT.containsMatchIn(text)
    val isViewportViewBoxNeeded = ROOT_SVG_TAG.find(text)?.let { match ->
        val rootTag = match.value
        viewportViewBox(
            viewBox = xmlAttribute(rootTag, "viewBox"),
            width = xmlAttribute(rootTag, "width"),
            height = xmlAttribute(rootTag, "height"),
            preserveAspectRatio = xmlAttribute(rootTag, "preserveAspectRatio"),
        )
    } != null
    val hasFontFamilyLists = FONT_FAMILY_LIST.containsMatchIn(text)
    val isRewriteNeeded = hasImageTransforms || hasForeignObjects || isViewportViewBoxNeeded || hasFontFamilyLists
    // Custom entities would not survive re-serialization, so leave such documents untouched.
    if (!isRewriteNeeded || "<!ENTITY" in text) return svg

    return try {
        val document = Jsoup.parse(ByteArrayInputStream(svg), null, "", Parser.xmlParser())
        val hasViewBoxChanged = isViewportViewBoxNeeded && expandRootViewBoxToViewport(document)
        val areImagesIsolated = hasImageTransforms && isolateImageTransforms(document)
        val hasTextChanged = hasForeignObjects && convertForeignObjectText(document)
        // Runs last so font lists copied from foreignObject CSS are normalized too.
        val hasNormalizedFonts = normalizeFontFamilyLists(document)
        if (!hasViewBoxChanged && !areImagesIsolated && !hasTextChanged && !hasNormalizedFonts) return svg

        document.charset(Charsets.UTF_8)
        document.outerHtml().toByteArray(Charsets.UTF_8)
    } catch (e: Exception) {
        log.debug("SVG preprocessing for JSVG failed; using the original SVG", e)
        svg
    }
}

/**
 * JSVG 2.2 splits `font-family` lists on commas without trimming, so in `Inter, Arial` it looks up " Arial", matches
 * nothing and falls back to a serif font. Remove the whitespace around the commas in attributes, inline styles and
 * `<style>` sheets.
 */
private fun normalizeFontFamilyLists(document: Document): Boolean {
    fun normalizeCss(css: String) = css.replace(CSS_FONT_FAMILY) { match ->
        match.groupValues[1] + match.groupValues[2].trim().replace(FONT_FAMILY_SEPARATOR, ",")
    }

    var hasChanged = false
    fun update(original: String, normalized: String, apply: (String) -> Unit) {
        if (normalized != original) {
            apply(normalized)
            hasChanged = true
        }
    }

    document.allElements.forEach { element ->
        if (element.hasAttr("font-family")) {
            val family = element.attr("font-family")
            update(family, family.trim().replace(FONT_FAMILY_SEPARATOR, ",")) { element.attr("font-family", it) }
        }
        if (element.hasAttr("style")) {
            val style = element.attr("style")
            update(style, normalizeCss(style)) { element.attr("style", it) }
        }
        if (localName(element) == "style") {
            element.textNodes().forEach { node -> update(node.wholeText, normalizeCss(node.wholeText), node::text) }
            element.dataNodes().forEach { node ->
                update(node.wholeData, normalizeCss(node.wholeData)) { node.setWholeData(it) }
            }
        }
    }
    return hasChanged
}

/**
 * Browsers clip the outermost `<svg>` to its viewport (`width` x `height`), but JSVG 2.2 clips to the `viewBox`.
 * When their aspect ratios differ, content the browser shows around the viewBox (e.g. the bottom border of the
 * Trendshift badge) gets cut off, so widen the viewBox to the region a `meet` alignment actually displays.
 */
private fun expandRootViewBoxToViewport(document: Document): Boolean {
    val root = document.children().firstOrNull { localName(it) == "svg" } ?: return false
    val viewBox = viewportViewBox(
        viewBox = root.attr("viewBox"),
        width = root.attr("width"),
        height = root.attr("height"),
        preserveAspectRatio = root.attr("preserveAspectRatio"),
    ) ?: return false
    root.attr("viewBox", viewBox)
    return true
}

/** Returns the viewBox covering the whole viewport, or null when the original viewBox already does. */
private fun viewportViewBox(viewBox: String?, width: String?, height: String?, preserveAspectRatio: String?): String? {
    val box = viewBox?.run { trim().split(VIEW_BOX_SEPARATOR).mapNotNull { it.toFloatOrNull() } } ?: return null
    if (box.size != 4 || box[2] <= 0f || box[3] <= 0f) return null
    val viewportWidth = width?.let(::parseSvgNumber)?.takeIf { it > 0f } ?: return null
    val viewportHeight = height?.let(::parseSvgNumber)?.takeIf { it > 0f } ?: return null

    val aspect = preserveAspectRatio?.run { trim().split(WHITESPACE).filter { it.isNotEmpty() } }.orEmpty()
    val align = aspect.firstOrNull { it != "defer" } ?: "xMidYMid"
    if (align == "none" || aspect.lastOrNull() == "slice" || align.length != 8) return null

    val scale = minOf(viewportWidth / box[2], viewportHeight / box[3])
    val visibleWidth = viewportWidth / scale
    val visibleHeight = viewportHeight / scale
    if (visibleWidth - box[2] < 0.01f && visibleHeight - box[3] < 0.01f) return null

    fun offset(alignment: String, extra: Float) = when (alignment) {
        "Min" -> 0f
        "Max" -> extra
        else -> extra / 2f
    }
    val x = box[0] - offset(align.substring(1, 4), visibleWidth - box[2])
    val y = box[1] - offset(align.substring(5, 8), visibleHeight - box[3])
    return listOf(x, y, visibleWidth, visibleHeight).joinToString(" ", transform = ::formatSvgNumber)
}

private fun xmlAttribute(tag: String, name: String): String? = Regex("""\s$name\s*=\s*(["'])(.*?)\1""").find(tag)?.run { groupValues[2] }

/**
 * JSVG 2.2 applies an `<image>`'s `transform` to the parent's shared render context, so the transform leaks into
 * later filtered siblings (e.g. star-history charts render their axes and trend line in the wrong place).
 * Moving the transform onto a wrapping `<g>` is equivalent SVG and keeps it scoped to the image.
 */
private fun isolateImageTransforms(document: Document): Boolean {
    val images = document.allElements.filter { localName(it) == "image" && it.hasAttr("transform") }
    images.forEach { image ->
        val group = Element(svgTagName(image, "g")).attr("transform", image.attr("transform"))
        image.removeAttr("transform")
        image.replaceWith(group)
        group.appendChild(image)
    }
    return images.isNotEmpty()
}

/**
 * JSVG (like other non-browser renderers) ignores `<foreignObject>`. Badges such as Trendshift put their labels in
 * a `foreignObject` holding plain HTML text, so convert simple text-only content into an equivalent SVG `<text>`.
 * Content inside a `<switch>` is skipped because the author already provides an SVG fallback there.
 */
private fun convertForeignObjectText(document: Document): Boolean {
    var hasChanged = false
    val foreignObjects = document.allElements.filter { localName(it) == "foreignobject" }
    for (foreignObject in foreignObjects) {
        val isConvertible = foreignObject.parents().none { localName(it) == "switch" } &&
            foreignObject.allElements.drop(1).none { localName(it) in UNSUPPORTED_FOREIGN_CONTENT }
        val lines = if (isConvertible) foreignObjectTextLines(foreignObject) else emptyList()
        if (lines.isNotEmpty()) {
            foreignObject.replaceWith(createSvgText(foreignObject, lines))
            hasChanged = true
        }
    }
    return hasChanged
}

private fun foreignObjectTextLines(foreignObject: Element): List<String> {
    val lines = mutableListOf(StringBuilder())

    fun breakLine() {
        if (lines.last().isNotBlank()) lines += StringBuilder()
    }

    fun visit(node: Node) {
        when (node) {
            is TextNode -> lines.last().append(node.wholeText)

            is Element -> when (localName(node)) {
                "br" -> lines += StringBuilder()

                in BLOCK_TAGS -> {
                    breakLine()
                    node.childNodes().forEach(::visit)
                    breakLine()
                }

                else -> node.childNodes().forEach(::visit)
            }
        }
    }

    foreignObject.childNodes().forEach(::visit)
    return lines.map { it.toString().replace(WHITESPACE, " ").trim() }.filter { it.isNotEmpty() }
}

private fun createSvgText(foreignObject: Element, lines: List<String>): Element {
    val style = foreignObjectStyle(foreignObject)
    val fontSize = parseCssLength(style["font-size"], DEFAULT_FONT_SIZE) ?: DEFAULT_FONT_SIZE
    val lineHeight = parseLineHeight(style["line-height"], fontSize)
    val x = parseSvgNumber(foreignObject.attr("x")) ?: 0f
    val y = parseSvgNumber(foreignObject.attr("y")) ?: 0f
    val width = parseSvgNumber(foreignObject.attr("width"))
    val align = style["text-align"]?.lowercase(Locale.ROOT)
    val (anchor, anchorX) = when {
        width != null && align == "center" -> "middle" to x + width / 2f
        width != null && (align == "right" || align == "end") -> "end" to x + width
        else -> "start" to x
    }

    val text = Element(svgTagName(foreignObject, "text"))
        .attr("x", formatSvgNumber(anchorX))
        .attr("font-size", formatSvgNumber(fontSize))
        .attr("fill", style["color"] ?: "#000")
        .attr("text-anchor", anchor)
    style["font-family"]?.let { text.attr("font-family", it) }
    style["font-weight"]?.let { text.attr("font-weight", it) }
    style["font-style"]?.let { text.attr("font-style", it) }
    style["letter-spacing"]
        ?.takeUnless { it.equals("normal", ignoreCase = true) || parseCssLength(it, fontSize) == 0f }
        ?.let { text.attr("letter-spacing", it) }
    listOf("transform", "opacity").forEach { name ->
        foreignObject.attr(name).takeIf { it.isNotBlank() }?.let { text.attr(name, it) }
    }

    lines.forEachIndexed { index, line ->
        // CSS centres the glyphs vertically inside each line box.
        val baseline = y + index * lineHeight +
            (lineHeight - fontSize * (FONT_ASCENT + FONT_DESCENT)) / 2f + fontSize * FONT_ASCENT
        if (lines.size == 1) {
            text.attr("y", formatSvgNumber(baseline)).appendText(line)
        } else {
            text.appendElement(svgTagName(foreignObject, "tspan"))
                .attr("x", formatSvgNumber(anchorX))
                .attr("y", formatSvgNumber(baseline))
                .appendText(line)
        }
    }
    return text
}

/** Merges the `foreignObject` style with the styles of single wrapper elements such as `<div><span>…</span></div>`. */
private fun foreignObjectStyle(foreignObject: Element): Map<String, String> {
    val style = parseCssDeclarations(foreignObject.attr("style")).toMutableMap()
    var current = foreignObject
    while (current.children().size == 1 && current.textNodes().all { it.isBlank }) {
        current = current.child(0)
        style += parseCssDeclarations(current.attr("style"))
    }
    return style
}

private fun parseCssDeclarations(style: String): Map<String, String> = style.split(';').mapNotNull { declaration ->
    val name = declaration.substringBefore(':', "").trim().lowercase(Locale.ROOT)
    val value = declaration.substringAfter(':', "").trim().removeSuffix("!important").trim()
    if (name.isEmpty() || value.isEmpty()) null else name to value
}.toMap()

private fun parseCssLength(value: String?, emSize: Float): Float? {
    val match = CSS_LENGTH.matchEntire(value?.trim() ?: return null) ?: return null
    val number = match.groupValues[1].toFloat()
    return when (match.groupValues[2].lowercase(Locale.ROOT)) {
        "", "px" -> number
        "pt" -> number * 4f / 3f
        "em" -> number * emSize
        "rem" -> number * DEFAULT_FONT_SIZE
        "%" -> number / 100f * emSize
        else -> null
    }
}

private fun parseLineHeight(value: String?, fontSize: Float): Float {
    val lineHeight = value?.run { trim().lowercase(Locale.ROOT) }
    if (lineHeight.isNullOrEmpty() || lineHeight == "normal") return fontSize * NORMAL_LINE_HEIGHT
    lineHeight.toFloatOrNull()?.let { return it * fontSize }
    return parseCssLength(lineHeight, fontSize) ?: (fontSize * NORMAL_LINE_HEIGHT)
}

private fun parseSvgNumber(value: String): Float? = value.trim().removeSuffix("px").toFloatOrNull()

private fun formatSvgNumber(value: Float): String = String.format(Locale.ROOT, "%.3f", value).trimEnd('0').trimEnd('.')

private fun localName(element: Element): String = element.tagName().substringAfterLast(':').lowercase(Locale.ROOT)

/** Keeps the namespace prefix (e.g. `svg:`) of [reference] for a new element. */
private fun svgTagName(reference: Element, name: String): String {
    val prefix = reference.tagName().substringBeforeLast(':', missingDelimiterValue = "")
    return if (prefix.isEmpty()) name else "$prefix:$name"
}
