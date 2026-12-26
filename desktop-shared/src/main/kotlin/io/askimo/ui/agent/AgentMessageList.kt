/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.dto.AgentTurnMessageDTO
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.OpenFileInEditorEvent
import io.askimo.core.util.parseFileUrl
import io.askimo.core.vcs.WorkspaceVcsStatus
import io.askimo.ui.chat.ToolCallFiles
import io.askimo.ui.chat.messageBubble
import io.askimo.ui.chat.turnTimelineView
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.LocalFileLinkClickHandler
import io.askimo.ui.common.ui.isLocalFileLink
import java.io.File
import java.net.URLDecoder
import kotlin.time.Clock

/**
 * Slim transcript renderer for agentic runs, built on the same shared [messageBubble]/
 * [turnTimelineView] blocks as `ui.chat`'s `chatMessageList` but without any of the chat-only
 * features (search/edit/retry/bookmark/fork/attachments/day-separators/voice-autoplay) agent
 * conversations don't support.
 *
 * Takes [AgentTurnMessageDTO] and adapts each one to a `ChatMessageDTO` via [toRenderableMessage]
 * so it can reuse the shared bubble/timeline composables.
 */
@Composable
fun agentMessageList(
    messages: List<AgentTurnMessageDTO>,
    workspaceRoot: File,
    isRunning: Boolean = false,
    isWaitingForFirstEvent: Boolean = false,
    thinkingElapsedSeconds: Int = 0,
    liveTimelineGroups: List<TurnTimelineGroup> = emptyList(),
    completedGroupsByMessageId: Map<String, List<TurnTimelineGroup>> = emptyMap(),
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraLarge),
    ) {
        val onLinkClick = remember(workspaceRoot) { agentLinkClickHandler(workspaceRoot) }
        val isGitStatusEnabled by WorkspaceVcsStatus.enabled.collectAsState()
        val toolCallFiles = remember(workspaceRoot, isGitStatusEnabled) { agentToolCallFiles(workspaceRoot, isGitStatusEnabled) }
        messages.forEachIndexed { index, turn ->
            val message = turn.toRenderableMessage()
            val isStreamingMessage = !message.isUser && message.id == null
            val resolvedGroups: List<TurnTimelineGroup> = if (message.isUser) {
                emptyList()
            } else {
                message.id?.let { completedGroupsByMessageId[it] }.orEmpty()
            }
            val hasToolCalls = resolvedGroups.any { it is TurnTimelineGroup.ToolGroup }
            val fallbackThinkingContent = if (!hasToolCalls) {
                resolvedGroups
                    .filterIsInstance<TurnTimelineGroup.ThinkingGroup>()
                    .joinToString("") { it.text }
            } else {
                ""
            }
            messageBubble(
                message = message,
                showAttachmentSize = false,
                showAvatars = false,
                addTopPadding = index == 0,
                isStreaming = isStreamingMessage,
                thinkingContent = fallbackThinkingContent,
                onLinkClick = onLinkClick,
                customBody = if (!message.isUser && hasToolCalls) {
                    {
                        turnTimelineView(
                            resolvedGroups,
                            isStreaming = isStreamingMessage,
                            messageId = message.id,
                            onLinkClick = onLinkClick,
                            toolCallFiles = toolCallFiles,
                        )
                    }
                } else {
                    null
                },
            )
        }

        if (isRunning) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (messages.isEmpty()) Spacing.extraLarge else 0.dp, bottom = Spacing.small),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.Start,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (isWaitingForFirstEvent || liveTimelineGroups.isEmpty()) {
                        Text(
                            text = stringResource("message.thinking", thinkingElapsedSeconds),
                            style = AppTextStyles.bodySecondary,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        turnTimelineView(
                            liveTimelineGroups,
                            isStreaming = true,
                            onLinkClick = onLinkClick,
                            toolCallFiles = toolCallFiles,
                        )
                    }
                }
            }
        }
    }
}

internal fun resolveAgentLinkFile(destination: String, workspaceRoot: File): File? {
    if (!isLocalFileLink(destination)) return null
    if (destination.startsWith("file://", ignoreCase = true)) {
        // file:// URLs are always absolute, even when Windows sees no drive letter (e.g. file:///tmp/a.md).
        return try {
            File(parseFileUrl(destination).filePath).absoluteFile.normalize()
        } catch (_: IllegalArgumentException) {
            null
        }
    }
    val pathPart = destination.substringBefore('#').substringBefore('?')
    if (pathPart.isBlank()) return null
    val path = try {
        URLDecoder.decode(pathPart.replace("+", "%2B"), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val target = File(path)
    return (if (target.isAbsolute) target else File(workspaceRoot, path)).absoluteFile.normalize()
}

internal fun agentLinkClickHandler(workspaceRoot: File): LocalFileLinkClickHandler = LocalFileLinkClickHandler { url ->
    resolveAgentLinkFile(url, workspaceRoot)
        ?.takeIf { it.isFile }
        ?.let { EventBus.post(OpenFileInEditorEvent(it.path)) }
}

/**
 * Tool-call file names open the file at the tool's line, and with [canShowDiff] edited files get a
 * "Show diff" link that opens them with their Git changes. Files the agent has since deleted are ignored.
 */
internal fun agentToolCallFiles(workspaceRoot: File, canShowDiff: Boolean): ToolCallFiles = ToolCallFiles(
    workspaceRoot,
    onShowDiff = if (canShowDiff) {
        { file -> if (file.isFile) EventBus.post(OpenFileInEditorEvent(file.path, shouldShowChanges = true)) }
    } else {
        null
    },
) { file, startLine, endLine ->
    if (file.isFile) EventBus.post(OpenFileInEditorEvent(file.path, startLine, endLine))
}

/**
 * Adapts an [AgentTurnMessageDTO] to a [ChatMessageDTO] purely for reuse of the shared
 * `messageBubble`/`turnTimelineView` rendering — every chat-only field (edit/bookmark/fork/
 * outdated-branch state, persisted content blocks) is left at its default since agent turns never
 * populate them; only the fields both types share are copied across. Agent attachments are shown
 * with the shared attachment chip, so they are mapped to [FileAttachmentDTO].
 */
@Composable
private fun AgentTurnMessageDTO.toRenderableMessage(): ChatMessageDTO = ChatMessageDTO(
    id = id,
    content = content,
    isUser = isUser,
    timestamp = timestamp,
    isFailed = isFailed,
    isCancelled = isCancelled,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    totalTokens = totalTokens,
    durationMs = durationMs,
    attachments = attachments.map { attachment ->
        FileAttachmentDTO(
            id = "${id ?: "pending"}:${attachment.key}",
            fileName = if (attachment.isPatch) {
                stringResource("agents.attach.patch.label", attachment.relativePath)
            } else {
                attachment.displayPath
            },
            mimeType = if (attachment.isPatch) "diff" else attachment.relativePath.substringAfterLast('.', ""),
            size = attachment.sizeBytes,
            createdAt = timestamp ?: Clock.System.now(),
        )
    },
)
