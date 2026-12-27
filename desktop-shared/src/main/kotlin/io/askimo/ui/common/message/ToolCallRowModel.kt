/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallKind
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
