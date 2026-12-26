/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallKind
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * How tool-call rows show and open files. Only the Agent view provides one: [workspaceRoot]
 * resolves relative paths and shortens folder names, [onOpenFile] opens a file at optional
 * 1-based lines (the first line, and the last one to select through), and [onShowDiff], when set,
 * opens an edited file with its Git changes. Without it, file names are shown but not clickable.
 */
internal class ToolCallFiles(
    workspaceRoot: File,
    private val onShowDiff: ((File) -> Unit)? = null,
    private val onOpenFile: (file: File, startLine: Int?, endLine: Int?) -> Unit,
) {
    private val root = workspaceRoot.absoluteFile.normalize()

    fun resolve(path: String): File = File(path).let { if (it.isAbsolute) it else File(root, path) }.absoluteFile.normalize()

    /** [path] relative to the workspace root when inside it, otherwise as given. */
    fun displayPath(path: String): String {
        val file = resolve(path)
        return if (file.toPath().startsWith(root.toPath())) root.toPath().relativize(file.toPath()).toString() else path
    }

    /** Folder of [path] relative to the workspace root, the full folder outside it, or null at the root. */
    fun folderOf(path: String): String? = File(displayPath(path)).parent

    fun open(path: String, startLine: Int? = null, endLine: Int? = null) = onOpenFile(resolve(path), startLine, endLine)

    /** Runs [onShowDiff] for [path], or returns null when diffs can't be shown. */
    fun showDiffAction(path: String): (() -> Unit)? = onShowDiff?.let { show -> { show(resolve(path)) } }
}

/** Whether a row can show [ToolCallDisplay]; otherwise it falls back to the tool name. */
internal fun ToolCallDisplay.isRenderable(): Boolean = when (kind) {
    ToolCallKind.READ, ToolCallKind.EDIT, ToolCallKind.CREATE, ToolCallKind.DELETE,
    ToolCallKind.MOVE, ToolCallKind.LIST,
    -> paths.isNotEmpty()

    ToolCallKind.SEARCH, ToolCallKind.EXECUTE, ToolCallKind.FETCH, ToolCallKind.WEB_SEARCH -> !subject.isNullOrBlank()

    ToolCallKind.PLAN, ToolCallKind.SKILL -> true

    ToolCallKind.OTHER -> false
}

/** One-line "verb + target + suffix" header for a tool call with a [display], e.g. "Read  Panel.kt ui/terminal  L1–90". */
@Composable
internal fun RowScope.toolCallDisplayLine(
    display: ToolCallDisplay,
    isRunning: Boolean,
    fallbackName: String,
    files: ToolCallFiles?,
) {
    Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Text(text = toolCallVerb(display.kind, isRunning), style = AppTextStyles.hint, maxLines = 1)
        when (display.kind) {
            ToolCallKind.READ, ToolCallKind.EDIT, ToolCallKind.CREATE, ToolCallKind.DELETE, ToolCallKind.LIST -> {
                val path = display.paths.first()
                val isOpenable = display.kind != ToolCallKind.DELETE && display.kind != ToolCallKind.LIST
                val onOpen = files?.takeIf { isOpenable }?.let { f -> { f.open(path, display.startLine, display.endLine) } }
                toolFileChip(
                    path = path,
                    files = files,
                    isFolder = display.kind == ToolCallKind.LIST,
                    onOpen = onOpen,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (display.paths.size > 1) secondaryText(stringResource("tool.call.more.paths", display.paths.size - 1))
                toolCallLines(display)?.let { lines -> toolLinkText(lines, AppColors.secondaryIconColor(), onOpen) }
                // A multi-file edit shows one link per file in its expanded path list instead.
                if (!isRunning && display.paths.size == 1) showDiffLink(display, path, files)
            }

            ToolCallKind.MOVE -> {
                toolFileChip(display.paths.first(), files, modifier = Modifier.weight(1f, fill = false))
                display.paths.getOrNull(1)?.let { target ->
                    secondaryText("→")
                    toolFileChip(target, files, onOpen = files?.let { f -> { f.open(target) } }, modifier = Modifier.weight(1f, fill = false))
                }
            }

            ToolCallKind.SEARCH -> {
                ellipsizedText("\"${display.subject.orEmpty()}\"", Modifier.weight(1f, fill = false))
                display.scope?.let { scope ->
                    secondaryText(stringResource("tool.call.search.scope", files?.displayPath(scope) ?: scope))
                }
            }

            ToolCallKind.EXECUTE -> {
                val command = display.subject.orEmpty()
                themedTooltip(text = command, modifier = Modifier.weight(1f, fill = false)) {
                    Text(text = command, style = AppTextStyles.code, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                display.exitCode?.takeIf { it != 0 }?.let { code ->
                    Text(
                        text = stringResource("tool.call.exit.code", code),
                        style = AppTextStyles.hint,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                    )
                }
            }

            ToolCallKind.FETCH -> ellipsizedText(display.subject.orEmpty().substringAfter("://"), Modifier.weight(1f, fill = false))

            ToolCallKind.WEB_SEARCH -> ellipsizedText("\"${display.subject.orEmpty()}\"", Modifier.weight(1f, fill = false))

            ToolCallKind.SKILL -> ellipsizedText(display.subject ?: fallbackName, Modifier.weight(1f, fill = false))

            ToolCallKind.PLAN, ToolCallKind.OTHER -> Unit
        }
    }
}

/** Every path of a multi-file call, shown when the row is expanded. */
@Composable
internal fun toolCallPathList(display: ToolCallDisplay, files: ToolCallFiles?) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.micro)) {
        display.paths.forEach { path ->
            val onOpen = files?.takeIf { display.kind != ToolCallKind.DELETE }?.let { f -> { f.open(path) } }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                toolFileChip(path, files, onOpen = onOpen, modifier = Modifier.weight(1f, fill = false))
                showDiffLink(display, path, files)
            }
        }
    }
}

/**
 * File icon, file name and folder; the name runs [onOpen] when set (the Agent view, for files it
 * can open). The tooltip shows the full path.
 */
@Composable
private fun toolFileChip(
    path: String,
    files: ToolCallFiles?,
    modifier: Modifier = Modifier,
    isFolder: Boolean = false,
    onOpen: (() -> Unit)? = null,
) {
    val name = File(path).name.ifEmpty { path }
    val folder = files?.folderOf(path) ?: File(path).parent

    themedTooltip(text = if (files != null) files.resolve(path).path else path, modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.micro),
        ) {
            if (isFolder) {
                Icon(Icons.Default.Folder, contentDescription = null, tint = AppColors.secondaryIconColor(), modifier = Modifier.size(14.dp))
            } else {
                fileTypeIcon(name, size = 14.dp)
            }
            toolLinkText(
                text = name,
                color = if (onOpen != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                onClick = onOpen,
            )
            folder?.let { folderPath ->
                Text(
                    text = folderPath,
                    style = AppTextStyles.hint,
                    color = AppColors.secondaryIconColor(),
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
    }
}

/**
 * "Show diff" after an edited or created file, in the Agent view with Git status on. It opens the
 * file's uncommitted changes against `HEAD`, not only this call's edit, as the tooltip says.
 */
@Composable
private fun showDiffLink(display: ToolCallDisplay, path: String, files: ToolCallFiles?) {
    if (display.kind != ToolCallKind.EDIT && display.kind != ToolCallKind.CREATE) return
    val onShowDiff = files?.showDiffAction(path) ?: return
    themedTooltip(text = stringResource("tool.call.show.diff.tooltip")) {
        toolLinkText(stringResource("tool.call.show.diff"), MaterialTheme.colorScheme.primary, onShowDiff)
    }
}

/** One-line text that, when [onClick] is set, shows a hand cursor and an underline on hover. */
@Composable
private fun toolLinkText(text: String, color: Color, onClick: (() -> Unit)?) {
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    Text(
        text = text,
        style = AppTextStyles.hint,
        color = color,
        textDecoration = if (onClick != null && isHovered) TextDecoration.Underline else null,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (onClick != null) {
            Modifier
                .hoverable(interaction)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .pointerHoverIcon(PointerIcon.Hand)
        } else {
            Modifier
        },
    )
}

@Composable
private fun toolCallVerb(kind: ToolCallKind, isRunning: Boolean): String = stringResource("tool.call.verb.${kind.name.lowercase()}.${if (isRunning) "running" else "done"}")

/** `L1–90`, `L120+` (from a line to the end of the file) or `L42`; null for a whole file. */
@Composable
private fun toolCallLines(display: ToolCallDisplay): String? {
    val start = display.startLine ?: return null
    val end = display.endLine
    return when {
        end != null && end != start -> stringResource("tool.call.lines.range", start, end)
        end == null && display.kind == ToolCallKind.READ -> stringResource("tool.call.lines.from", start)
        else -> stringResource("tool.call.lines.single", start)
    }
}

@Composable
private fun secondaryText(text: String) {
    Text(text = text, style = AppTextStyles.hint, color = AppColors.secondaryIconColor(), maxLines = 1)
}

@Composable
private fun ellipsizedText(text: String, modifier: Modifier) {
    Text(text = text, style = AppTextStyles.hint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

private val prettyJson = Json { prettyPrint = true }

/** Keys that hold the new file text in edit and create inputs (Claude, Copilot). */
private val NEW_TEXT_KEYS = listOf("content", "new_string", "new_str", "file_text")

/** Tool input as the expanded row shows it; [isNewText] when [text] is the new file text of an edit or create. */
internal data class ToolCallInputText(val text: String, val isNewText: Boolean = false)

/**
 * What the expanded row shows for a tool input: for edits and creates the new text when the
 * input carries it, otherwise the input pretty-printed when it is JSON, or the input as stored.
 * Inputs cut for storage are no longer valid JSON and stay as stored.
 */
internal fun toolCallInputText(arguments: String, kind: ToolCallKind?): ToolCallInputText {
    val element = runCatching { Json.parseToJsonElement(arguments) }.getOrNull()
        ?.takeIf { it is JsonObject || it is JsonArray }
        ?: return ToolCallInputText(arguments)
    if (kind == ToolCallKind.EDIT || kind == ToolCallKind.CREATE) {
        val newText = NEW_TEXT_KEYS.firstNotNullOfOrNull { key ->
            ((element as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
        }
        if (newText != null) return ToolCallInputText(newText, isNewText = true)
    }
    return ToolCallInputText(prettyJson.encodeToString(JsonElement.serializer(), element))
}
