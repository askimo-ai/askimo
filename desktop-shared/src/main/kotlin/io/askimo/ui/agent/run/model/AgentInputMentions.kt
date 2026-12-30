/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import java.io.File
import java.util.Locale

/** A trigger character followed by a query at the cursor, such as `#mai` while typing `#main`. */
internal data class AgentMentionToken(
    val trigger: Char,
    val start: Int,
    val end: Int,
    val query: String,
) {
    val key: String get() = "$trigger:$start:$query"
}

internal enum class AgentMentionKind {
    ALL_OPEN_FILES,
    FILE,
}

/**
 * One row in the mention popup.
 *
 * @property id stable key of the row (the absolute path for file rows)
 * @property kind whether the row is a single file or the "all open files" aggregate
 * @property label primary text shown for the row, such as the file name
 * @property detail secondary text, such as the workspace-relative path; also matched by the query
 * @property path absolute path for file rows; null for aggregate rows
 * @property count number of files covered by an aggregate row
 * @property isSelected already attached, shown with a check mark
 * @property isEnabled whether the row can be chosen; false when attachments are full
 */
internal data class AgentMentionItem(
    val id: String,
    val kind: AgentMentionKind,
    val label: String,
    val detail: String = "",
    val path: String? = null,
    val count: Int = 0,
    val isSelected: Boolean = false,
    val isEnabled: Boolean = true,
)

/** Supplies and applies the popup rows for one trigger character. Register new providers in [agentMentionProviders]. */
internal interface AgentMentionProvider {
    val trigger: Char

    fun items(query: String): List<AgentMentionItem>

    fun select(item: AgentMentionItem)
}

internal fun agentMentionProviders(context: AgentAttachmentContext): List<AgentMentionProvider> = listOf(OpenFilesMentionProvider(context))

/** Returns the mention token that ends at the cursor, when it starts a word with one of [triggers]. */
internal fun findAgentMentionToken(value: TextFieldValue, triggers: Set<Char>): AgentMentionToken? {
    if (triggers.isEmpty() || !value.selection.collapsed) return null
    val text = value.text
    val cursor = value.selection.start
    if (cursor !in 0..text.length) return null
    val start = text.lastIndexOfAny(cursor - 1) { it.isWhitespace() } + 1
    if (start >= cursor || text[start] !in triggers) return null
    val end = (start + 1 until text.length).firstOrNull { text[it].isWhitespace() } ?: text.length
    return AgentMentionToken(trigger = text[start], start = start, end = end, query = text.substring(start + 1, cursor))
}

/** Removes [token] from [value], collapsing the space it leaves behind. */
internal fun removeAgentMentionToken(value: TextFieldValue, token: AgentMentionToken): TextFieldValue {
    val text = value.text
    var start = token.start
    var end = token.end
    val hasSpaceBefore = start > 0 && text[start - 1] == ' '
    val hasSpaceAfter = end < text.length && text[end] == ' '
    when {
        hasSpaceBefore && (hasSpaceAfter || end == text.length) -> start -= 1
        start == 0 && hasSpaceAfter -> end += 1
    }
    return TextFieldValue(text = text.removeRange(start, end), selection = TextRange(start))
}

/** `#` lists the open editor tabs inside the workspace and pins the chosen file(s). */
internal class OpenFilesMentionProvider(
    private val context: AgentAttachmentContext,
) : AgentMentionProvider {
    override val trigger: Char = '#'

    override fun items(query: String): List<AgentMentionItem> {
        val root = context.attachments.workDir.toPath().toAbsolutePath().normalize()
        val pinned = context.attachments.absolutePaths
        val files = context.openFilePaths.mapNotNull { path ->
            val normalized = File(path).toPath().toAbsolutePath().normalize()
            if (!normalized.startsWith(root) || normalized == root) {
                null
            } else {
                AgentMentionItem(
                    id = normalized.toString(),
                    kind = AgentMentionKind.FILE,
                    label = normalized.fileName.toString(),
                    detail = root.relativize(normalized).toString().replace(File.separatorChar, '/'),
                    path = normalized.toString(),
                    isSelected = normalized.toString() in pinned,
                )
            }
        }
        val needle = query.lowercase(Locale.ROOT)
        val matches = files
            .filter { needle.isEmpty() || it.label.lowercase(Locale.ROOT).contains(needle) || it.detail.lowercase(Locale.ROOT).contains(needle) }
            .map { it.copy(isEnabled = it.isSelected || !context.attachments.isFull) }
        if (matches.size < 2 || needle.isNotEmpty()) return matches
        val addable = matches.count { !it.isSelected }
        val all = AgentMentionItem(
            id = ALL_ID,
            kind = AgentMentionKind.ALL_OPEN_FILES,
            label = "",
            count = matches.size,
            isSelected = addable == 0,
            isEnabled = addable > 0 && !context.attachments.isFull,
        )
        return listOf(all) + matches
    }

    override fun select(item: AgentMentionItem) {
        if (!item.isEnabled) return
        val files = when (item.kind) {
            AgentMentionKind.ALL_OPEN_FILES -> items("").mapNotNull { it.path }.map(::File)
            AgentMentionKind.FILE -> listOfNotNull(item.path).map(::File)
        }
        context.pinFiles(files)
    }

    private companion object {
        const val ALL_ID = "#all-open-files"
    }
}

private inline fun String.lastIndexOfAny(fromIndex: Int, predicate: (Char) -> Boolean): Int {
    for (index in fromIndex downTo 0) {
        if (predicate(this[index])) return index
    }
    return -1
}
