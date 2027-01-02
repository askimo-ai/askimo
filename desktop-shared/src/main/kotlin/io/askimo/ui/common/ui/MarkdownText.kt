/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import io.askimo.core.executable.RunnableLanguage
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.util.JsonUtils.json
import io.askimo.tools.chart.MermaidChartData
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.math.LatexMathSymbols
import io.askimo.ui.common.math.findMathRanges
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalCodeFontFamily
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.util.FileDialogUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.parser.Parser
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLDecoder
import java.nio.file.Path
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.time.Duration.Companion.milliseconds
import coil3.size.Size as CoilSize
import org.commonmark.node.Text as MarkdownText
import org.jsoup.nodes.Element as HtmlElement
import org.jsoup.nodes.Node as HtmlNode
import org.jsoup.nodes.TextNode as HtmlTextNode

private val log = currentFileLogger()

/** Directory that relative image paths resolve against, e.g. the folder of the markdown file being previewed. */
private val LocalMarkdownBaseDirectory = staticCompositionLocalOf<Path?> { null }

private val URL_SCHEME = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*):""")

/** Marks handlers that resolve scheme-less markdown links as local file paths. */
internal fun interface LocalFileLinkClickHandler : (String) -> Unit

internal fun shouldInterceptLink(destination: String, onLinkClick: ((String) -> Unit)?): Boolean = onLinkClick != null &&
    (
        destination.startsWith("file://", ignoreCase = true) ||
            (onLinkClick is LocalFileLinkClickHandler && isLocalFileLink(destination))
        )

/**
 * Simple Markdown renderer for Compose.
 *
 * @param markdown The markdown source to render.
 * @param modifier Modifier applied to the selectable content.
 * @param viewportTopY Y position (in root coordinates) of the scroll viewport's top, used to keep
 *   code block copy buttons visible when a block's top is scrolled out of view.
 * @param isStreaming Whether the markdown is still being streamed; unclosed code fences are closed before parsing.
 * @param onRunRequest Called when the user clicks the Run button on a code block.
 *   The host is responsible for showing the confirmation dialog outside any
 *   SelectionContainer to avoid "layouts are not part of the same hierarchy" crashes.
 * @param messageId ID of the message being rendered, used to identify charts it contains.
 * @param onLinkClick Called when a handled link is clicked. When null the default
 *   [LocalUriHandler] is used. `file://` links are intercepted by any handler;
 *   [LocalFileLinkClickHandler] also intercepts scheme-less local paths.
 * @param baseDirectory Directory that relative image paths (e.g. `public/logo.svg` in a README) resolve
 *   against. When null, only absolute image URLs are loaded.
 */
@Composable
fun markdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    viewportTopY: Float? = null,
    isStreaming: Boolean = false,
    onRunRequest: ((code: String, language: String) -> Unit)? = null,
    messageId: String? = null,
    onLinkClick: ((url: String) -> Unit)? = null,
    baseDirectory: Path? = null,
) {
    // Re-parse only when content or streaming mode actually changes.
    val document = remember(markdown, isStreaming) {
        val parser = Parser.builder()
            .extensions(listOf(TablesExtension.create(), AutolinkExtension.create()))
            .build()
        val preparedMarkdown = if (isStreaming) {
            closeUnclosedFences(preprocessMarkdown(markdown))
        } else {
            preprocessMarkdown(markdown)
        }
        parser.parse(preparedMarkdown)
    }

    val contentColor = MaterialTheme.colorScheme.onSurface
    CompositionLocalProvider(
        LocalContentColor provides contentColor,
        LocalMarkdownBaseDirectory provides baseDirectory,
    ) {
        SelectionContainer(modifier = modifier) {
            Column {
                renderNode(document, viewportTopY, isStreaming, onRunRequest, messageId, onLinkClick)
            }
        }
    }
}

/**
 * A markdown renderer that reveals content progressively — a few top-level nodes per frame —
 * instead of laying out the entire document in one blocking composition pass.
 *
 * Use this for large static documents (system prompts, long responses) where the full render
 * would cause a visible freeze. Content appears smoothly rather than all at once.
 *
 * @param markdown The markdown source to render.
 * @param modifier Modifier applied to the selectable content.
 * @param chunkSize Number of top-level AST nodes revealed per tick (default 2).
 * @param tickMs    Delay between reveal ticks in milliseconds (default 8 ≈ 1 frame).
 * @param onRunRequest Called when the user clicks the Run button on a code block.
 * @param messageId ID of the message being rendered, used to identify charts it contains.
 * @param onLinkClick Called when a handled link is clicked. When null the default
 *   [LocalUriHandler] is used.
 */
@Composable
fun revealingMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    chunkSize: Int = 2,
    tickMs: Long = 8L,
    onRunRequest: ((code: String, language: String) -> Unit)? = null,
    messageId: String? = null,
    onLinkClick: ((url: String) -> Unit)? = null,
) {
    val document = remember(markdown) {
        val parser = Parser.builder()
            .extensions(listOf(TablesExtension.create(), AutolinkExtension.create()))
            .build()
        parser.parse(preprocessMarkdown(markdown))
    }

    val topNodes = remember(document) {
        buildList {
            var child = document.firstChild
            while (child != null) {
                add(child)
                child = child.next
            }
        }
    }

    var visibleCount by remember(markdown) { mutableIntStateOf(chunkSize) }

    LaunchedEffect(markdown) {
        while (visibleCount < topNodes.size) {
            delay(tickMs.milliseconds)
            visibleCount = (visibleCount + chunkSize).coerceAtMost(topNodes.size)
        }
    }

    val contentColor = MaterialTheme.colorScheme.onSurface
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        SelectionContainer(modifier = modifier) {
            Column {
                topNodes.take(visibleCount).forEach { node ->
                    renderSingleNode(node, viewportTopY = null, isStreaming = false, onRunRequest, messageId, onLinkClick)
                }
            }
        }
    }
}

/**
 * Renders short, free-form markdown text (e.g. model "thinking"/reasoning output) as a single
 * flowing [Text] — supporting inline formatting (bold/italic/inline code/links) but *not* block
 * structure (headings, lists, tables, code blocks all collapse into plain inline text). Multiple
 * top-level blocks are joined with a blank line so paragraph breaks are still visible.
 *
 * Use this instead of a plain `Text(thinkingContent)` wherever reasoning/thinking content is
 * shown — a bare `Text` never goes through the parser/[buildInlineContent] pipeline at all, so it
 * can never render a `file://` (or any other) markdown link the model emits while narrating its
 * reasoning — it just shows the raw `[label](url)` syntax as literal text.
 *
 * Also runs [closeUnclosedFences] before parsing, since reasoning streams in live too — an
 * unclosed fence mid-thought would otherwise swallow the rest of the text. Always applied
 * (no `isStreaming` flag): a no-op once the fence closes, so it's safe unconditionally.
 */
@Composable
fun inlineMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = AppTextStyles.body,
    color: Color = Color.Unspecified,
    onLinkClick: ((url: String) -> Unit)? = null,
) {
    val codeFontFamily = LocalCodeFontFamily.current
    val inlineCodeBg = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS)
    val linkColor = MaterialTheme.colorScheme.tertiary
    val mathBg = AppColors.surfaceColor(AppColors.Elevation.RECESSED)

    val document = remember(markdown) {
        val parser = Parser.builder()
            .extensions(listOf(AutolinkExtension.create()))
            .build()
        parser.parse(closeUnclosedFences(preprocessMarkdown(markdown)))
    }

    val annotated = buildAnnotatedString {
        var child = document.firstChild
        var isFirst = true
        while (child != null) {
            if (!isFirst) append("\n\n")
            isFirst = false
            append(buildInlineContent(child, inlineCodeBg, linkColor, codeFontFamily, mathBg, onLinkClick))
            child = child.next
        }
    }

    Text(text = annotated, modifier = modifier, style = style, color = color)
}

/**
 * Pre-processes markdown to handle syntax the commonmark parser doesn't support natively.
 *
 * Footnotes:
 *  - Inline references `[^1]` → `[^fn:1]` (kept as a link-style label via inline code)
 *  - Definitions `[^1]: content` → `1. content` (becomes an ordered list item)
 */
private fun preprocessMarkdown(markdown: String): String {
    // 1. Inline references [^N] (not followed by : or () → (N) plain text
    //    Skip [^N](...) patterns — those are real markdown links generated by the AI.
    var processed = markdown.replace(Regex("""\[\^(\w+)](?![:(])""")) { match ->
        "(${match.groupValues[1]})"
    }

    // 2. Footnote definitions [^N]: content → N. content (ordered list)
    processed = processed.replace(Regex("""^\[\^(\w+)]:\s*(.*)$""", RegexOption.MULTILINE)) { match ->
        val id = match.groupValues[1]
        val content = match.groupValues[2]
        "$id. $content"
    }

    return processed
}

/**
 * During streaming, an unclosed fenced code block causes the commonmark parser to swallow all
 * subsequent text as raw paragraph content. This function detects the last unclosed fence and
 * closes it with a `|streaming` sentinel appended to the info string. [renderCodeBlock] then
 * renders a live code-viewer for such blocks instead of waiting for the full message.
 *
 * Follows CommonMark §4.5:
 * - An opener is a line with ≤3 leading spaces + 3+ fence chars + optional info string.
 * - A closer must use the same fence character, length ≥ opener, and NO info string.
 * - Lines inside an open block that look like fences are raw code content — never openers.
 *
 * Special streaming case: if the last line of the partial response is an incomplete opener
 * (e.g. the AI just emitted "```js" but the newline hasn't arrived yet) we treat it the same
 * as a complete opener so users see a live block immediately.
 */
private fun closeUnclosedFences(markdown: String): String {
    // Matches a complete fence line: ≤3 leading spaces, 3+ fence chars, optional info
    val fenceLineRegex = Regex("""^ {0,3}(`{3,}|~{3,})(.*)$""")
    // Matches an *incomplete* last line that is the start of a fence (no trailing newline yet)
    // e.g. "```", "```js", "```json" — but NOT a fence closer (no info on closers)
    val incompleteFenceRegex = Regex("""^ {0,3}(`{3,}|~{3,})(\S*)$""")

    data class OpenFence(val char: Char, val len: Int, val info: String, val lineIndex: Int)

    var open: OpenFence? = null
    val lines = markdown.lines()

    // Process all lines except potentially the last one (which may be incomplete)
    val lastIndex = lines.lastIndex
    for ((index, line) in lines.withIndex()) {
        val isLastLine = index == lastIndex

        val match = fenceLineRegex.matchEntire(line) ?: run {
            // If this is the last line and looks like an incomplete opening fence, treat it as an opener
            if (isLastLine && open == null) {
                val incompleteMatch = incompleteFenceRegex.matchEntire(line)
                if (incompleteMatch != null) {
                    val marker = incompleteMatch.groupValues[1]
                    val info = incompleteMatch.groupValues[2].trim()
                    open = OpenFence(marker[0], marker.length, info, index)
                }
            }
            continue
        }

        val marker = match.groupValues[1]
        val rest = match.groupValues[2].trim()

        if (open == null) {
            open = OpenFence(marker[0], marker.length, rest, index)
        } else if (marker[0] == open.char && marker.length >= open.len && rest.isEmpty()) {
            open = null // properly closed
        }
        // else: fence-like line inside a block = code content, skip
    }

    if (open == null) return markdown

    val fenceMarker = open.char.toString().repeat(open.len)
    val updatedLines = lines.toMutableList()
    updatedLines[open.lineIndex] = "$fenceMarker${open.info}|streaming"
    return updatedLines.joinToString("\n") + "\n$fenceMarker\n"
}

@Composable
private fun renderNode(node: Node, viewportTopY: Float? = null, isStreaming: Boolean = false, onRunRequest: ((String, String) -> Unit)? = null, messageId: String? = null, onLinkClick: ((url: String) -> Unit)? = null) {
    var child = node.firstChild
    while (child != null) {
        renderSingleNode(child, viewportTopY, isStreaming, onRunRequest, messageId, onLinkClick)
        child = child.next
    }
}

@Composable
private fun renderSingleNode(node: Node, viewportTopY: Float? = null, isStreaming: Boolean = false, onRunRequest: ((String, String) -> Unit)? = null, messageId: String? = null, onLinkClick: ((url: String) -> Unit)? = null) {
    val codeFontFamily = LocalCodeFontFamily.current
    when (node) {
        is Paragraph -> {
            val videoUrl = extractVideoUrl(node)
            if (videoUrl != null) {
                renderVideo(videoUrl)
            } else {
                renderParagraph(node, codeFontFamily, onLinkClick)
            }
        }

        is Heading -> renderHeading(node, codeFontFamily, onLinkClick)

        is BulletList -> renderBulletList(node, codeFontFamily, onLinkClick, viewportTopY, isStreaming, onRunRequest, messageId)

        is OrderedList -> renderOrderedList(node, codeFontFamily, onLinkClick, viewportTopY, isStreaming, onRunRequest, messageId)

        is FencedCodeBlock -> renderCodeBlock(
            node,
            viewportTopY,
            isStreaming,
            onRunRequest,
            messageId,
        )

        is BlockQuote -> renderBlockQuote(
            node,
            viewportTopY,
            isStreaming,
            onRunRequest,
            messageId,
            onLinkClick,
        )

        is TableBlock -> renderTable(node, onLinkClick)

        is HtmlBlock -> renderHtmlBlock(node, onLinkClick)

        is Image -> {
            val destination = node.destination
            if (isVideoUrl(destination)) {
                renderVideo(destination)
            } else {
                renderImage(node)
            }
        }

        else -> renderNode(node, viewportTopY, isStreaming, onRunRequest, messageId, onLinkClick)
    }
}

@Composable
private fun renderParagraph(
    paragraph: Paragraph,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)? = null,
) {
    // Check if this paragraph contains only an image
    val firstChild = paragraph.firstChild
    if (firstChild is Image && firstChild.next == null) {
        // Paragraph contains only an image - render as block image
        val destination = firstChild.destination
        if (isVideoUrl(destination)) {
            renderVideo(destination)
        } else {
            renderImage(firstChild)
        }
        return
    }

    val inlineCodeBg = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS)
    val linkColor = MaterialTheme.colorScheme.tertiary
    val mathBg = AppColors.surfaceColor(AppColors.Elevation.RECESSED)

    val annotatedText =
        buildInlineContent(paragraph, inlineCodeBg, linkColor, codeFontFamily, mathBg, onLinkClick)
    Text(
        text = annotatedText,
        style = AppTextStyles.body,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.extraSmall),
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalCoilApi::class)
@Composable
private fun renderHtmlBlock(
    block: HtmlBlock,
    onLinkClick: ((url: String) -> Unit)? = null,
) {
    val context = LocalPlatformContext.current
    val density = LocalDensity.current.density
    val imageLoader = remember(context, density) {
        // Shares the singleton caches. Density makes SVGs loaded at their original size render sharply.
        SingletonImageLoader.get(context).newBuilder()
            .components { add(SvgDecoder.Factory(parser = JsvgSvgParser, density = { density })) }
            .build()
    }
    val htmlNodes = remember(block.literal) { parseMarkdownHtml(block.literal) }

    Column(modifier = Modifier.fillMaxWidth()) {
        htmlNodes.forEach { node ->
            renderHtmlBlockNode(node, imageLoader, onLinkClick)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun renderHtmlBlockNode(
    node: HtmlNode,
    imageLoader: ImageLoader,
    onLinkClick: ((url: String) -> Unit)?,
) {
    when (node) {
        is HtmlTextNode -> {
            val text = normalizeHtmlText(node.wholeText)
            if (text.isNotBlank()) {
                Text(text = text, style = AppTextStyles.body)
            }
        }

        is HtmlElement -> when {
            node.tagName() in HTML_IGNORED_TAGS -> Unit

            node.tagName() == "br" -> Text("\n", style = AppTextStyles.body)

            node.tagName() == "img" -> renderHtmlImage(node, imageLoader)

            node.tagName() == "picture" -> renderHtmlPicture(node, imageLoader)

            node.tagName() == "a" -> renderHtmlInlineNode(node, imageLoader, onLinkClick)

            node.tagName() in setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "li") -> {
                val isCentered = node.attr("align").equals("center", ignoreCase = true) ||
                    node.attr("style").contains("text-align: center", ignoreCase = true)
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.extraSmall),
                    horizontalArrangement = if (isCentered) {
                        Arrangement.spacedBy(Spacing.small, Alignment.CenterHorizontally)
                    } else {
                        Arrangement.spacedBy(Spacing.small)
                    },
                    verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                ) {
                    node.childNodes().forEach { child ->
                        renderHtmlInlineNode(child, imageLoader, onLinkClick)
                    }
                }
            }

            else -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                    node.childNodes().forEach { child ->
                        renderHtmlBlockNode(child, imageLoader, onLinkClick)
                    }
                }
            }
        }
    }
}

@Composable
private fun renderHtmlInlineNode(
    node: HtmlNode,
    imageLoader: ImageLoader,
    onLinkClick: ((url: String) -> Unit)?,
) {
    when (node) {
        is HtmlTextNode -> htmlText(node, AppTextStyles.body)
        is HtmlElement -> renderHtmlInlineElement(node, imageLoader, onLinkClick)
    }
}

@Composable
private fun renderHtmlInlineElement(
    element: HtmlElement,
    imageLoader: ImageLoader,
    onLinkClick: ((url: String) -> Unit)?,
) {
    val tag = element.tagName()
    when {
        tag in HTML_IGNORED_TAGS -> Unit
        tag == "br" -> Text("\n", style = AppTextStyles.body)
        tag == "img" -> renderHtmlImage(element, imageLoader)
        tag == "picture" -> renderHtmlPicture(element, imageLoader)
        tag == "a" -> htmlInlineLink(element, imageLoader, onLinkClick)
        tag in HTML_STYLED_INLINE_TAGS -> htmlStyledInline(element, imageLoader, onLinkClick)
        else -> Row { htmlInlineChildren(element, imageLoader, onLinkClick) }
    }
}

@Composable
private fun htmlText(node: HtmlTextNode, style: TextStyle) {
    val text = normalizeHtmlText(node.wholeText)
    if (text.isNotBlank()) {
        Text(text = text, style = style)
    }
}

@Composable
private fun htmlInlineChildren(
    element: HtmlElement,
    imageLoader: ImageLoader,
    onLinkClick: ((url: String) -> Unit)?,
) {
    element.childNodes().forEach { child ->
        renderHtmlInlineNode(child, imageLoader, onLinkClick)
    }
}

@Composable
private fun htmlInlineLink(
    anchor: HtmlElement,
    imageLoader: ImageLoader,
    onLinkClick: ((url: String) -> Unit)?,
) {
    val href = anchor.attr("href").takeIf(::isSafeHtmlUrl)
    val uriHandler = LocalUriHandler.current
    val linkModifier = if (href != null) {
        Modifier
            .clickable {
                if (onLinkClick != null && shouldInterceptLink(href, onLinkClick)) {
                    onLinkClick(href)
                } else {
                    uriHandler.openUri(href)
                }
            }
            .pointerHoverIcon(PointerIcon.Hand)
    } else {
        Modifier
    }
    Row(modifier = linkModifier) {
        htmlInlineChildren(anchor, imageLoader, onLinkClick)
    }
}

@Composable
private fun htmlStyledInline(
    element: HtmlElement,
    imageLoader: ImageLoader,
    onLinkClick: ((url: String) -> Unit)?,
) {
    val style = when (element.tagName()) {
        "strong", "b" -> AppTextStyles.body.copy(fontWeight = FontWeight.Bold)
        "em", "i" -> AppTextStyles.body.copy(fontStyle = FontStyle.Italic)
        "code" -> AppTextStyles.body.copy(fontFamily = LocalCodeFontFamily.current)
        else -> AppTextStyles.body
    }
    Row {
        element.childNodes().forEach { child ->
            if (child is HtmlTextNode) {
                htmlText(child, style)
            } else {
                renderHtmlInlineNode(child, imageLoader, onLinkClick)
            }
        }
    }
}

/** Renders the `<picture>` candidate a browser would pick for the current theme, using its `<img>` for size and alt. */
@Composable
private fun renderHtmlPicture(picture: HtmlElement, imageLoader: ImageLoader) {
    val image = picture.selectFirst("img") ?: return
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    renderHtmlImage(image, imageLoader, source = selectPictureSource(picture, isDarkTheme) ?: image.attr("src"))
}

@Composable
private fun renderHtmlImage(image: HtmlElement, imageLoader: ImageLoader, source: String = image.attr("src")) {
    val resolvedSource = resolveMarkdownImageSource(source, LocalMarkdownBaseDirectory.current) ?: return
    val context = LocalPlatformContext.current
    val width = parseHtmlImageDimension(image.attr("width"))
    val height = parseHtmlImageDimension(image.attr("height"))
    val request = remember(resolvedSource, width, height) {
        ImageRequest.Builder(context)
            .data(resolvedSource)
            .crossfade(true)
            .apply {
                // Without explicit dimensions, show the image at its natural size (like a browser) instead of
                // letting Coil scale it to the available layout constraints.
                if (width == null && height == null) size(CoilSize.ORIGINAL)
            }
            .build()
    }
    val sizeModifier = when {
        width != null && height != null -> Modifier.size(width.dp, height.dp)
        width != null -> Modifier.width(width.dp)
        height != null -> Modifier.height(height.dp)
        else -> Modifier
    }

    AsyncImage(
        model = request,
        imageLoader = imageLoader,
        contentDescription = image.attr("alt").ifBlank { null },
        contentScale = ContentScale.Fit,
        modifier = sizeModifier,
    )
}

/** Parses an HTML `width`/`height` attribute in CSS pixels, e.g. `120` or `120px`. */
internal fun parseHtmlImageDimension(value: String): Float? = value.trim().removeSuffix("px").trim().toFloatOrNull()?.takeIf { it > 0f && it.isFinite() }

internal fun parseMarkdownHtml(markdownHtml: String): List<HtmlNode> = Jsoup.parseBodyFragment(markdownHtml).body().childNodes()

private fun normalizeHtmlText(text: String): String = text.replace(Regex("""\s+"""), " ")

/** Tags that can run code or embed foreign content; markdown HTML never renders them. */
private val HTML_IGNORED_TAGS = setOf("script", "style", "iframe", "object", "embed")

private val HTML_STYLED_INLINE_TAGS = setOf("strong", "b", "em", "i", "code", "span")

private fun isSafeHtmlUrl(url: String): Boolean {
    val trimmed = url.trim()
    val scheme = URL_SCHEME.find(trimmed)?.run { groupValues[1] }
    return scheme == null || scheme.equals("http", ignoreCase = true) ||
        scheme.equals("https", ignoreCase = true) || scheme.equals("mailto", ignoreCase = true) ||
        scheme.equals("file", ignoreCase = true)
}

internal fun isLocalFileLink(destination: String): Boolean {
    val trimmed = destination.trim()
    if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) return false
    if (trimmed.startsWith("file://", ignoreCase = true)) return true
    if (Regex("""^[A-Za-z]:[/\\]""").containsMatchIn(trimmed)) return true
    return URL_SCHEME.find(trimmed) == null
}

/**
 * Returns a URL the image loader can fetch: http(s) and file URLs are kept, protocol-relative URLs use https, and
 * relative paths resolve against [baseDirectory]. Returns null for other schemes or when a relative path has no base.
 */
internal fun resolveMarkdownImageSource(source: String, baseDirectory: Path?): String? {
    val trimmed = source.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("//")) return "https:$trimmed"

    val scheme = URL_SCHEME.find(trimmed)?.run { groupValues[1].lowercase() }
    if (scheme != null) return trimmed.takeIf { scheme in setOf("http", "https", "file") }
    if (baseDirectory == null) return null

    val path = trimmed.substringBefore('#').substringBefore('?')
    val decodedPath = runCatching { URLDecoder.decode(path.replace("+", "%2B"), Charsets.UTF_8) }.getOrDefault(path)
    return runCatching { baseDirectory.resolve(decodedPath).normalize().toUri().toString() }.getOrNull()
}

private val PICTURE_IMAGE_TYPES = setOf(
    "image/svg+xml",
    "image/png",
    "image/jpeg",
    "image/jpg",
    "image/gif",
    "image/webp",
    "image/bmp",
)

/**
 * Returns the URL of the first `<source>` in [picture] whose `media` and `type` match, like a browser would pick.
 * Only `prefers-color-scheme` media queries are evaluated; sources with other queries are skipped.
 */
internal fun selectPictureSource(picture: HtmlElement, darkTheme: Boolean): String? = picture.children()
    .filter { it.tagName() == "source" }
    .firstOrNull { source ->
        val type = source.attr("type").trim().lowercase()
        val media = source.attr("media").lowercase().replace(Regex("""\s+"""), "")
        val isMediaMatch = when {
            media.isEmpty() || media == "all" || media == "screen" -> true
            media == "(prefers-color-scheme:dark)" -> darkTheme
            media == "(prefers-color-scheme:light)" -> !darkTheme
            else -> false
        }
        isMediaMatch && (type.isEmpty() || type in PICTURE_IMAGE_TYPES)
    }
    ?.attr("srcset")
    ?.split(',')
    ?.firstOrNull()
    ?.run {
        trim()
            .substringBefore(' ')
            .takeIf { it.isNotEmpty() }
    }

@Composable
private fun renderHeading(
    heading: Heading,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)? = null,
) {
    val inlineCodeBg = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS)
    val linkColor = MaterialTheme.colorScheme.tertiary
    val mathBg = AppColors.surfaceColor(AppColors.Elevation.RECESSED)

    val style = AppTextStyles.heading(heading.level)

    Text(
        text = buildInlineContent(heading, inlineCodeBg, linkColor, codeFontFamily, mathBg, onLinkClick),
        style = style,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.small),
    )
}

@Composable
private fun renderBulletList(
    list: BulletList,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)? = null,
    viewportTopY: Float? = null,
    isStreaming: Boolean = false,
    onRunRequest: ((String, String) -> Unit)? = null,
    messageId: String? = null,
) {
    val inlineCodeBg = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS)

    Column(modifier = Modifier.padding(start = Spacing.large, top = Spacing.extraSmall, bottom = Spacing.extraSmall)) {
        var item = list.firstChild
        while (item != null) {
            if (item is ListItem) {
                renderListItem(item, "• ", inlineCodeBg, codeFontFamily, onLinkClick, viewportTopY, isStreaming, onRunRequest, messageId)
            }
            item = item.next
        }
    }
}

@Composable
private fun renderOrderedList(
    list: OrderedList,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)? = null,
    viewportTopY: Float? = null,
    isStreaming: Boolean = false,
    onRunRequest: ((String, String) -> Unit)? = null,
    messageId: String? = null,
) {
    val inlineCodeBg = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS)

    Column(modifier = Modifier.padding(start = Spacing.large, top = Spacing.extraSmall, bottom = Spacing.extraSmall)) {
        var item = list.firstChild

        var index = list.markerStartNumber
        while (item != null) {
            if (item is ListItem) {
                renderListItem(item, "$index. ", inlineCodeBg, codeFontFamily, onLinkClick, viewportTopY, isStreaming, onRunRequest, messageId)
                index++
            }
            item = item.next
        }
    }
}

@Composable
private fun renderListItem(
    item: ListItem,
    marker: String,
    inlineCodeBg: Color,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)? = null,
    viewportTopY: Float? = null,
    isStreaming: Boolean = false,
    onRunRequest: ((String, String) -> Unit)? = null,
    messageId: String? = null,
) {
    val linkColor = MaterialTheme.colorScheme.tertiary
    val mathBg = AppColors.surfaceColor(AppColors.Elevation.RECESSED)

    Column(modifier = Modifier.padding(vertical = Spacing.micro)) {
        // Single pass over the item's children in document order. Consecutive inline nodes are
        // buffered and flushed as one Text whenever a block node (code block, blockquote, table,
        // nested list) is hit, and once more at the end — so e.g. Paragraph → FencedCodeBlock →
        // Paragraph renders in that exact order instead of all inline content before all blocks.
        // Blocks can't be flattened into inline text anyway: buildInlineContent iterates child
        // nodes, but a FencedCodeBlock stores its text in `.literal`, not as child Text nodes.
        var hasEmittedMarker = false
        val pendingInline = mutableListOf<Node>()

        @Composable
        fun flushInline() {
            // Emit buffered inline content as one Text. The marker is prefixed only the first
            // time anything (inline or block) is rendered for this item, so a block-only item
            // (e.g. a code block with no leading text) still shows its bullet/number, and a
            // later flush never repeats the marker.
            if (pendingInline.isNotEmpty() || !hasEmittedMarker) {
                val annotatedText = buildAnnotatedString {
                    if (!hasEmittedMarker) {
                        append(marker)
                        hasEmittedMarker = true
                    }
                    pendingInline.forEach { node ->
                        append(
                            buildInlineContentForNode(
                                node,
                                inlineCodeBg,
                                linkColor,
                                codeFontFamily,
                                mathBg,
                                onLinkClick,
                            ),
                        )
                    }
                }
                Text(text = annotatedText, style = AppTextStyles.body)
                pendingInline.clear()
            }
        }

        var child = item.firstChild
        while (child != null) {
            when (child) {
                is BulletList -> {
                    flushInline()
                    renderBulletList(child, codeFontFamily, onLinkClick, viewportTopY, isStreaming, onRunRequest, messageId)
                }

                is OrderedList -> {
                    flushInline()
                    renderOrderedList(child, codeFontFamily, onLinkClick, viewportTopY, isStreaming, onRunRequest, messageId)
                }

                is FencedCodeBlock, is BlockQuote, is TableBlock -> {
                    flushInline()
                    renderSingleNode(child, viewportTopY, isStreaming, onRunRequest, messageId, onLinkClick)
                }

                is HtmlBlock -> {
                    flushInline()
                    renderSingleNode(child, viewportTopY, isStreaming, onRunRequest, messageId, onLinkClick)
                }

                else -> pendingInline.add(child)
            }
            child = child.next
        }
        flushInline()
    }
}

@Composable
private fun renderCodeBlock(codeBlock: FencedCodeBlock, viewportTopY: Float? = null, isStreaming: Boolean = false, onRunRequest: ((String, String) -> Unit)? = null, messageId: String? = null) {
    val rawInfo = codeBlock.info?.trim().orEmpty()
    // Detect the sentinel injected by closeUnclosedFences() — this block is still being streamed
    val isBlockStreaming = rawInfo.endsWith("|streaming")
    // Strip the sentinel before any downstream use
    val cleanInfo = if (isBlockStreaming) rawInfo.removeSuffix("|streaming") else rawInfo
    val language = cleanInfo
        .substringBefore(':') // strip ":filename" suffix if present (e.g. "xml:pom.xml" → "xml")
        .trim()
        .takeIf { it.isNotBlank() }
    val code = codeBlock.literal

    // Show partial code while the code block is still being received
    if (isBlockStreaming) {
        streamingCodeBlock(code, language)
        return
    }
    // Resolved once per code block; null means the Run button should not be shown
    // (either unsupported language or executable not found on PATH)
    val runnableLanguage = remember(language) { RunnableLanguage.resolve(language) }

    // Try to parse as chart data before rendering
    val chartData = remember(code, language) {
        parseChartData(code, language)
    }

    // If we successfully parsed chart data, render it as a chart
    if (chartData != null) {
        chartBlock(chartData, isStreaming, messageId)
        return
    }

    regularCodeBlock(code, language, runnableLanguage, viewportTopY, onRunRequest)
}

/** A code block that is still being received: the partial code plus a language label pinned to the top-right. */
@Composable
private fun streamingCodeBlock(code: String, language: String?) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.extraSmall)
            .border(
                width = 1.dp,
                color = AppColors.codeBlockBorderColor(),
                shape = MaterialTheme.shapes.small,
            )
            .clip(MaterialTheme.shapes.small)
            .background(AppColors.codeBlockBackground()),
    ) {
        codeViewerBlock(
            code = code,
            language = language,
            modifier = Modifier.fillMaxWidth(),
        )
        // Streaming indicator pinned to top-right
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = Spacing.extraSmall, end = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(10.dp),
                strokeWidth = 1.5.dp,
                color = AppColors.tertiaryIconColor(),
            )
            Spacer(modifier = Modifier.width(Spacing.extraSmall))
            Text(
                text = language ?: "code",
                style = AppTextStyles.hint,
            )
        }
    }
}

/**
 * A parsed diagram. While the response is still streaming only a lightweight placeholder is shown, so incomplete
 * diagram definitions never reach the Mermaid CLI.
 */
@Composable
private fun chartBlock(chartData: MermaidChartData, isStreaming: Boolean, messageId: String?) {
    if (isStreaming) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(400.dp)
                .padding(vertical = Spacing.small),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AppComponents.loadingSpinner(
                    color = AppColors.tertiaryIconColor(),
                    trackColor = AppColors.surfaceColor(AppColors.Elevation.RECESSED),
                )
                Spacer(modifier = Modifier.height(Spacing.small))
                Text(
                    text = "Rendering diagram...",
                    style = AppTextStyles.caption,
                )
            }
        }
        return
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(400.dp)
            .padding(vertical = Spacing.small)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline,
                shape = MaterialTheme.shapes.medium,
            ),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        mermaidChart(
            data = chartData,
            modifier = Modifier.padding(Spacing.large),
            entityId = messageId,
        )
    }
}

/**
 * Where the copy/run buttons sit inside a code block: 4 dp from the top, or pushed down into the visible area
 * when the block's top ([blockTopY], root coordinates) is scrolled above the viewport's top ([viewportTopY]).
 */
internal fun codeBlockActionsTopOffset(viewportTopY: Float?, blockTopY: Float?, density: Density): Dp {
    if (viewportTopY == null || blockTopY == null || blockTopY >= viewportTopY) return 4.dp
    return with(density) { (viewportTopY - blockTopY + 10f).toDp() }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun regularCodeBlock(
    code: String,
    language: String?,
    runnableLanguage: RunnableLanguage?,
    viewportTopY: Float?,
    onRunRequest: ((String, String) -> Unit)?,
) {
    val backgroundColor = AppColors.codeBlockBackground()
    val clipboardManager = LocalClipboardManager.current
    val density = LocalDensity.current
    var isHovered by remember { mutableStateOf(false) }
    var isCopyFeedbackVisible by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    var codeBlockPositionInRoot by remember { mutableStateOf<Offset?>(null) }

    val actionsTopOffset = codeBlockActionsTopOffset(viewportTopY, codeBlockPositionInRoot?.y, density)

    val codeBlockShape = MaterialTheme.shapes.small

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.extraSmall)
            .border(
                width = 1.dp,
                color = AppColors.codeBlockBorderColor(),
                shape = codeBlockShape,
            )
            .clip(codeBlockShape)
            .background(backgroundColor)
            .pointerHoverIcon(PointerIcon.Hand)
            .onPointerEvent(PointerEventType.Enter) { isHovered = true }
            .onPointerEvent(PointerEventType.Exit) { isHovered = false }
            .onGloballyPositioned { coordinates ->
                if (coordinates.isAttached) {
                    codeBlockPositionInRoot = coordinates.positionInRoot()
                }
            },
    ) {
        codeViewerBlock(
            code = code,
            language = language,
            modifier = Modifier.fillMaxWidth(),
        )

        if (isHovered) {
            DisableSelection {
                codeBlockActions(
                    showCopyFeedback = isCopyFeedbackVisible,
                    onRun = runnableLanguage?.let { runnable ->
                        { onRunRequest?.invoke(runnable.buildTerminalCommand(code), runnable.aliases.first()) }
                    },
                    onCopy = {
                        clipboardManager.setText(AnnotatedString(code.trimEnd('\n', '\r')))
                        isCopyFeedbackVisible = true
                        coroutineScope.launch {
                            delay(2000.milliseconds)
                            isCopyFeedbackVisible = false
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = actionsTopOffset, end = Spacing.extraSmall),
                )
            }
        }
    }
}

/** The hover actions of a code block: a short "Copied!" confirmation, Run (only when [onRun] is set) and Copy. */
@Composable
private fun codeBlockActions(
    showCopyFeedback: Boolean,
    onRun: (() -> Unit)?,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showCopyFeedback) {
            Text(
                text = stringResource("mermaid.feedback.copied"),
                modifier = Modifier
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small,
                    )
                    .padding(horizontal = Spacing.large, vertical = Spacing.small),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                style = AppTextStyles.groupTitle,
            )
            Spacer(modifier = Modifier.width(Spacing.small))
        }

        // Run button — shown only when the language is runnable and its executable is on PATH
        if (onRun != null) {
            codeBlockActionButton(
                tooltip = stringResource("code.run"),
                description = stringResource("code.run.description"),
                icon = Icons.Default.PlayArrow,
                onClick = onRun,
            )
            Spacer(modifier = Modifier.width(Spacing.extraSmall))
        }

        codeBlockActionButton(
            tooltip = stringResource("code.copy"),
            description = stringResource("code.copy.description"),
            icon = Icons.Default.ContentCopy,
            onClick = onCopy,
        )
    }
}

@Composable
private fun codeBlockActionButton(
    tooltip: String,
    description: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        themedTooltip(text = tooltip) {
            IconButton(
                onClick = onClick,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = description,
                    modifier = Modifier.size(16.dp).pointerHoverIcon(PointerIcon.Hand),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun renderBlockQuote(
    blockQuote: BlockQuote,
    viewportTopY: Float? = null,
    isStreaming: Boolean = false,
    onRunRequest: ((String, String) -> Unit)? = null,
    messageId: String? = null,
    onLinkClick: ((url: String) -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.medium, top = Spacing.extraSmall, bottom = Spacing.extraSmall)
            .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED))
            .padding(Spacing.small),
    ) {
        renderNode(blockQuote, viewportTopY, isStreaming, onRunRequest, messageId, onLinkClick)
    }
}

/**
 * Reusable download button overlay for images.
 * Styled to match the copy button from code blocks.
 * [onClick] is a plain lambda — the caller is responsible for launching any coroutine work.
 */
@Composable
private fun imageDownloadButton(
    isVisible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isVisible) {
        Box(
            modifier = modifier
                .clip(MaterialTheme.shapes.small)
                .background(
                    color = AppColors.scrimColor(alpha = 0.45f),
                    shape = MaterialTheme.shapes.small,
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable { onClick() }
                .padding(Spacing.extraSmall),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Download,
                contentDescription = "Download image",
                modifier = Modifier.size(18.dp),
                tint = Color.White,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun renderImage(image: Image) {
    val context = LocalPlatformContext.current
    val destination = image.destination
    var isHovered by remember { mutableStateOf(false) }
    // Scope lives as long as this composable, so downloads survive the hover button disappearing
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.small),
    ) {
        // Check if it's a base64 data URL
        if (destination.startsWith("data:image/")) {
            // Decode base64 outside composable context
            val imageResult = remember(destination) {
                try {
                    val base64String = destination.substringAfter("base64,", "")
                    if (base64String.isNotEmpty()) {
                        val imageBytes = Base64.getDecoder().decode(base64String)
                        val bufferedImage = ImageIO.read(ByteArrayInputStream(imageBytes))

                        if (bufferedImage != null) {
                            Result.success(Pair(bufferedImage.toComposeImageBitmap(), imageBytes))
                        } else {
                            Result.failure(Exception("Failed to decode image"))
                        }
                    } else {
                        Result.failure(Exception("Invalid base64 data"))
                    }
                } catch (e: Exception) {
                    log.error("Error decoding base64 image", e)
                    Result.failure(e)
                }
            }

            imageResult.fold(
                onSuccess = { (bitmap, imageBytes) ->
                    Box(
                        modifier = Modifier
                            .wrapContentSize(Alignment.TopStart)
                            .onPointerEvent(PointerEventType.Enter) { isHovered = true }
                            .onPointerEvent(PointerEventType.Exit) { isHovered = false },
                    ) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = image.title ?: extractTextContent(image),
                            modifier = Modifier.clip(MaterialTheme.shapes.small),
                        )

                        imageDownloadButton(
                            isVisible = isHovered,
                            onClick = { coroutineScope.launch { downloadImage(imageData = imageBytes) } },
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = Spacing.extraSmall, bottom = Spacing.extraSmall),
                        )
                    }
                },
                onFailure = { error ->
                    Text(
                        text = "Error loading image: ${error.message ?: error.javaClass.simpleName}",
                        style = AppTextStyles.errorText,
                        modifier = Modifier.padding(Spacing.small),
                    )
                },
            )
        } else {
            // Regular URL - use AsyncImage. Unresolvable sources keep the previous behaviour of loading as-is.
            val source = resolveMarkdownImageSource(destination, LocalMarkdownBaseDirectory.current) ?: destination
            Box(
                modifier = Modifier
                    .wrapContentSize(Alignment.TopStart)
                    .onPointerEvent(PointerEventType.Enter) { isHovered = true }
                    .onPointerEvent(PointerEventType.Exit) { isHovered = false },
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(source)
                        .crossfade(true)
                        .build(),
                    contentDescription = image.title ?: extractTextContent(image),
                    modifier = Modifier.clip(MaterialTheme.shapes.small),
                )

                imageDownloadButton(
                    isVisible = isHovered,
                    onClick = { coroutineScope.launch { downloadImage(imageUrl = source) } },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = Spacing.extraSmall, bottom = Spacing.extraSmall),
                )
            }
        }

        // Show caption if title or alt text exists
        val caption = image.title ?: extractTextContent(image)
        if (caption.isNotBlank()) {
            Text(
                text = caption,
                style = AppTextStyles.caption,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.extraSmall),
            )
        }
    }
}

@Composable
private fun renderVideo(videoUrl: String) {
    val uriHandler = LocalUriHandler.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.small)
            .clickable { uriHandler.openUri(videoUrl) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outline),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play video",
                    modifier = Modifier
                        .size(64.dp)
                        .background(
                            AppColors.scrimColor(alpha = 0.5f),
                            shape = CircleShape,
                        )
                        .padding(Spacing.large),
                    tint = Color.White,
                )
                Text(
                    text = "Click to play video",
                    style = AppTextStyles.body,
                    modifier = Modifier.padding(top = Spacing.small),
                )
            }
        }

        Text(
            text = videoUrl,
            style = AppTextStyles.caption,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Spacing.extraSmall),
        )
    }
}

@Composable
private fun renderTable(table: TableBlock, onLinkClick: ((url: String) -> Unit)? = null) {
    val borderColor = AppColors.codeBlockBorderColor()
    val headerBackground = AppColors.surfaceColor(AppColors.Elevation.RAISED)
    val inlineStyle = InlineContentStyle(
        inlineCodeBg = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS),
        linkColor = MaterialTheme.colorScheme.tertiary,
        codeFontFamily = LocalCodeFontFamily.current,
        mathBg = AppColors.surfaceColor(AppColors.Elevation.RECESSED),
        onLinkClick = onLinkClick,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.small)
            .border(1.dp, borderColor),
    ) {
        table.childSequence().forEach { section ->
            when (section) {
                is TableHead -> section.childSequence().filterIsInstance<TableRow>().forEach { row ->
                    tableRow(row, headerBackground, borderColor, inlineStyle)
                }

                is TableBody -> section.childSequence().filterIsInstance<TableRow>().forEach { row ->
                    tableRow(row, null, borderColor, inlineStyle)
                }
            }
        }
    }
}

private fun Node.childSequence(): Sequence<Node> = generateSequence(firstChild) { it.next }

@Composable
private fun tableRow(row: TableRow, background: Color?, borderColor: Color, inlineStyle: InlineContentStyle) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .then(if (background != null) Modifier.background(background) else Modifier),
    ) {
        row.childSequence().filterIsInstance<TableCell>().forEach { cell ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .border(1.dp, borderColor)
                    .padding(Spacing.small),
                contentAlignment = Alignment.TopStart,
            ) {
                Text(
                    text = buildInlineContent(cell, inlineStyle),
                    style = AppTextStyles.body,
                )
            }
        }
    }
}

/** Theme colors and link handling shared by every node of one inline-content build. */
private class InlineContentStyle(
    val inlineCodeBg: Color,
    val linkColor: Color,
    val codeFontFamily: FontFamily,
    val mathBg: Color,
    val onLinkClick: ((url: String) -> Unit)?,
)

internal fun buildInlineContent(
    node: Node,
    inlineCodeBg: Color,
    linkColor: Color,
    codeFontFamily: FontFamily,
    mathBg: Color,
    onLinkClick: ((url: String) -> Unit)? = null,
): AnnotatedString = buildInlineContent(node, InlineContentStyle(inlineCodeBg, linkColor, codeFontFamily, mathBg, onLinkClick))

private fun buildInlineContent(node: Node, style: InlineContentStyle): AnnotatedString = buildAnnotatedString {
    appendInlineChildren(node, style)
}

private fun AnnotatedString.Builder.appendInlineChildren(node: Node, style: InlineContentStyle) {
    var child = node.firstChild
    while (child != null) {
        appendInlineNode(child, style)
        child = child.next
    }
}

private fun AnnotatedString.Builder.appendInlineNode(node: Node, style: InlineContentStyle) {
    when (node) {
        is MarkdownText -> appendTextWithMath(node.literal, style.mathBg)

        is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            appendInlineChildren(node, style)
        }

        is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
            appendInlineChildren(node, style)
        }

        is Code -> appendInlineCode(node.literal, style)

        // Treat fenced code blocks as inline code when they appear in inline contexts
        is FencedCodeBlock -> appendInlineCode(node.literal, style)

        is Link -> appendLink(node, style)

        is Image -> appendImageLink(node, style.linkColor)

        is HtmlInline -> append(buildHtmlInlineContent(node.literal, style.linkColor, style.codeFontFamily, style.onLinkClick))

        is SoftLineBreak -> append(" ")

        is HardLineBreak -> append("\n")

        else -> appendInlineChildren(node, style)
    }
}

private fun AnnotatedString.Builder.appendInlineCode(literal: String, style: InlineContentStyle) {
    withStyle(SpanStyle(fontFamily = style.codeFontFamily, background = style.inlineCodeBg)) {
        append(" $literal ")
    }
}

/**
 * Appends [text], rendering the inline math expressions found by [findMathRanges] in the math face on
 * [mathBg] and everything between them verbatim.
 */
private fun AnnotatedString.Builder.appendTextWithMath(text: String, mathBg: Color) {
    var lastIndex = 0
    findMathRanges(text).forEach { math ->
        if (math.range.first > lastIndex) {
            append(text.substring(lastIndex, math.range.first))
        }

        // Compose Text doesn't support inline images, so the formula is approximated with styled text
        if (math.content.isNotEmpty()) {
            withStyle(
                SpanStyle(
                    fontFamily = AppTextStyles.mathFontFamily,
                    fontStyle = FontStyle.Italic,
                    background = mathBg,
                ),
            ) {
                append(" ")
                append(parseLatexMath(math.content.trim()))
                append(" ")
            }
        }

        lastIndex = math.range.last + 1
    }

    if (lastIndex < text.length) {
        append(text.substring(lastIndex))
    }
}

private fun AnnotatedString.Builder.appendLink(link: Link, style: InlineContentStyle) {
    // Build styled content for link children (e.g., inline code with backticks)
    val displayContent = buildInlineContent(link, style).ifEmpty {
        AnnotatedString(link.destination)
    }

    val destination = link.destination
    val linkSpanStyle = SpanStyle(
        color = style.linkColor,
        textDecoration = TextDecoration.Underline,
    )
    val linkStyles = TextLinkStyles(style = linkSpanStyle)

    // Intercept local file links so the host can resolve them in its own context.
    val annotation = if (shouldInterceptLink(destination, style.onLinkClick)) {
        LinkAnnotation.Clickable(
            tag = destination,
            styles = linkStyles,
            linkInteractionListener = { style.onLinkClick?.invoke(destination) },
        )
    } else {
        LinkAnnotation.Url(
            url = destination,
            styles = linkStyles,
        )
    }

    // Explicitly re-apply the link's color/underline as an outer SpanStyle around
    // the appended content instead of relying solely on LinkAnnotation's `styles`
    // argument. When the label already carries its own span (e.g. the inline-code
    // background/font applied above for `` [`code`](url) `` labels), how overlapping
    // spans get merged at draw time can cause the link's own color/underline to
    // silently not show through, leaving the label looking like plain (or plain
    // inline-code) text instead of a clickable link.
    withLink(annotation) {
        withStyle(linkSpanStyle) {
            append(displayContent)
        }
    }
}

/** Inline images are rendered as a clickable link showing the alt text (or the destination when there is none). */
private fun AnnotatedString.Builder.appendImageLink(image: Image, linkColor: Color) {
    val displayText = extractTextContent(image).ifEmpty { image.destination }

    withLink(
        LinkAnnotation.Url(
            url = image.destination,
            styles = TextLinkStyles(
                style = SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                ),
            ),
        ),
    ) {
        append(displayText)
    }
}

internal fun buildHtmlInlineContent(
    html: String,
    linkColor: Color,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)?,
): AnnotatedString = buildAnnotatedString {
    parseMarkdownHtml(html).forEach { node ->
        appendHtmlInlineNode(node, linkColor, codeFontFamily, onLinkClick)
    }
}

private fun AnnotatedString.Builder.appendHtmlInlineNode(
    node: HtmlNode,
    linkColor: Color,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)?,
) {
    when (node) {
        is HtmlTextNode -> append(normalizeHtmlText(node.wholeText))
        is HtmlElement -> appendHtmlInlineElement(node, linkColor, codeFontFamily, onLinkClick)
    }
}

private fun AnnotatedString.Builder.appendHtmlInlineElement(
    element: HtmlElement,
    linkColor: Color,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)?,
) {
    val tag = element.tagName()
    when {
        tag in HTML_IGNORED_TAGS -> Unit

        tag == "br" -> append("\n")

        tag == "img" -> append(element.attr("alt"))

        tag == "a" -> appendHtmlLink(element, linkColor, codeFontFamily, onLinkClick)

        else -> {
            val style = htmlInlineSpanStyle(tag, codeFontFamily)
            if (style == null) {
                appendHtmlChildren(element, linkColor, codeFontFamily, onLinkClick)
            } else {
                withStyle(style) { appendHtmlChildren(element, linkColor, codeFontFamily, onLinkClick) }
            }
        }
    }
}

private fun AnnotatedString.Builder.appendHtmlChildren(
    element: HtmlElement,
    linkColor: Color,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)?,
) {
    element.childNodes().forEach { child ->
        appendHtmlInlineNode(child, linkColor, codeFontFamily, onLinkClick)
    }
}

private fun htmlInlineSpanStyle(tag: String, codeFontFamily: FontFamily): SpanStyle? = when (tag) {
    "strong", "b" -> SpanStyle(fontWeight = FontWeight.Bold)
    "em", "i" -> SpanStyle(fontStyle = FontStyle.Italic)
    "code" -> SpanStyle(fontFamily = codeFontFamily)
    else -> null
}

/** Appends an `<a>` as a link annotation; links with an unsafe or missing destination keep only their content. */
private fun AnnotatedString.Builder.appendHtmlLink(
    anchor: HtmlElement,
    linkColor: Color,
    codeFontFamily: FontFamily,
    onLinkClick: ((url: String) -> Unit)?,
) {
    val destination = anchor.attr("href").takeIf(::isSafeHtmlUrl)
    if (destination == null) {
        appendHtmlChildren(anchor, linkColor, codeFontFamily, onLinkClick)
        return
    }

    val linkStyle = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
    val styles = TextLinkStyles(style = linkStyle)
    val linkContent = buildAnnotatedString { appendHtmlChildren(anchor, linkColor, codeFontFamily, onLinkClick) }
    val annotation = if (onLinkClick != null && shouldInterceptLink(destination, onLinkClick)) {
        LinkAnnotation.Clickable(
            tag = destination,
            styles = styles,
            linkInteractionListener = { onLinkClick(destination) },
        )
    } else {
        LinkAnnotation.Url(destination, styles)
    }
    withLink(annotation) {
        withStyle(linkStyle) { append(linkContent) }
    }
}

/**
 * Build inline content for a single node (used by list items).
 */
private fun buildInlineContentForNode(
    node: Node,
    inlineCodeBg: Color,
    linkColor: Color,
    codeFontFamily: FontFamily,
    mathBg: Color,
    onLinkClick: ((url: String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    append(buildInlineContent(node, inlineCodeBg, linkColor, codeFontFamily, mathBg, onLinkClick))
}

/**
 * Parse LaTeX math expressions and convert to styled AnnotatedString.
 * Handles superscripts, subscripts, and Greek letter symbols.
 */
private fun parseLatexMath(latex: String): AnnotatedString = buildAnnotatedString {
    var text = latex

    // Handle superscripts (e.g., e^{i\theta} or x^2)
    val superscriptRegex = """\^(\{[^}]+\}|\S)""".toRegex()
    text = superscriptRegex.replace(text) { matchResult ->
        val content = matchResult.groupValues[1].removeSurrounding("{", "}")
        "^($content)"
    }

    // Handle subscripts (e.g., x_{n})
    val subscriptRegex = """_(\{[^}]+\}|\S)""".toRegex()
    text = subscriptRegex.replace(text) { matchResult ->
        val content = matchResult.groupValues[1].removeSurrounding("{", "}")
        "_($content)"
    }

    text = LatexMathSymbols.decode(text)

    // Parse and apply styles for superscripts and subscripts
    var i = 0
    while (i < text.length) {
        when {
            // Superscript
            text[i] == '^' && i + 1 < text.length && text[i + 1] == '(' -> {
                val end = text.indexOf(')', i + 2)
                if (end != -1) {
                    withStyle(
                        SpanStyle(
                            fontSize = 0.75.em,
                            baselineShift = BaselineShift(0.5f),
                        ),
                    ) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }

            // Subscript
            text[i] == '_' && i + 1 < text.length && text[i + 1] == '(' -> {
                val end = text.indexOf(')', i + 2)
                if (end != -1) {
                    withStyle(
                        SpanStyle(
                            fontSize = 0.75.em,
                            baselineShift = BaselineShift(-0.3f),
                        ),
                    ) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }

            else -> {
                append(text[i])
                i++
            }
        }
    }
}

/**
 * Extract text content from a node by collecting all MarkdownText children.
 * Used for extracting link text, image alt text, etc.
 */
private fun extractTextContent(node: Node): String {
    val builder = StringBuilder()
    var child = node.firstChild
    while (child != null) {
        if (child is MarkdownText) {
            builder.append(child.literal)
        }
        child = child.next
    }
    return builder.toString()
}

/**
 * Check if a URL is a video URL based on file extension.
 */
private fun isVideoUrl(url: String): Boolean {
    val videoExtensions = listOf(".mp4", ".webm", ".mov", ".avi", ".mkv", ".m4v", ".flv", ".wmv")
    return videoExtensions.any { url.lowercase().endsWith(it) }
}

/**
 * Extract video URL from paragraph if it's the only content.
 * Returns the video URL if found, null otherwise.
 */
private fun extractVideoUrl(paragraph: Paragraph): String? {
    var child = paragraph.firstChild
    var linkFound: String? = null
    var hasOtherContent = false

    while (child != null) {
        when (child) {
            is Link -> {
                val destination = child.destination
                if (isVideoUrl(destination)) {
                    linkFound = destination
                } else {
                    hasOtherContent = true
                }
            }

            is MarkdownText -> {
                if (child.literal.trim().isNotEmpty()) {
                    hasOtherContent = true
                }
            }

            else -> hasOtherContent = true
        }
        child = child.next
    }

    return if (!hasOtherContent && linkFound != null) linkFound else null
}

/**
 * Parse chart data from JSON code block or Mermaid diagram.
 * Returns MermaidChartData if the JSON/Mermaid is a valid diagram specification, null otherwise.
 */
private fun parseChartData(code: String, language: String?): MermaidChartData? = when (language?.lowercase()) {
    "mermaid" -> {
        val cleanedCode = code.trim()
        if (cleanedCode.isEmpty()) {
            null
        } else {
            val title = when {
                cleanedCode.contains("sequenceDiagram") -> "Sequence Diagram"
                cleanedCode.contains("classDiagram") -> "Class Diagram"
                cleanedCode.contains("stateDiagram") -> "State Diagram"
                cleanedCode.contains("erDiagram") -> "ER Diagram"
                cleanedCode.contains("gantt") -> "Gantt Chart"
                cleanedCode.contains("pie") -> "Pie Chart"
                cleanedCode.contains("journey") -> "User Journey"
                cleanedCode.startsWith("graph") || cleanedCode.startsWith("flowchart") -> "Flowchart"
                else -> "Mermaid Diagram"
            }
            MermaidChartData(title = title, diagram = cleanedCode, theme = "default")
        }
    }

    "json" -> {
        val cleanedCode = code.trim()
            .replace("```json", "")
            .replace("```", "")
            .trim()
        if (cleanedCode.isEmpty() || cleanedCode.length < 20) {
            null
        } else {
            try {
                json.decodeFromString<MermaidChartData>(cleanedCode)
            } catch (e: Exception) {
                log.trace("Failed to parse Mermaid diagram data (may be incomplete): ${e.message ?: e.javaClass.simpleName}")
                null
            }
        }
    }

    else -> null
}

/**
 * Downloads an image using a file chooser dialog.
 * Supports both byte arrays (base64 images) and URLs.
 */
private suspend fun downloadImage(
    imageData: ByteArray? = null,
    imageUrl: String? = null,
    defaultFileName: String = "image.png",
) {
    try {
        val (extension, fileName) = if (imageUrl != null) {
            val urlFileName = imageUrl.substringAfterLast('/').substringBefore('?').ifEmpty { defaultFileName }
            val ext = urlFileName.substringAfterLast('.', "png")
            ext to urlFileName
        } else {
            "png" to defaultFileName
        }

        // FileKit.openFileSaver handles its own thread dispatch internally
        val file = FileDialogUtils.pickSavePath(
            suggestedName = fileName.substringBeforeLast('.', fileName),
            extension = extension,
            title = "Save Image",
        ) ?: run {
            log.debug("Save image dialog cancelled")
            return
        }

        // Write the file on an IO thread so we never block the EDT
        withContext(Dispatchers.IO) {
            when {
                imageData != null -> {
                    file.writeBytes(imageData)
                    log.info("Image saved to: {}", file.absolutePath)
                }

                imageUrl != null -> {
                    val url = URI(imageUrl).toURL()
                    url.openStream().use { input ->
                        file.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    log.info("Image downloaded and saved to: {}", file.absolutePath)
                }

                else -> {
                    log.error("No image data or URL provided")
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.error("Failed to save image", e)
    }
}
