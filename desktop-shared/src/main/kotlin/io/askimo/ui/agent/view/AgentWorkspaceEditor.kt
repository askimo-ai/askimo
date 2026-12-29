/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.language.CodeLanguage
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceSaveResult
import io.askimo.ui.agent.common.view.AGENT_COLUMN_HEADER_HEIGHT
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.git.model.AgentEditorChangesRequest
import io.askimo.ui.agent.git.model.AgentGitFileDiff
import io.askimo.ui.agent.git.model.agentGitChangesOutcome
import io.askimo.ui.agent.git.model.gitFileHistoryCommand
import io.askimo.ui.agent.git.model.gitShowCommand
import io.askimo.ui.agent.git.state.AgentGitChangesSnapshot
import io.askimo.ui.agent.git.state.AgentGitDialogController
import io.askimo.ui.agent.git.state.AgentGitDialogRequest
import io.askimo.ui.agent.git.state.AgentGitDialogView
import io.askimo.ui.agent.git.state.agentEditorChangesRequestEffect
import io.askimo.ui.agent.git.state.rememberGitBlame
import io.askimo.ui.agent.git.state.rememberGitFileDiff
import io.askimo.ui.agent.git.view.agentGitDialog
import io.askimo.ui.agent.git.view.agentGitRevertConfirmationDialog
import io.askimo.ui.agent.git.view.gitStatusColor
import io.askimo.ui.agent.git.view.workspaceGitStatusBadge
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchCommand
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.agent.run.model.AgentEditorSelection
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun agentWorkspaceEditor(
    workDir: File,
    vcs: WorkspaceVcsStatusProvider,
    tabs: AgentWorkspaceTabs,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onCloseOthers: (String) -> Unit,
    onCloseToLeft: (String) -> Unit,
    onCloseToRight: (String) -> Unit,
    onCloseAll: () -> Unit,
    onCursorChange: (AgentEditorCursor?) -> Unit = {},
    revealRequest: AgentEditorRevealRequest? = null,
    onRevealHandled: (Long, Boolean) -> Unit = { _, _ -> },
    changesRequest: AgentEditorChangesRequest? = null,
    onChangesRequestHandled: (Long) -> Unit = {},
    onAddSelectionToAgent: ((AgentEditorSelection) -> Unit)? = null,
    onAddFileToAgent: ((File) -> Unit)? = null,
    onAddPatchToAgent: ((AgentAttachment) -> Boolean)? = null,
    canAddPatchToAgent: (String) -> Boolean = { true },
    canAddFileToAgent: Boolean = true,
    onOpenTerminal: ((File) -> Unit)? = null,
    onRunInTerminal: (directory: File, command: String, title: String) -> Unit = { _, _, _ -> },
    searchCommand: AgentEditorSearchCommand? = null,
    onSearchCommandHandled: (Long) -> Unit = {},
    onFindAvailabilityChange: (Boolean) -> Unit = {},
    markdownPreviewToggleRequest: Long? = null,
    onMarkdownPreviewToggleHandled: (Long) -> Unit = {},
    onMarkdownPreviewAvailabilityChange: (Boolean) -> Unit = {},
    navigationCommand: AgentEditorNavigationCommand? = null,
    onNavigationCommandHandled: (Long) -> Unit = {},
    formatRequest: Long? = null,
    onFormatRequestHandled: (Long) -> Unit = {},
    onFormatAvailabilityChange: (Boolean) -> Unit = {},
    onNavigate: ((AgentEditorNavigationAction, AgentEditorNavigationTarget) -> Unit)? = null,
    onPreviewDefinition: (suspend (AgentEditorNavigationTarget) -> DefinitionPreview)? = null,
    onRunTarget: ((File, Int?) -> Unit)? = null,
    onDebugTarget: ((File, Int?) -> Unit)? = null,
    breakpointStore: BreakpointStore? = null,
    executionPoint: StateFlow<ExecutionPoint?>? = null,
    modifier: Modifier = Modifier,
) {
    val vcsSnapshot by vcs.snapshot.collectAsState()
    val stateHolder = rememberSaveableStateHolder()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val gitBlameEnabledPaths = remember { mutableStateMapOf<String, Boolean>() }
    var contextMenuPath by remember { mutableStateOf<String?>(null) }
    val gitDialog = remember { AgentGitDialogController() }
    var pendingRevert by remember { mutableStateOf<AgentGitRevertRequest?>(null) }
    var isOpenTabsMenuExpanded by remember { mutableStateOf(false) }
    var openTabsFilter by remember { mutableStateOf("") }
    val activePath = tabs.activePath
    LaunchedEffect(activePath) { gitDialog.onActivePathChanged(activePath) }
    // A line opened from the Git dialog is revealed here, without going through the caller.
    val effectiveRevealRequest = gitDialog.revealRequest ?: revealRequest
    fun onEffectiveRevealHandled(id: Long, isRevealed: Boolean) {
        if (!gitDialog.onRevealHandled(id)) onRevealHandled(id, isRevealed)
    }
    val activeEditor = activePath?.let { remember(it) { AgentDocumentEditorRegistry.forFile(File(it)) } }
    var editorModes by remember { mutableStateOf<Map<String, AgentDocumentEditorMode>>(emptyMap()) }
    var searchRequest by remember(activePath) { mutableStateOf<AgentEditorSearchRequest?>(null) }
    val activeEditorMode = activePath?.let { path ->
        activeEditor?.let { editorModes[path] ?: it.defaultMode }
    }

    // Find only works in the text editor, so a Markdown preview switches to Edit.
    fun requestSearch(path: String, request: AgentEditorSearchRequest) {
        editorModes = editorModes + (path to AgentDocumentEditorMode.EDIT)
        searchRequest = request
    }
    LaunchedEffect(searchCommand?.id) {
        if (searchCommand != null) {
            onSearchCommandHandled(searchCommand.id)
            activePath?.let { requestSearch(it, searchCommand.request) }
        }
    }
    // Code navigation needs the caret, which only the text editor has; elsewhere the command is dropped.
    LaunchedEffect(navigationCommand?.id, activeEditorMode) {
        if (navigationCommand != null && activeEditorMode != AgentDocumentEditorMode.EDIT) {
            onNavigationCommandHandled(navigationCommand.id)
        }
    }
    val isActiveFileFormattable = remember(activePath) {
        activePath?.let { CodeLanguage.fromFileName(File(it).name)?.isFormattable } == true
    }
    // Formatting also needs the text editor; elsewhere the request is dropped.
    LaunchedEffect(formatRequest, activeEditorMode) {
        if (formatRequest != null && activeEditorMode != AgentDocumentEditorMode.EDIT) {
            onFormatRequestHandled(formatRequest)
        }
    }
    val currentOnFindAvailabilityChange by rememberUpdatedState(onFindAvailabilityChange)
    val currentOnFormatAvailabilityChange by rememberUpdatedState(onFormatAvailabilityChange)
    DisposableEffect(Unit) {
        onDispose {
            currentOnFindAvailabilityChange(false)
            currentOnFormatAvailabilityChange(false)
        }
    }

    /** Switches the active editor to its next mode (Markdown source ↔ preview); false when it has only one. */
    fun toggleActiveEditorMode(): Boolean {
        val path = activePath ?: return false
        val currentMode = activeEditorMode
        val nextMode = activeEditor?.run { modes.firstOrNull { it != currentMode } } ?: return false
        editorModes = editorModes + (path to nextMode)
        return true
    }
    val canToggleEditorMode = activeEditor != null && activeEditor.modes.size > 1
    val currentOnMarkdownPreviewAvailabilityChange by rememberUpdatedState(onMarkdownPreviewAvailabilityChange)
    LaunchedEffect(canToggleEditorMode) { currentOnMarkdownPreviewAvailabilityChange(canToggleEditorMode) }
    DisposableEffect(Unit) {
        onDispose { currentOnMarkdownPreviewAvailabilityChange(false) }
    }
    LaunchedEffect(markdownPreviewToggleRequest) {
        if (markdownPreviewToggleRequest != null) {
            onMarkdownPreviewToggleHandled(markdownPreviewToggleRequest)
            toggleActiveEditorMode()
        }
    }
    LaunchedEffect(activePath, activeEditorMode) {
        if (activeEditorMode != AgentDocumentEditorMode.EDIT) onCursorChange(null)
    }
    // A search result can only be selected in the text editor, so a Markdown preview switches to Edit.
    val pendingRevealPath = effectiveRevealRequest?.run { path.takeIf { it == activePath } }
    LaunchedEffect(effectiveRevealRequest?.id, pendingRevealPath) {
        if (pendingRevealPath != null &&
            activeEditor?.run { modes.contains(AgentDocumentEditorMode.EDIT) } == true &&
            activeEditorMode != AgentDocumentEditorMode.EDIT
        ) {
            editorModes = editorModes + (pendingRevealPath to AgentDocumentEditorMode.EDIT)
        }
    }
    var knownTabPaths by remember { mutableStateOf(tabs.paths.toSet()) }

    LaunchedEffect(tabs.paths) {
        val currentPaths = tabs.paths.toSet()
        (knownTabPaths - currentPaths).forEach(stateHolder::removeState)
        editorModes = editorModes.filterKeys { it in currentPaths }
        (gitBlameEnabledPaths.keys - currentPaths).forEach(gitBlameEnabledPaths::remove)
        knownTabPaths = currentPaths
    }

    fun selectTab(path: String) {
        scope.launch {
            if (activePath == null ||
                activePath == path ||
                AgentWorkspaceDocumentSessions.get(activePath).saveNow() == AgentWorkspaceSaveResult.SAVED
            ) {
                onSelectTab(path)
            }
        }
    }

    fun saveThenClose(paths: List<String>, onClosed: () -> Unit) {
        scope.launch {
            val unsavedPath = paths.distinct().firstOrNull { path ->
                AgentWorkspaceDocumentSessions.get(path).saveNow() != AgentWorkspaceSaveResult.SAVED
            }
            if (unsavedPath != null) {
                contextMenuPath = null
                onSelectTab(unsavedPath)
            } else {
                paths.forEach { path ->
                    AgentWorkspaceDocumentSessions.remove(path)
                    stateHolder.removeState(path)
                }
                onClosed()
            }
        }
    }

    fun closeTab(path: String) {
        saveThenClose(listOf(path)) {
            onCloseTab(path)
        }
    }

    fun closeOtherTabs(path: String) {
        saveThenClose(tabs.paths.filterNot { it == path }) {
            onCloseOthers(path)
        }
    }

    fun closeTabsToLeft(path: String) {
        val index = tabs.paths.indexOf(path)
        saveThenClose(if (index >= 0) tabs.paths.take(index) else emptyList()) {
            onCloseToLeft(path)
        }
    }

    fun closeTabsToRight(path: String) {
        val index = tabs.paths.indexOf(path)
        saveThenClose(if (index >= 0) tabs.paths.drop(index + 1) else emptyList()) {
            onCloseToRight(path)
        }
    }

    fun closeAllTabs() {
        saveThenClose(tabs.paths) {
            onCloseAll()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AppColors.contentSurfaceColor())
            .onPreviewKeyEvent { event ->
                event.type == KeyEventType.KeyDown &&
                    KeyMapManager.handleKeyEvent(event) == AppShortcut.TOGGLE_MARKDOWN_PREVIEW &&
                    toggleActiveEditorMode()
            },
    ) {
        if (tabs.paths.isNotEmpty()) {
            LaunchedEffect(activePath, tabs.paths) {
                val activeIndex = tabs.paths.indexOf(activePath)
                if (activeIndex >= 0) listState.animateScrollToItem(activeIndex)
            }

            val hasOverflow by remember(listState) {
                derivedStateOf { listState.canScrollBackward || listState.canScrollForward }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AppColors.contentSurfaceColor()),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(AGENT_COLUMN_HEADER_HEIGHT),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        state = listState,
                        userScrollEnabled = false,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        itemsIndexed(tabs.paths, key = { _, path -> path }) { index, path ->
                            val file = File(path)
                            val documentSession = remember(path) { AgentWorkspaceDocumentSessions.get(path) }
                            val document by documentSession.state.collectAsState()
                            val hasDuplicateName = tabs.paths.count { File(it).name == file.name } > 1
                            val title = if (hasDuplicateName) {
                                "${file.name} — ${file.parentFile?.name.orEmpty()}"
                            } else {
                                file.name
                            }
                            val isActive = path == activePath
                            val gitStatus = vcsSnapshot.statusOf(file.toPath().toAbsolutePath().normalize())
                            val interactionSource = remember(path) { MutableInteractionSource() }
                            val isHovered by interactionSource.collectIsHoveredAsState()

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box {
                                    themedTooltip(text = file.absolutePath) {
                                        Column(
                                            modifier = Modifier
                                                .widthIn(min = 104.dp, max = 240.dp)
                                                .height(AGENT_COLUMN_HEADER_HEIGHT)
                                                .background(
                                                    if (isActive) {
                                                        AppColors.contentSurfaceColor()
                                                    } else {
                                                        AppColors.surfaceColor(AppColors.Elevation.RAISED)
                                                    },
                                                )
                                                .hoverable(interactionSource)
                                                .onClick(
                                                    matcher = PointerMatcher.mouse(PointerButton.Primary),
                                                    onClick = { selectTab(path) },
                                                )
                                                .onClick(
                                                    matcher = PointerMatcher.mouse(PointerButton.Secondary),
                                                    onClick = { contextMenuPath = path },
                                                )
                                                .onClick(
                                                    matcher = PointerMatcher.mouse(PointerButton.Tertiary),
                                                    onClick = { closeTab(path) },
                                                )
                                                .pointerHoverIcon(PointerIcon.Hand),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(start = Spacing.small, end = Spacing.extraSmall),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                            ) {
                                                fileTypeIcon(
                                                    fileName = file.name,
                                                    size = 14.dp,
                                                )
                                                Text(
                                                    text = title,
                                                    style = AppTextStyles.caption,
                                                    color = gitStatusColor(gitStatus) ?: if (isActive) {
                                                        MaterialTheme.colorScheme.onSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                if (gitStatus != null) workspaceGitStatusBadge(gitStatus)
                                                if (document.isDirty || document.isSaving) {
                                                    themedTooltip(text = stringResource("agents.editor.unsaved")) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(6.dp)
                                                                .background(
                                                                    if (document.hasExternalChanges || document.saveError != null) {
                                                                        MaterialTheme.colorScheme.error
                                                                    } else {
                                                                        MaterialTheme.colorScheme.primary
                                                                    },
                                                                    CircleShape,
                                                                ),
                                                        )
                                                    }
                                                }
                                                if (isActive || isHovered) {
                                                    themedTooltip(text = stringResource("action.close")) {
                                                        IconButton(
                                                            onClick = { closeTab(path) },
                                                            modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                                                        ) {
                                                            Icon(
                                                                Icons.Default.Close,
                                                                contentDescription = stringResource("action.close"),
                                                                modifier = Modifier.size(14.dp),
                                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            )
                                                        }
                                                    }
                                                } else {
                                                    Spacer(Modifier.size(24.dp))
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(2.dp)
                                                    .background(
                                                        if (isActive) {
                                                            MaterialTheme.colorScheme.primary
                                                        } else {
                                                            Color.Transparent
                                                        },
                                                    ),
                                            )
                                        }
                                    }
                                    AppComponents.dropdownMenu(
                                        expanded = contextMenuPath == path,
                                        onDismissRequest = { contextMenuPath = null },
                                    ) {
                                        AppComponents.menuItem(
                                            text = { Text(stringResource("action.close")) },
                                            onClick = {
                                                contextMenuPath = null
                                                closeTab(path)
                                            },
                                            colors = AppColors.menuItemColors(),
                                        )
                                        AppComponents.menuItem(
                                            text = { Text(stringResource("agents.editor.tab.close.others")) },
                                            onClick = {
                                                contextMenuPath = null
                                                closeOtherTabs(path)
                                            },
                                            enabled = tabs.paths.size > 1,
                                            colors = AppColors.menuItemColors(),
                                        )
                                        AppComponents.menuItem(
                                            text = { Text(stringResource("agents.editor.tab.close.left")) },
                                            onClick = {
                                                contextMenuPath = null
                                                closeTabsToLeft(path)
                                            },
                                            enabled = tabs.paths.indexOf(path) > 0,
                                            colors = AppColors.menuItemColors(),
                                        )
                                        AppComponents.menuItem(
                                            text = { Text(stringResource("agents.editor.tab.close.right")) },
                                            onClick = {
                                                contextMenuPath = null
                                                closeTabsToRight(path)
                                            },
                                            enabled = tabs.paths.lastIndexOf(path) < tabs.paths.lastIndex,
                                            colors = AppColors.menuItemColors(),
                                        )
                                        AppComponents.menuItem(
                                            text = { Text(stringResource("agents.editor.tab.close.all")) },
                                            onClick = {
                                                contextMenuPath = null
                                                closeAllTabs()
                                            },
                                            colors = AppColors.menuItemColors(),
                                        )
                                    }
                                }
                                if (index < tabs.paths.lastIndex) {
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .height(20.dp)
                                            .background(MaterialTheme.colorScheme.outlineVariant),
                                    )
                                }
                            }
                        }
                    }

                    if (hasOverflow) {
                        tabStripNavButton(
                            icon = Icons.Default.ChevronLeft,
                            label = stringResource("agents.editor.tabs.scroll.left"),
                            enabled = listState.canScrollBackward,
                            onClick = {
                                scope.launch {
                                    listState.animateScrollToItem((listState.firstVisibleItemIndex - 1).coerceAtLeast(0))
                                }
                            },
                        )
                        tabStripNavButton(
                            icon = Icons.Default.ChevronRight,
                            label = stringResource("agents.editor.tabs.scroll.right"),
                            enabled = listState.canScrollForward,
                            onClick = {
                                scope.launch {
                                    val lastIndex = listState.layoutInfo.totalItemsCount - 1
                                    listState.animateScrollToItem((listState.firstVisibleItemIndex + 1).coerceAtMost(lastIndex))
                                }
                            },
                        )
                        Box {
                            IconButton(
                                onClick = {
                                    isOpenTabsMenuExpanded = true
                                    openTabsFilter = ""
                                },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = stringResource("agents.editor.tabs.open"),
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            AppComponents.dropdownMenu(
                                expanded = isOpenTabsMenuExpanded,
                                onDismissRequest = { isOpenTabsMenuExpanded = false },
                                modifier = Modifier.width(360.dp),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = stringResource("agents.editor.tabs.open"),
                                        style = AppTextStyles.fieldLabel,
                                        modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
                                    )
                                    if (tabs.paths.size > 8) {
                                        OutlinedTextField(
                                            value = openTabsFilter,
                                            onValueChange = { openTabsFilter = it },
                                            placeholder = { Text(stringResource("agents.editor.tabs.filter")) },
                                            leadingIcon = {
                                                Icon(Icons.Default.Search, contentDescription = null)
                                            },
                                            singleLine = true,
                                            colors = AppColors.outlinedTextFieldColors(),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                                        )
                                    }
                                    val filteredPaths = tabs.paths.filter { path ->
                                        val file = File(path)
                                        val relativePath = file.relativeTo(workDir).invariantSeparatorsPath
                                        openTabsFilter.isBlank() ||
                                            file.name.contains(openTabsFilter, ignoreCase = true) ||
                                            relativePath.contains(openTabsFilter, ignoreCase = true)
                                    }
                                    if (filteredPaths.isEmpty()) {
                                        Text(
                                            text = stringResource("agents.editor.tabs.no.results"),
                                            style = AppTextStyles.caption,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(Spacing.medium),
                                        )
                                    } else {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 320.dp)
                                                .verticalScroll(rememberScrollState()),
                                        ) {
                                            filteredPaths.forEach { path ->
                                                key(path) {
                                                    val file = File(path)
                                                    val documentSession = remember(path) {
                                                        AgentWorkspaceDocumentSessions.get(path)
                                                    }
                                                    val document by documentSession.state.collectAsState()
                                                    val isActive = path == activePath
                                                    val gitStatus = vcsSnapshot.statusOf(file.toPath().toAbsolutePath().normalize())
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(4.dp))
                                                            .background(
                                                                if (isActive) {
                                                                    MaterialTheme.colorScheme.primaryContainer
                                                                } else {
                                                                    Color.Transparent
                                                                },
                                                            )
                                                            .clickable {
                                                                isOpenTabsMenuExpanded = false
                                                                selectTab(path)
                                                            }
                                                            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                                    ) {
                                                        fileTypeIcon(fileName = file.name, size = 14.dp)
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            overflowTooltipText(
                                                                text = file.name,
                                                                style = AppTextStyles.caption,
                                                                color = gitStatusColor(gitStatus) ?: MaterialTheme.colorScheme.onSurface,
                                                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            overflowTooltipText(
                                                                text = file.relativeTo(workDir).invariantSeparatorsPath,
                                                                style = AppTextStyles.hint,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                        }
                                                        if (gitStatus != null) workspaceGitStatusBadge(gitStatus)
                                                        when {
                                                            document.isDirty || document.isSaving -> Box(
                                                                modifier = Modifier
                                                                    .size(6.dp)
                                                                    .background(
                                                                        if (document.hasExternalChanges || document.saveError != null) {
                                                                            MaterialTheme.colorScheme.error
                                                                        } else {
                                                                            MaterialTheme.colorScheme.primary
                                                                        },
                                                                        CircleShape,
                                                                    ),
                                                            )

                                                            isActive -> Icon(
                                                                Icons.Default.Check,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(14.dp),
                                                                tint = MaterialTheme.colorScheme.primary,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (activeEditor != null && activeEditor.modes.size > 1 && activeEditorMode != null) {
                        activeEditor.modes.forEach { mode ->
                            editorModeButton(
                                mode = mode,
                                isSelected = mode == activeEditorMode,
                                onClick = {
                                    editorModes = editorModes + (activePath to mode)
                                },
                            )
                        }
                    }
                }
                HorizontalDivider(color = AppColors.codeBlockBorderColor())
            }
        }

        if (activePath == null) {
            LaunchedEffect(Unit) {
                currentOnFindAvailabilityChange(false)
                currentOnFormatAvailabilityChange(false)
            }
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.AutoMirrored.Filled.InsertDriveFile,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = AppColors.tertiaryIconColor(),
                    )
                    Spacer(Modifier.size(Spacing.small))
                    Text(
                        text = stringResource("agents.editor.empty"),
                        style = AppTextStyles.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            val activeFile = File(activePath)
            val displayPath = activeFile.relativeTo(workDir).invariantSeparatorsPath
            val documentSession = remember(activePath) { AgentWorkspaceDocumentSessions.get(activePath) }
            val activeDocument by documentSession.state.collectAsState()
            // Files too large to edit open in a read-only preview without a find bar.
            val canFind = activeDocument.isLoaded && activeDocument.isEditable && activeDocument.loadError == null
            LaunchedEffect(canFind) { currentOnFindAvailabilityChange(canFind) }
            val canFormat = canFind && activeEditorMode == AgentDocumentEditorMode.EDIT && isActiveFileFormattable
            LaunchedEffect(canFormat) { currentOnFormatAvailabilityChange(canFormat) }
            LaunchedEffect(vcs, activePath, activeDocument.text, activeDocument.isLoaded, activeDocument.isDirty, activeDocument.isSaving) {
                if (activeDocument.isLoaded && !activeDocument.isDirty && !activeDocument.isSaving) {
                    vcs.markStale(listOf(activeFile.toPath()))
                }
            }
            val gitDiff = rememberGitFileDiff(
                vcs = vcs,
                snapshot = vcsSnapshot,
                path = activePath,
                displayPath = displayPath,
                text = activeDocument.text,
                isDirty = activeDocument.isDirty || activeDocument.isSaving,
            )
            val readyDiff = (gitDiff as? AgentGitFileDiff.Ready)
                ?.takeIf { it.result.patch.isNotEmpty() }
            val changesSnapshot = readyDiff?.let { AgentGitChangesSnapshot(it.result, it.baseline, documentSession) }
            val historyRepoRoot = gitHistoryRepo(activeFile, vcs, vcsSnapshot)?.root
            fun openChanges(changes: AgentGitChangesSnapshot) {
                gitDialog.open(
                    AgentGitDialogRequest(
                        path = activePath,
                        displayPath = displayPath,
                        view = AgentGitDialogView.Changes,
                        changes = changes,
                        repoRoot = historyRepoRoot,
                    ),
                )
            }
            changesRequest?.takeIf { it.path == activePath }?.let { request ->
                agentEditorChangesRequestEffect(
                    request = request,
                    outcome = agentGitChangesOutcome(gitDiff, activeDocument.isLoaded, activeDocument.text),
                    onOpen = { changesSnapshot?.let(::openChanges) },
                    onHandled = onChangesRequestHandled,
                )
            }
            val isGitBlameEnabled = gitBlameEnabledPaths[activePath] == true
            val gitBlame = rememberGitBlame(
                vcs = vcs,
                snapshot = vcsSnapshot,
                path = activePath,
                contents = activeDocument.text,
                enabled = isGitBlameEnabled,
            )
            val editor = activeEditor ?: error("No document editor registered for ${activeFile.extension}")
            stateHolder.SaveableStateProvider(activePath) {
                editor.content(
                    context = AgentDocumentEditorContext(
                        path = activePath,
                        displayName = displayPath,
                        session = documentSession,
                        mode = activeEditorMode ?: editor.defaultMode,
                        searchRequest = searchRequest,
                        onSearchRequestHandled = { searchRequest = null },
                        onCursorChange = onCursorChange,
                        onAddSelectionToAgent = onAddSelectionToAgent,
                        onAddFileToAgent = if (onAddFileToAgent != null) {
                            { onAddFileToAgent(activeFile) }
                        } else {
                            null
                        },
                        canAddFileToAgent = canAddFileToAgent,
                        onOpenTerminal = if (onOpenTerminal != null) {
                            { activeFile.parentFile?.let(onOpenTerminal) }
                        } else {
                            null
                        },
                        lineChanges = gitDiff.lineChanges,
                        isGitBlameEnabled = isGitBlameEnabled,
                        gitBlame = gitBlame,
                        onToggleGitBlame = if (vcs === NoOpWorkspaceVcsStatusProvider) {
                            null
                        } else {
                            { gitBlameEnabledPaths[activePath] = !isGitBlameEnabled }
                        },
                        onOpenGitCommit = { ref ->
                            gitDialog.open(
                                AgentGitDialogRequest(
                                    path = activePath,
                                    displayPath = displayPath,
                                    view = AgentGitDialogView.History(initialCommit = ref),
                                    changes = changesSnapshot,
                                    repoRoot = historyRepoRoot ?: ref.repoRoot,
                                ),
                            )
                        },
                        onShowGitHistory = historyRepoRoot?.let { repoRoot ->
                            {
                                gitDialog.open(
                                    AgentGitDialogRequest(
                                        path = activePath,
                                        displayPath = displayPath,
                                        view = AgentGitDialogView.History(),
                                        changes = changesSnapshot,
                                        repoRoot = repoRoot,
                                    ),
                                )
                            }
                        },
                        onCompareWithHead = changesSnapshot?.let { changes -> { openChanges(changes) } },
                        onRevertToHead = if (readyDiff != null) {
                            {
                                pendingRevert = AgentGitRevertRequest(displayPath, documentSession, readyDiff.baseline)
                            }
                        } else {
                            null
                        },
                        onAddDiffToAgent = if (readyDiff != null && onAddPatchToAgent != null) {
                            {
                                onAddPatchToAgent(AgentAttachment.patch(displayPath, readyDiff.result.patch))
                            }
                        } else {
                            null
                        },
                        canAddDiffToAgent = canAddPatchToAgent(displayPath),
                        revealRequest = effectiveRevealRequest?.takeIf { it.path == activePath },
                        onRevealHandled = ::onEffectiveRevealHandled,
                        onOpenSearch = { request -> requestSearch(activePath, request) },
                        navigationCommand = navigationCommand,
                        onNavigationCommandHandled = onNavigationCommandHandled,
                        formatRequest = formatRequest,
                        onFormatRequestHandled = onFormatRequestHandled,
                        onNavigate = onNavigate,
                        onPreviewDefinition = onPreviewDefinition,
                        onRunTarget = onRunTarget,
                        onDebugTarget = onDebugTarget,
                        breakpoints = breakpointStore,
                        executionPoint = executionPoint,
                    ),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        gitDialog.visibleRequest(activePath)?.let { dialog ->
            val dialogFile = File(dialog.path)
            agentGitDialog(
                request = dialog,
                vcs = vcs,
                headOid = dialog.repoRoot?.let { vcsSnapshot.repos[it]?.headOid },
                canAddToAgent = canAddPatchToAgent(dialog.displayPath),
                onAddToAgent = { changes ->
                    val wasAdded = onAddPatchToAgent?.invoke(
                        AgentAttachment.patch(dialog.displayPath, changes.diff.patch),
                    ) == true
                    if (wasAdded) gitDialog.close()
                    wasAdded
                },
                onRequestRevert = { changes ->
                    gitDialog.close()
                    pendingRevert = AgentGitRevertRequest(dialog.displayPath, changes.session, changes.baseline)
                },
                onOpenLine = gitDialog::openLine,
                onOpenCommitInTerminal = { repoRoot, commit ->
                    gitDialog.close()
                    onRunInTerminal(
                        repoRoot.toFile(),
                        gitShowCommand(commit.id),
                        LocalizationManager.getString("agents.editor.gitBlame.terminalTitle", commit.id.take(8)),
                    )
                },
                onOpenHistoryInTerminal = if (vcs === NoOpWorkspaceVcsStatusProvider) {
                    null
                } else {
                    {
                        gitDialog.close()
                        onRunInTerminal(
                            dialogFile.parentFile ?: dialogFile,
                            gitFileHistoryCommand(dialogFile.name),
                            LocalizationManager.getString("agents.editor.gitHistory.terminalTitle", dialogFile.name),
                        )
                    }
                },
                onDismiss = gitDialog::close,
            )
        }
        pendingRevert?.let { request ->
            val document by request.session.state.collectAsState()
            val isConflict = document.hasExternalChanges || request.isConflicted
            agentGitRevertConfirmationDialog(
                filePath = request.filePath,
                isExternalChange = isConflict,
                onConfirm = {
                    if (isConflict) {
                        pendingRevert = null
                    } else if (request.session.replaceTextFromHead(request.baseline)) {
                        pendingRevert = null
                    } else {
                        pendingRevert = request.copy(isConflicted = true)
                    }
                },
                onDismiss = { pendingRevert = null },
            )
        }
    }
}

private data class AgentGitRevertRequest(
    val filePath: String,
    val session: AgentWorkspaceDocumentSession,
    val baseline: String,
    val isConflicted: Boolean = false,
)

private val GIT_NO_HISTORY_STATUSES = setOf(VcsFileStatus.UNTRACKED, VcsFileStatus.ADDED)

/** The repository whose history [file] has: null for an untracked or newly added file, or a repository without commits. */
private fun gitHistoryRepo(
    file: File,
    vcs: WorkspaceVcsStatusProvider,
    snapshot: VcsStatusSnapshot,
): VcsRepoInfo? {
    if (vcs === NoOpWorkspaceVcsStatusProvider) return null

    val path = file.toPath().toAbsolutePath().normalize()
    if (snapshot.statusOf(path) in GIT_NO_HISTORY_STATUSES) return null
    return snapshot.repos.values
        .filter { path.startsWith(it.root) }
        .maxByOrNull { it.root.nameCount }
        ?.takeIf { it.headOid != null }
}

@Composable
private fun editorModeButton(
    mode: AgentDocumentEditorMode,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(mode.labelKey)
    themedTooltip(text = label) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(32.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { selected = isSelected },
        ) {
            Icon(
                imageVector = mode.icon,
                contentDescription = label,
                modifier = Modifier.size(18.dp),
                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun tabStripNavButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    themedTooltip(text = label) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                icon,
                contentDescription = label,
                modifier = Modifier.size(18.dp),
                tint = if (enabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                },
            )
        }
    }
}
