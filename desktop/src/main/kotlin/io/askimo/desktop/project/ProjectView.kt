/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.KnowledgeSourcePriority
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.desktop.knowledgesource.knowledgeSourcePrioritySelector
import io.askimo.desktop.knowledgesource.knowledgeSourcesPanel
import io.askimo.ui.chat.CreationMode
import io.askimo.ui.chat.chatInputField
import io.askimo.ui.common.components.embeddingModelNotConfiguredBanner
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.overflowTooltipText
import io.askimo.ui.common.ui.themedTooltip
import org.koin.core.context.GlobalContext
import org.koin.core.parameter.parametersOf
import kotlin.collections.emptyList

/**
 * Project view showing project details and chat interface.
 */
@Composable
fun projectView(
    project: Project,
    onBack: () -> Unit,
    onStartChat: (projectId: String, mode: CreationMode, message: String, attachments: List<FileAttachmentDTO>, enabledServerIds: Set<String>, directiveId: String?, useWebSearch: Boolean) -> Unit,
    onResumeSession: (String) -> Unit,
    onDeleteSession: (sessionId: String, projectId: String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onExportSession: (String) -> Unit,
    onEditProject: (String) -> Unit,
    onDeleteProject: (String) -> Unit,
    onNavigateToMcpSettings: (() -> Unit)? = null,
    onNavigateToAiProviderSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val viewModel = remember(project.id) {
        GlobalContext.get().get<ProjectViewModel> { parametersOf(scope, project.id) }
    }
    var openDialog by remember { mutableStateOf<ProjectViewDialog?>(null) }
    val currentProject = viewModel.currentProject ?: project

    // Broadcast an indexing request on entry so sources are (re-)indexed/watched.
    // Gated on embeddingModelConfigured — otherwise RagIndexer would throw and surface
    // a duplicate error dialog on top of the banner shown below.
    LaunchedEffect(currentProject.id, viewModel.isEmbeddingModelConfigured) {
        if (viewModel.isEmbeddingModelConfigured) {
            EventBus.post(
                IndexingRequestedEvent(
                    containerId = currentProject.id,
                    containerType = IndexingContainerType.PROJECT,
                    knowledgeSources = null,
                    shouldWatchForChanges = true,
                ),
            )
        }
    }

    val onReIndexProject = {
        when (projectReIndex(viewModel.isEmbeddingModelConfigured, viewModel.indexProgress.status)) {
            ProjectReIndex.IGNORED -> Unit
            ProjectReIndex.CONFIRM -> openDialog = ProjectViewDialog.RE_INDEX_CONFIRM
            ProjectReIndex.START -> requestProjectReIndex(currentProject.id, "Manual re-index requested by user from project menu")
        }
    }

    // Sticky chat input at the bottom needs a bounded Column for weight(1f) to work;
    // CONTENT_MAX_WIDTH is applied manually here.
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            // Scrollable content — full width captures all scroll events
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Width-constrained inner content
                Column(
                    modifier = Modifier
                        .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                        .fillMaxWidth()
                        .padding(start = Spacing.extraLarge, end = Spacing.scrollbarGutter, top = Spacing.extraLarge, bottom = Spacing.small),
                ) {
                    projectBreadcrumb(onBack = onBack)
                    projectHeroCard(
                        project = currentProject,
                        onEditProject = { onEditProject(currentProject.id) },
                        onDeleteProject = { openDialog = ProjectViewDialog.DELETE },
                        onReIndexProject = onReIndexProject,
                    )
                    onNavigateToAiProviderSettings?.let { onConfigureClick ->
                        projectEmbeddingBanner(viewModel, onConfigureClick)
                    }
                    projectKnowledgeSources(
                        project = currentProject,
                        viewModel = viewModel,
                        onShowAddDialog = { openDialog = ProjectViewDialog.ADD_REFERENCE_MATERIAL },
                    )
                    projectSessionsSection(
                        project = currentProject,
                        sessions = viewModel.projectSessions,
                        allProjects = viewModel.allProjects,
                        viewModel = viewModel,
                        onResumeSession = onResumeSession,
                        onDeleteSession = onDeleteSession,
                        onRenameSession = onRenameSession,
                        onExportSession = onExportSession,
                    )
                }
            } // end scrollable content column

            // Isolated footer so keystrokes only recompose it, not the whole project view.
            projectChatInputFooter(
                projectId = currentProject.id,
                projectName = currentProject.name,
                onStartChat = onStartChat,
                onNavigateToMcpSettings = onNavigateToMcpSettings,
            )
        } // end outer Column

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(),
            style = AppComponents.scrollbarStyle(),
        )
    } // end outer Box

    projectViewDialog(
        dialog = openDialog,
        project = currentProject,
        isEmbeddingModelConfigured = viewModel.isEmbeddingModelConfigured,
        onDeleteProject = onDeleteProject,
        onDismiss = { openDialog = null },
    )
}

/** Asks the user to set up an embedding model; without one the project's sources aren't indexed. */
@Composable
private fun projectEmbeddingBanner(
    viewModel: ProjectViewModel,
    onConfigureClick: () -> Unit,
) {
    if (!viewModel.isEmbeddingModelConfigured) {
        embeddingModelNotConfiguredBanner(
            providerSupportsEmbedding = viewModel.isEmbeddingSupportedByProvider,
            onConfigureClick = onConfigureClick,
        )
        Spacer(modifier = Modifier.height(Spacing.large))
    }
}

@Composable
private fun projectKnowledgeSources(
    project: Project,
    viewModel: ProjectViewModel,
    onShowAddDialog: () -> Unit,
) {
    // Shared collapsible component (see knowledgesource.knowledgeSourcesPanel),
    // also used by the Resource Collection detail view.
    knowledgeSourcesPanel(
        key = project.id,
        knowledgeSources = project.knowledgeSources,
        indexProgress = viewModel.indexProgress,
        embeddingModelConfigured = viewModel.isEmbeddingModelConfigured,
        onShowAddDialog = onShowAddDialog,
        modifier = Modifier.padding(bottom = Spacing.extraLarge),
    ) { source ->
        knowledgeSourceItem(
            source = source,
            onDelete = { viewModel.deleteKnowledgeSource(source) },
            onRescan = { viewModel.rescanKnowledgeSource(source) },
            onWatchToggle = { watch ->
                if (source is LocalFoldersKnowledgeSourceConfig) {
                    viewModel.toggleWatchForChanges(source, watch)
                }
            },
            onPriorityChange = { priority -> viewModel.setPriority(source, priority) },
        )
    }
}

@Composable
private fun knowledgeSourceItem(
    source: KnowledgeSourceConfig,
    onDelete: () -> Unit = {},
    onRescan: () -> Unit = {},
    onWatchToggle: (Boolean) -> Unit = {},
    onPriorityChange: (KnowledgeSourcePriority) -> Unit = {},
) {
    var isMenuVisible by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.micro, horizontal = Spacing.small),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Resource identifier (path/URL) with bullet point
        SelectionContainer(modifier = Modifier.weight(1f)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "•",
                    style = AppTextStyles.caption,
                )
                overflowTooltipText(
                    text = source.resourceIdentifier,
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            knowledgeSourcePrioritySelector(priority = source.priority, onPriorityChange = onPriorityChange)

            // Watch-for-changes toggle — only folders can be watched (files/URLs never are)
            if (source is LocalFoldersKnowledgeSourceConfig) {
                themedTooltip(text = stringResource("projects.sources.watch.tooltip")) {
                    Checkbox(
                        checked = source.shouldWatchForChanges,
                        onCheckedChange = onWatchToggle,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    )
                }
            }

            // Actions menu — Rescan / Delete
            Box {
                themedTooltip(text = stringResource("projects.sources.more.tooltip")) {
                    IconButton(
                        onClick = { isMenuVisible = true },
                        modifier = Modifier
                            .size(32.dp)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource("projects.sources.more.tooltip"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                AppComponents.dropdownMenu(expanded = isMenuVisible, onDismissRequest = { isMenuVisible = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource("action.rescan")) },
                        onClick = {
                            isMenuVisible = false
                            onRescan()
                        },
                        leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource("action.delete"), color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            isMenuVisible = false
                            onDelete()
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    )
                }
            }
        }
    }
}

/**
 * Isolated footer owning all chat-input state, so keystrokes don't recompose the
 * heavy scrollable content above (hero card, knowledge sources panel, session cards).
 */
@Composable
private fun projectChatInputFooter(
    projectId: String,
    projectName: String,
    onStartChat: (projectId: String, mode: CreationMode, message: String, attachments: List<FileAttachmentDTO>, enabledServerIds: Set<String>, directiveId: String?, useWebSearch: Boolean) -> Unit,
    onNavigateToMcpSettings: (() -> Unit)? = null,
) {
    val inputState = remember { TextFieldState() }
    var attachments by remember { mutableStateOf<List<FileAttachmentDTO>>(emptyList()) }
    var currentEnabledServerIds by remember { mutableStateOf(emptySet<String>()) }
    // Pre-select this project's default directive (falling back to the global default)
    // so new chats start with the right instructions.
    var selectedDirective by remember(projectId) {
        mutableStateOf(
            GlobalContext.get().get<ChatDirectiveService>().resolveDefaultDirectiveId(projectId),
        )
    }
    var useWebSearchInRag by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                .fillMaxWidth()
                .padding(start = Spacing.extraLarge, end = Spacing.scrollbarGutter, bottom = Spacing.extraLarge),
        ) {
            chatInputField(
                inputState = inputState,
                attachments = attachments,
                onAttachmentsChange = { attachments = it },
                onSendMessage = { mode ->
                    if (inputState.text.isNotBlank()) {
                        onStartChat(projectId, mode, inputState.text.toString(), attachments, currentEnabledServerIds, selectedDirective, useWebSearchInRag)
                        inputState.clearText()
                        attachments = emptyList()
                    }
                },
                onEnabledServerIdsChange = { currentEnabledServerIds = it },
                onNavigateToMcpSettings = onNavigateToMcpSettings,
                selectedDirective = selectedDirective,
                onToggleDirective = { selectedDirective = it },
                isProjectSession = true,
                onWebSearchInRagChange = { useWebSearchInRag = it },
                sessionId = projectId,
                placeholder = stringResource("project.new.chat.placeholder", projectName),
                modifier = Modifier.padding(top = Spacing.large),
            )
        }
    }
}
