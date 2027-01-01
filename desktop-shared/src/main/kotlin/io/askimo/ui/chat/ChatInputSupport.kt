/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.mcp.McpServerInfo
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.time.Clock

// Pure decisions behind the chat input field and its chips, kept out of the composables so
// they can be tested without a UI.

/** Opens a popup directly above its anchor, aligned to the anchor's left edge. */
internal object AboveAnchorPopupPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset(x = anchorBounds.left, y = anchorBounds.top - popupContentSize.height - 4)
}

/**
 * Places a submenu to the right of its anchor row, or to the left when it doesn't fit, or flush
 * with the window's right edge as a last resort. Vertically it starts slightly above the row and
 * stays inside the window.
 */
internal fun sideSubmenuPosition(anchorBounds: IntRect, windowSize: IntSize, popupContentSize: IntSize): IntOffset {
    val spacingPx = 8
    val preferredRightX = anchorBounds.right + spacingPx
    val fallbackLeftX = anchorBounds.left - popupContentSize.width - spacingPx
    val x = when {
        preferredRightX + popupContentSize.width <= windowSize.width -> preferredRightX
        fallbackLeftX >= 0 -> fallbackLeftX
        else -> (windowSize.width - popupContentSize.width).coerceAtLeast(0)
    }
    val y = (anchorBounds.top - spacingPx).coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0))
    return IntOffset(x = x, y = y)
}

internal object SideSubmenuPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = sideSubmenuPosition(anchorBounds, windowSize, popupContentSize)
}

// ── Memory usage chip ────────────────────────────────────────────────────────

/** Already-localized texts used by [memoryChipTooltip]. */
internal data class MemoryChipTexts(
    val compressing: String,
    val unknownContext: String,
    val normal: String,
    val warning: String,
    val critical: String,
)

/** Compact token count: 950, 1.2K, 3.4M. */
internal fun formatTokenCount(count: Int, locale: Locale = LocalizationManager.getCurrentLocale()): String = when {
    count >= 1_000_000 -> "${"%.1f".format(locale, count / 1_000_000f)}M"
    count >= 1_000 -> "${"%.1f".format(locale, count / 1_000f)}K"
    else -> "$count"
}

internal fun memoryChipTooltip(
    texts: MemoryChipTexts,
    utilization: Float,
    pressureLevel: MemoryPressureLevel,
    isCompressing: Boolean,
    isContextSizeLearned: Boolean,
    usedTokens: Int,
    budgetTokens: Int,
    locale: Locale = LocalizationManager.getCurrentLocale(),
): String = when {
    isCompressing -> texts.compressing

    !isContextSizeLearned && usedTokens > 0 -> "${formatTokenCount(usedTokens, locale)} tokens used — ${texts.unknownContext}"

    !isContextSizeLearned -> texts.unknownContext

    budgetTokens > 0 -> {
        val actionHint = when (pressureLevel) {
            MemoryPressureLevel.NORMAL -> texts.normal
            MemoryPressureLevel.WARNING -> texts.warning
            MemoryPressureLevel.CRITICAL -> texts.critical
        }
        "${formatTokenCount(usedTokens, locale)} / ${formatTokenCount(budgetTokens, locale)} tokens (${(utilization * 100).toInt()}%) — $actionHint"
    }

    else -> "${(utilization * 100).toInt()}% ${texts.normal}"
}

/** Compression is offered only under memory pressure, once the context size is known and nothing is running. */
internal fun isMemoryChipClickable(
    pressureLevel: MemoryPressureLevel,
    isCompressing: Boolean,
    isContextSizeLearned: Boolean,
    canCompress: Boolean,
): Boolean = isContextSizeLearned && pressureLevel != MemoryPressureLevel.NORMAL && canCompress && !isCompressing

// ── Attachments ──────────────────────────────────────────────────────────────

internal const val ATTACHMENT_PREVIEW_MAX_BYTES = 512 * 1024
internal const val ATTACHMENT_PREVIEW_MAX_LINES = 200

/** Text shown in an attachment's inline preview: up to 200 lines, or why the file can't be shown. */
internal fun loadAttachmentPreview(file: File?): String = try {
    when {
        file != null && file.exists() && file.length() < ATTACHMENT_PREVIEW_MAX_BYTES -> {
            val lines = file.bufferedReader().use { it.readLines() }
            val preview = lines.take(ATTACHMENT_PREVIEW_MAX_LINES).joinToString("\n")
            if (lines.size > ATTACHMENT_PREVIEW_MAX_LINES) {
                val moreLines = LocalizationManager.getString("chat.attachment.preview.more.lines", lines.size - ATTACHMENT_PREVIEW_MAX_LINES)
                "$preview\n… ($moreLines)"
            } else {
                preview
            }
        }

        file != null && !file.exists() -> LocalizationManager.getString("chat.attachment.preview.file.not.found")

        else -> LocalizationManager.getString("chat.attachment.preview.too.large")
    }
} catch (e: Exception) {
    LocalizationManager.getString("chat.attachment.preview.cannot.read", e.message.orEmpty())
}

/** Result of checking picked files against the attachment size limit. */
internal sealed interface PickedFiles {
    data class Accepted(val attachments: List<FileAttachmentDTO>) : PickedFiles

    data class TooLarge(val file: File) : PickedFiles
}

/** Accepts all [files] as new attachments, or rejects the pick when any file exceeds [maxFileSizeBytes]. */
internal fun checkPickedFiles(files: List<File>, maxFileSizeBytes: Long): PickedFiles {
    val tooLarge = files.firstOrNull { it.length() > maxFileSizeBytes }
    if (tooLarge != null) return PickedFiles.TooLarge(tooLarge)
    return PickedFiles.Accepted(
        files.map { file ->
            FileAttachmentDTO(
                id = UUID.randomUUID().toString(),
                fileName = file.name,
                mimeType = file.extension,
                size = file.length(),
                createdAt = Clock.System.now(),
                content = null,
                filePath = file.absolutePath,
            )
        },
    )
}

// ── Text input ───────────────────────────────────────────────────────────────

/** What a key press in the text area does. */
internal enum class ChatInputKeyAction { ACCEPT_SUGGESTION, DISMISS_SUGGESTION, NEW_LINE, SEND, NONE }

internal fun chatInputKeyAction(
    isTab: Boolean,
    isEscape: Boolean,
    isKeyDown: Boolean,
    hasSuggestion: Boolean,
    shortcut: AppShortcut?,
): ChatInputKeyAction = when {
    isTab && isKeyDown && hasSuggestion -> ChatInputKeyAction.ACCEPT_SUGGESTION
    isEscape && isKeyDown && hasSuggestion -> ChatInputKeyAction.DISMISS_SUGGESTION
    shortcut == AppShortcut.NEW_LINE -> ChatInputKeyAction.NEW_LINE
    shortcut == AppShortcut.SEND_MESSAGE -> ChatInputKeyAction.SEND
    else -> ChatInputKeyAction.NONE
}

/** Appends dictated [transcript] to [base], separated by a space unless [base] is blank. */
internal fun appendTranscript(base: String, transcript: String): String = if (base.isBlank()) transcript else "$base $transcript"

// ── Chips and selections ─────────────────────────────────────────────────────

/** Outcome of clicking the image button. */
internal data class ImageToggleResult(val mode: CreationMode, val isImageModelMissing: Boolean)

/** Leaves image mode, enters it, or stays in chat mode when no image model is configured. */
internal fun toggleImageMode(current: CreationMode, hasConfiguredImageModel: Boolean): ImageToggleResult = when {
    current is CreationMode.Image -> ImageToggleResult(CreationMode.Chat, isImageModelMissing = false)
    !hasConfiguredImageModel -> ImageToggleResult(CreationMode.Chat, isImageModelMissing = true)
    else -> ImageToggleResult(CreationMode.Image, isImageModelMissing = false)
}

/** At most one resource collection is active: clicking the active one clears it, any other replaces it. */
internal fun toggleSingleSelection(active: List<String>, id: String): List<String> = if (id in active) emptyList() else listOf(id)

internal fun Set<String>.toggled(id: String): Set<String> = if (id in this) this - id else this + id

// ── MCP tools ────────────────────────────────────────────────────────────────

internal fun toolSelectionKey(serverId: String, toolName: String) = "$serverId:$toolName"

/**
 * Applies tool toggles the user made that a reload hasn't confirmed yet, so a slow or racing reload
 * can't flip a checkbox back. A pending entry is dropped once a reload already shows its value.
 * Built-in servers are never changed.
 */
internal fun overlayPendingToolSelections(servers: List<McpServerInfo>, pending: MutableMap<String, Boolean>): List<McpServerInfo> = servers.map { server ->
    if (server.isBuiltIn) {
        server
    } else {
        server.copy(
            tools = server.tools.map { tool ->
                val key = toolSelectionKey(server.id, tool.specification.name())
                when (val isPendingSelected = pending[key]) {
                    null -> tool

                    tool.isSelected -> {
                        pending.remove(key)
                        tool
                    }

                    else -> tool.copy(isSelected = isPendingSelected)
                }
            },
        )
    }
}

/**
 * Enabled server ids with servers that no longer exist removed, or null when nothing changes. A failed
 * catalog load isn't authoritative, so it never trims the selection.
 */
internal fun reconcileEnabledServerIds(enabled: Set<String>, servers: List<McpServerInfo>, isCatalogLoaded: Boolean): Set<String>? {
    if (!isCatalogLoaded) return null
    val liveServerIds = servers.map { it.id }.toSet()
    val reconciled = enabled.filter { it in liveServerIds }.toSet()
    return reconciled.takeIf { it != enabled }
}

internal fun withToolSelected(servers: List<McpServerInfo>, serverId: String, toolName: String, selected: Boolean): List<McpServerInfo> = servers.map { server ->
    if (server.id != serverId) {
        server
    } else {
        server.copy(tools = server.tools.map { if (it.specification.name() == toolName) it.copy(isSelected = selected) else it })
    }
}
