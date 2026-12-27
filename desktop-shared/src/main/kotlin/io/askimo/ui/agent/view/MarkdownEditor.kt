/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.markdownText
import java.io.File
import java.nio.file.Path

internal object MarkdownEditor : AgentDocumentEditor {
    override val modes = listOf(AgentDocumentEditorMode.PREVIEW, AgentDocumentEditorMode.EDIT)
    override val defaultMode = AgentDocumentEditorMode.EDIT

    override fun supports(file: File): Boolean = file.extension.lowercase() in setOf("md", "markdown")

    @Composable
    override fun content(
        context: AgentDocumentEditorContext,
        modifier: Modifier,
    ) {
        val document by context.session.state.collectAsState()

        when {
            context.mode == AgentDocumentEditorMode.EDIT ||
                !document.isLoaded ||
                document.loadError != null -> StandardDocumentEditor.content(
                context = context.copy(mode = AgentDocumentEditorMode.EDIT),
                modifier = modifier,
            )

            else -> markdownPreview(
                markdown = document.text,
                baseDirectory = File(context.path).absoluteFile.parentFile?.toPath(),
                onOpenSearch = context.onOpenSearch,
                onAddFileToAgent = context.onAddFileToAgent,
                canAddFileToAgent = context.canAddFileToAgent,
                onOpenTerminal = context.onOpenTerminal,
                onShowGitHistory = context.onShowGitHistory,
                onCompareWithHead = context.onCompareWithHead,
                onRevertToHead = context.onRevertToHead,
                onAddDiffToAgent = context.onAddDiffToAgent,
                canAddDiffToAgent = context.canAddDiffToAgent,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun markdownPreview(
    markdown: String,
    baseDirectory: Path?,
    onOpenSearch: (AgentEditorSearchRequest) -> Unit,
    onAddFileToAgent: (() -> Unit)?,
    canAddFileToAgent: Boolean,
    onOpenTerminal: (() -> Unit)?,
    onShowGitHistory: (() -> Unit)?,
    onCompareWithHead: (() -> Unit)?,
    onRevertToHead: (() -> Unit)?,
    onAddDiffToAgent: (() -> Unit)?,
    canAddDiffToAgent: Boolean,
    modifier: Modifier,
) {
    val fileMenuItems = rememberAgentFileContextMenuItems(
        onAddFileToAgent = onAddFileToAgent,
        canAddFileToAgent = canAddFileToAgent,
        onOpenTerminal = onOpenTerminal,
        onShowGitHistory = onShowGitHistory,
        onCompareWithHead = onCompareWithHead,
        onRevertToHead = onRevertToHead,
        onAddDiffToAgent = onAddDiffToAgent,
        canAddDiffToAgent = canAddDiffToAgent,
    )
    ContextMenuDataProvider(items = fileMenuItems) {
        ContextMenuArea(items = { emptyList() }) {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) {
                            false
                        } else {
                            val shortcut = KeyMapManager.handleKeyEvent(event, AppMode.AGENT)
                            when {
                                shortcut == AppShortcut.SEARCH_IN_CHAT -> {
                                    onOpenSearch(AgentEditorSearchRequest.FIND)
                                    true
                                }

                                shortcut == AppShortcut.REPLACE_IN_EDITOR -> {
                                    onOpenSearch(AgentEditorSearchRequest.REPLACE)
                                    true
                                }

                                else -> false
                            }
                        }
                    },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.medium),
                ) {
                    markdownText(
                        markdown = markdown,
                        modifier = Modifier.fillMaxWidth(),
                        baseDirectory = baseDirectory,
                    )
                }
            }
        }
    }
}
