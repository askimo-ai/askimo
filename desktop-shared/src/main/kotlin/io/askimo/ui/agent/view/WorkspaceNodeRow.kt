/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import io.askimo.core.run.RunService
import io.askimo.core.run.RunTarget
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.ui.agent.git.model.WorkspaceGitDecoration
import io.askimo.ui.agent.git.view.WorkspaceGitMenuTarget
import io.askimo.ui.agent.git.view.gitNameColor
import io.askimo.ui.agent.git.view.workspaceGitMenuSection
import io.askimo.ui.agent.git.view.workspaceGitRowLabel
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText
import io.askimo.ui.util.Platform
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

/** What one row of the workspace tree shows. */
@Immutable
internal data class WorkspaceRowModel(
    val node: WorkspaceNode,
    val depth: Int,
    val isInsideHiddenFolder: Boolean = false,
    val isExpanded: Boolean,
    val isWorkspaceRoot: Boolean,
    val isSelected: Boolean,
    val isMultiSelected: Boolean,
    val selectedCount: Int,
    val isRenaming: Boolean,
    /** The rename field's text while [isRenaming], otherwise null. */
    val renameField: TextFieldState?,
    val gitDecoration: WorkspaceGitDecoration,
    val gitMenu: WorkspaceGitMenuTarget?,
)

/** What a row can ask for. Shared by every row of a tree, so a row stays unchanged when only another row changes. */
@Immutable
internal class WorkspaceRowActions(
    val onToggleExpand: (String) -> Unit,
    val onPress: (WorkspaceNode) -> Unit,
    val onSelect: (WorkspaceNode, WorkspaceClickKind) -> Unit,
    val onStartRename: (WorkspaceNode) -> Unit,
    val onConfirmRename: (WorkspaceNode) -> Unit,
    val onCancelRename: () -> Unit,
    val onRequestDelete: (WorkspaceNode) -> Unit,
    val onDuplicate: (WorkspaceFileNode) -> Unit,
    val onNewFileHere: (File) -> Unit,
    val onNewSubfolderHere: (File) -> Unit,
    val onOpenTerminal: (File) -> Unit,
    val onFindInFolder: ((File) -> Unit)?,
    val onRunTarget: ((File) -> Unit)?,
    val onDebugTarget: ((File) -> Unit)?,
    val onBranchClick: ((VcsRepoInfo) -> Unit)?,
)

// ── Node row ──────────────────────────────────────────────────────────────────

@Composable
internal fun workspaceNodeRow(model: WorkspaceRowModel, actions: WorkspaceRowActions) {
    var isContextMenuVisible by remember { mutableStateOf(false) }
    val renameFocusRequester = remember { FocusRequester() }
    val interactions = rememberWorkspaceRowInteractions(model, actions) { isContextMenuVisible = true }

    LaunchedEffect(model.isRenaming) {
        if (model.isRenaming) renameFocusRequester.requestFocus()
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (model.isSelected || model.isMultiSelected) {
                        AppColors.surfaceColor(AppColors.Elevation.SELECTED)
                    } else {
                        Color.Transparent
                    },
                    RoundedCornerShape(4.dp),
                )
                .then(interactions)
                .padding(start = (model.depth * 14 + 8).dp, top = Spacing.micro, bottom = Spacing.micro, end = Spacing.small)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { selected = model.isSelected || model.isMultiSelected }
                .testTag("workspace-node:${model.node.file.absolutePath}"),
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            workspaceNodeIcons(model.node, model.isExpanded, model.isInsideHiddenFolder)
            if (model.isRenaming && model.renameField != null) {
                workspaceRenameField(model.node, model.renameField, actions, renameFocusRequester, model.isInsideHiddenFolder)
                workspaceRenameButtons(model.node, actions)
            } else {
                workspaceRowLabel(model.node, model.gitDecoration, actions.onBranchClick, model.isInsideHiddenFolder)
            }
        }

        workspaceRowContextMenu(
            model = model,
            actions = actions,
            isVisible = isContextMenuVisible && !model.isRenaming,
            onDismiss = { isContextMenuVisible = false },
        )
    }
}

// ── Row interactions ──────────────────────────────────────────────────────────

private fun PointerKeyboardModifiers.hasSelectionModifier(): Boolean = isCtrlPressed || isMetaPressed || isShiftPressed

private fun PointerEvent.isPlainPrimaryPress(): Boolean = type == PointerEventType.Press && buttons.isPrimaryPressed && !keyboardModifiers.hasSelectionModifier()

/** Highlights the row on press, like VS Code and IntelliJ; the click still runs on release. */
private fun Modifier.workspacePressHighlight(node: WorkspaceNode, onPress: () -> Unit): Modifier = pointerInput(node) {
    awaitPointerEventScope {
        while (true) {
            if (awaitPointerEvent(PointerEventPass.Initial).isPlainPrimaryPress()) onPress()
        }
    }
}

/**
 * Plain click selects one item; Cmd/Ctrl+Click toggles it in the multi-selection; Shift+Click selects the range
 * from the last selected item; right-click opens the context menu. All share [interactionSource]: without an
 * explicit source `Modifier.onClick` resets its gesture detector on every recomposition, dropping a click whose
 * press already changed the selection.
 */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.workspaceRowClicks(
    interactionSource: MutableInteractionSource,
    onClick: () -> Unit,
    onToggleClick: () -> Unit,
    onRangeClick: () -> Unit,
    onContextClick: () -> Unit,
): Modifier {
    val primary = PointerMatcher.mouse(PointerButton.Primary)
    return this
        .onClick(
            interactionSource = interactionSource,
            matcher = primary,
            keyboardModifiers = { !hasSelectionModifier() },
            onClick = onClick,
        )
        .onClick(
            interactionSource = interactionSource,
            matcher = primary,
            keyboardModifiers = { isCtrlPressed || isMetaPressed },
            onClick = onToggleClick,
        )
        .onClick(
            interactionSource = interactionSource,
            matcher = primary,
            keyboardModifiers = { isShiftPressed },
            onClick = onRangeClick,
        )
        .onClick(
            interactionSource = interactionSource,
            matcher = PointerMatcher.mouse(PointerButton.Secondary),
            onClick = onContextClick,
        )
}

/** The press and click handling of a row; a row being renamed ignores the pointer. */
@Composable
private fun rememberWorkspaceRowInteractions(
    model: WorkspaceRowModel,
    actions: WorkspaceRowActions,
    onContextClick: () -> Unit,
): Modifier {
    val node = model.node
    val interactionSource = remember { MutableInteractionSource() }
    val currentOnPress by rememberUpdatedState(actions.onPress)
    if (model.isRenaming) return Modifier
    return Modifier
        .workspacePressHighlight(node) { currentOnPress(node) }
        .workspaceRowClicks(
            interactionSource = interactionSource,
            onClick = {
                actions.onSelect(node, WorkspaceClickKind.SINGLE)
                if (node is WorkspaceFolderNode) actions.onToggleExpand(node.file.absolutePath)
            },
            onToggleClick = { actions.onSelect(node, WorkspaceClickKind.TOGGLE) },
            onRangeClick = { actions.onSelect(node, WorkspaceClickKind.RANGE) },
            onContextClick = onContextClick,
        )
}

// ── Row content ───────────────────────────────────────────────────────────────

private val versionControlFolders = setOf(".git", ".svn", ".hg", ".github", ".gitlab")
private val aiFolders = setOf(
    ".agents",
    ".aider",
    ".amazonq",
    ".claude",
    ".codex",
    ".copilot",
    ".continue",
    ".cursor",
    ".factory",
    ".gemini",
    ".junie",
    ".kiro",
    ".opencode",
    ".openhands",
    ".qodo",
    ".roo",
    ".trae",
    ".windsurf",
)
private val ideFolders = setOf(".eclipse", ".fleet", ".idea", ".vscode", ".vs", ".zed", ".settings", ".metadata")
private val buildFolders = setOf(
    ".aws-sam",
    ".bloop",
    ".bsp",
    ".build",
    ".bundle",
    ".cargo",
    ".circleci",
    ".dart_tool",
    ".devcontainer",
    ".docker",
    ".dotnet",
    ".firebase",
    ".gradle",
    ".mvn",
    ".netlify",
    ".nuget",
    ".phpunit.cache",
    ".ruby-lsp",
    ".rustup",
    ".serverless",
    ".swiftpm",
    ".terraform",
    ".vercel",
    ".buildkite",
)
private val cacheFolders = setOf(
    ".angular",
    ".astro",
    ".cache",
    ".dbt",
    ".ipynb_checkpoints",
    ".mypy_cache",
    ".next",
    ".npm",
    ".nuxt",
    ".parcel-cache",
    ".pnpm-store",
    ".pnp",
    ".pytest_cache",
    ".pytype",
    ".ruff_cache",
    ".sass-cache",
    ".sqlfluff",
    ".svelte-kit",
    ".tox",
    ".turbo",
    ".venv",
    ".vite",
    ".yarn",
    ".yardoc",
)

internal fun workspaceFolderIcon(fileName: String, isExpanded: Boolean): ImageVector {
    val name = fileName.lowercase()
    return when (name) {
        in versionControlFolders -> Icons.Default.AccountTree
        in aiFolders -> Icons.Default.SmartToy
        in ideFolders -> Icons.Default.Settings
        in buildFolders -> Icons.Default.Build
        in cacheFolders -> Icons.Default.Storage
        else -> if (isExpanded) Icons.Default.FolderOpen else Icons.Default.Folder
    }
}

internal fun isHiddenWorkspaceFolder(node: WorkspaceNode): Boolean = node is WorkspaceFolderNode && node.file.name.startsWith('.')

internal fun workspaceNodeLabelColor(
    node: WorkspaceNode,
    gitColor: Color?,
    hiddenColor: Color,
    defaultColor: Color,
    isInsideHiddenFolder: Boolean = false,
): Color = gitColor ?: if (isHiddenWorkspaceFolder(node) || isInsideHiddenFolder) hiddenColor else defaultColor

@Composable
private fun workspaceNodeIcons(node: WorkspaceNode, isExpanded: Boolean, isInsideHiddenFolder: Boolean) {
    when (node) {
        is WorkspaceFolderNode -> {
            Icon(
                if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = AppColors.secondaryIconColor(),
                modifier = Modifier.size(14.dp),
            )
            Icon(
                workspaceFolderIcon(node.file.name, isExpanded),
                contentDescription = null,
                tint = if (isHiddenWorkspaceFolder(node) || isInsideHiddenFolder) {
                    AppColors.tertiaryIconColor()
                } else {
                    AppColors.secondaryIconColor()
                },
                modifier = Modifier.size(16.dp),
            )
        }

        is WorkspaceFileNode -> {
            Spacer(Modifier.size(14.dp))
            fileTypeIcon(
                fileName = node.file.name,
                size = 14.dp,
            )
        }
    }
}

@Composable
private fun RowScope.workspaceRowLabel(
    node: WorkspaceNode,
    decoration: WorkspaceGitDecoration,
    onBranchClick: ((VcsRepoInfo) -> Unit)?,
    isInsideHiddenFolder: Boolean,
) {
    workspaceGitRowLabel(
        decoration = decoration,
        modifier = Modifier.weight(1f),
        onBranchClick = onBranchClick,
    ) {
        overflowTooltipText(
            text = node.displayName,
            fontWeight = FontWeight.Normal,
            color = workspaceNodeLabelColor(
                node = node,
                gitColor = gitNameColor(decoration),
                hiddenColor = MaterialTheme.colorScheme.onSurfaceVariant,
                defaultColor = MaterialTheme.colorScheme.onSurface,
                isInsideHiddenFolder = isInsideHiddenFolder,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** The inline rename field: Enter confirms and Escape cancels. */
@Composable
private fun RowScope.workspaceRenameField(
    node: WorkspaceNode,
    state: TextFieldState,
    actions: WorkspaceRowActions,
    focusRequester: FocusRequester,
    isInsideHiddenFolder: Boolean,
) {
    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = AppTextStyles.body.copy(
            color = workspaceNodeLabelColor(
                node = node,
                gitColor = null,
                hiddenColor = MaterialTheme.colorScheme.onSurfaceVariant,
                defaultColor = MaterialTheme.colorScheme.onSurface,
                isInsideHiddenFolder = isInsideHiddenFolder,
            ),
            fontWeight = FontWeight.Normal,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier
            .weight(1f)
            .background(
                AppColors.surfaceColor(AppColors.Elevation.EMPHASIS),
                RoundedCornerShape(3.dp),
            )
            .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro)
            .focusRequester(focusRequester)
            .onImeAwarePreviewKeyEvent(state.composition) { event ->
                event.type == KeyEventType.KeyDown && when (event.key) {
                    Key.Enter -> {
                        actions.onConfirmRename(node)
                        true
                    }

                    Key.Escape -> {
                        actions.onCancelRename()
                        true
                    }

                    else -> false
                }
            },
    )
}

@Composable
private fun workspaceRenameButtons(node: WorkspaceNode, actions: WorkspaceRowActions) {
    IconButton(
        onClick = { actions.onConfirmRename(node) },
        modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            Icons.Default.DriveFileRenameOutline,
            contentDescription = stringResource("action.rename"),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(13.dp),
        )
    }
    IconButton(
        onClick = actions.onCancelRename,
        modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            Icons.Default.Close,
            contentDescription = stringResource("action.cancel"),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(12.dp),
        )
    }
}

// ── Context menu ──────────────────────────────────────────────────────────────

/** What the run items of a menu need, found only while the menu is open. */
private class WorkspaceMenuTargets(
    val fileTarget: State<RunTarget?>,
    val folderTests: State<RunTarget?>,
)

/** Detected when a file's or folder's menu opens; Run appears once it has a target and a build. */
@Composable
private fun rememberWorkspaceMenuTargets(
    node: WorkspaceNode,
    isMenuOpen: Boolean,
    actions: WorkspaceRowActions,
): WorkspaceMenuTargets {
    val hasRunOrDebug = actions.onRunTarget != null || actions.onDebugTarget != null
    val runFile = if (hasRunOrDebug && isMenuOpen) (node as? WorkspaceFileNode)?.file else null
    val fileTarget = produceState<RunTarget?>(null, runFile) {
        value = runFile?.let { findPrimaryRunTarget(it) }
    }
    val testFolder = if (actions.onRunTarget != null && isMenuOpen) (node as? WorkspaceFolderNode)?.file else null
    val folderTests = produceState<RunTarget?>(null, testFolder) {
        value = testFolder?.let { findTestFolderTarget(it) }
    }
    return WorkspaceMenuTargets(fileTarget, folderTests)
}

@Composable
private fun workspaceRowContextMenu(
    model: WorkspaceRowModel,
    actions: WorkspaceRowActions,
    isVisible: Boolean,
    onDismiss: () -> Unit,
) {
    val targets = rememberWorkspaceMenuTargets(model.node, isVisible, actions)
    dropdownMenu(
        expanded = isVisible,
        onDismissRequest = onDismiss,
        offset = DpOffset(x = 0.dp, y = 0.dp),
    ) {
        val node = model.node
        if (model.isMultiSelected && model.selectedCount > 1) {
            workspaceBulkMenu(model.selectedCount, node, actions, onDismiss)
        } else {
            when (node) {
                is WorkspaceFolderNode -> workspaceFolderMenu(node, model.isWorkspaceRoot, model.gitMenu, targets.folderTests.value, actions, onDismiss)
                is WorkspaceFileNode -> workspaceFileMenu(node, targets.fileTarget.value, actions, onDismiss)
            }
        }
    }
}

/** A menu item that runs [onClick] and then closes the menu. A destructive item is drawn in the error color. */
@Composable
private fun workspaceMenuItem(
    label: String,
    icon: ImageVector,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
) {
    val errorColor = MaterialTheme.colorScheme.error
    AppComponents.menuItem(
        text = { AppComponents.menuItemLabel(label, color = if (isDestructive) errorColor else Color.Unspecified) },
        leadingIcon = {
            if (isDestructive) {
                Icon(icon, null, modifier = Modifier.size(16.dp), tint = errorColor)
            } else {
                Icon(icon, null, modifier = Modifier.size(16.dp))
            }
        },
        onClick = {
            onClick()
            onDismiss()
        },
        modifier = modifier,
    )
}

/** The menu of a row inside the active multi-selection acts on the whole selection. */
@Composable
private fun workspaceBulkMenu(
    selectedCount: Int,
    node: WorkspaceNode,
    actions: WorkspaceRowActions,
    onDismiss: () -> Unit,
) {
    workspaceMenuItem(
        label = stringResource("agents.view.workspace.delete.selected", selectedCount.toString()),
        icon = Icons.Default.Delete,
        onDismiss = onDismiss,
        isDestructive = true,
    ) { actions.onRequestDelete(node) }
}

@Composable
private fun workspaceFolderMenu(
    node: WorkspaceFolderNode,
    isWorkspaceRoot: Boolean,
    gitMenu: WorkspaceGitMenuTarget?,
    folderTests: RunTarget?,
    actions: WorkspaceRowActions,
    onDismiss: () -> Unit,
) {
    val folder = node.file
    val runTarget = actions.onRunTarget
    if (runTarget != null && folderTests != null) {
        workspaceMenuItem(
            label = stringResource("menu.run.tests.in", folderTests.displayName),
            icon = Icons.Default.PlayArrow,
            onDismiss = onDismiss,
            modifier = Modifier.testTag("workspace-run-folder-tests"),
        ) { runTarget(folder) }
        HorizontalDivider()
    }
    workspaceMenuItem(stringResource("agents.view.workspace.new.file.here"), Icons.AutoMirrored.Filled.InsertDriveFile, onDismiss) {
        actions.onNewFileHere(folder)
    }
    workspaceMenuItem(stringResource("agents.view.workspace.new.subfolder"), Icons.Default.CreateNewFolder, onDismiss) {
        actions.onNewSubfolderHere(folder)
    }
    HorizontalDivider()
    if (!isWorkspaceRoot) {
        workspaceMenuItem(stringResource("action.rename"), Icons.Default.DriveFileRenameOutline, onDismiss) { actions.onStartRename(node) }
    }
    workspaceOpenInMenu(
        items = listOf(
            WorkspaceOpenInItem(fileManagerLabelKey(), Icons.Default.FolderOpen) {
                val _ = runCatching { Desktop.getDesktop().open(folder) }
            },
            WorkspaceOpenInItem("agents.view.workspace.open.in.terminal", Icons.Default.Terminal) {
                actions.onOpenTerminal(folder)
            },
        ),
        onDismissMenu = onDismiss,
    )
    workspaceMenuItem(stringResource("agents.view.workspace.copy.path"), Icons.Default.ContentCopy, onDismiss) {
        workspaceCopyToClipboard(folder.absolutePath)
    }
    actions.onFindInFolder?.let { findInFolder ->
        workspaceMenuItem(stringResource("agents.search.findInFolder"), Icons.Default.Search, onDismiss) { findInFolder(folder) }
    }
    gitMenu?.let { target ->
        workspaceGitMenuSection(
            target = target,
            onCopy = ::workspaceCopyToClipboard,
            onDismissMenu = onDismiss,
        )
    }
    if (!isWorkspaceRoot) {
        HorizontalDivider()
        workspaceMenuItem(stringResource("action.delete"), Icons.Default.Delete, onDismiss, isDestructive = true) {
            actions.onRequestDelete(node)
        }
    }
}

@Composable
private fun workspaceFileMenu(
    node: WorkspaceFileNode,
    target: RunTarget?,
    actions: WorkspaceRowActions,
    onDismiss: () -> Unit,
) {
    val file = node.file
    if (target != null) workspaceFileRunItems(file, target, actions, onDismiss)
    workspaceMenuItem(stringResource("action.rename"), Icons.Default.DriveFileRenameOutline, onDismiss) { actions.onStartRename(node) }
    workspaceMenuItem(stringResource("agents.view.workspace.duplicate"), Icons.Default.ContentCopy, onDismiss) { actions.onDuplicate(node) }
    HorizontalDivider()
    workspaceOpenInMenu(
        items = listOf(
            WorkspaceOpenInItem("agents.view.workspace.open.in.defaultApp", Icons.AutoMirrored.Filled.InsertDriveFile) {
                Platform.openWithDefaultApp(file)
            },
            // Selects the file in Finder or Explorer; Linux opens its folder.
            WorkspaceOpenInItem(fileManagerLabelKey(), Icons.Default.FolderOpen) {
                Platform.openInFileManager(file)
            },
            WorkspaceOpenInItem("agents.view.workspace.open.in.terminal", Icons.Default.Terminal) {
                file.parentFile?.let(actions.onOpenTerminal)
            },
        ),
        onDismissMenu = onDismiss,
    )
    workspaceMenuItem(stringResource("agents.view.workspace.copy.path"), Icons.Default.ContentCopy, onDismiss) {
        workspaceCopyToClipboard(file.absolutePath)
    }
    HorizontalDivider()
    workspaceMenuItem(stringResource("action.delete"), Icons.Default.Delete, onDismiss, isDestructive = true) {
        actions.onRequestDelete(node)
    }
}

/** Run and Debug for the file's primary [target], when it has one, then a divider. Debug needs a language that can debug. */
@Composable
private fun workspaceFileRunItems(
    file: File,
    target: RunTarget,
    actions: WorkspaceRowActions,
    onDismiss: () -> Unit,
) {
    val run = actions.onRunTarget
    val debug = actions.onDebugTarget?.takeIf { RunService.shared.supportsDebug(target.language) }
    if (run != null) {
        workspaceMenuItem(
            label = stringResource("menu.run.target", target.displayName),
            icon = Icons.Default.PlayArrow,
            onDismiss = onDismiss,
            modifier = Modifier.testTag("workspace-run-target"),
        ) { run(file) }
    }
    if (debug != null) {
        workspaceMenuItem(
            label = stringResource("menu.debug.target", target.displayName),
            icon = Icons.Default.BugReport,
            onDismiss = onDismiss,
            modifier = Modifier.testTag("workspace-debug-target"),
        ) { debug(file) }
    }
    if (run != null || debug != null) HorizontalDivider()
}

// ── Open In submenu ───────────────────────────────────────────────────────────

internal fun workspaceCopyToClipboard(text: String) {
    val _ = runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
}

/** The Open In item that names the system file manager: Finder on macOS, Explorer on Windows, File Manager elsewhere. */
internal fun fileManagerLabelKey(): String = when {
    Platform.isMac -> "agents.view.workspace.open.in.finder"
    Platform.isWindows -> "agents.view.workspace.open.in.explorer"
    else -> "agents.view.workspace.open.in.fileManager"
}

private class WorkspaceOpenInItem(
    val labelKey: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/**
 * The `Open In ▸` item of a workspace context menu, with [items] in its submenu. Each item closes the submenu and calls
 * [onDismissMenu] to close the context menu before it acts.
 */
@Composable
private fun workspaceOpenInMenu(
    items: List<WorkspaceOpenInItem>,
    onDismissMenu: () -> Unit,
) {
    var isSubmenuVisible by remember { mutableStateOf(false) }
    var itemWidth by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    Box {
        AppComponents.menuItem(
            text = { AppComponents.menuItemLabel(stringResource("agents.view.workspace.open.in")) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp)) },
            trailingIcon = { Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(16.dp)) },
            onClick = { isSubmenuVisible = !isSubmenuVisible },
            modifier = Modifier.onGloballyPositioned { coordinates -> itemWidth = with(density) { coordinates.size.width.toDp() } },
        )
        if (isSubmenuVisible) {
            Box(modifier = Modifier.offset(x = itemWidth, y = -Spacing.small)) {
                dropdownMenu(expanded = true, onDismissRequest = { isSubmenuVisible = false }) {
                    items.forEach { item ->
                        AppComponents.menuItem(
                            text = { AppComponents.menuItemLabel(stringResource(item.labelKey)) },
                            leadingIcon = { Icon(item.icon, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                isSubmenuVisible = false
                                onDismissMenu()
                                item.onClick()
                            },
                        )
                    }
                }
            }
        }
    }
}
