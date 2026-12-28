/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Commit
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.core.vcs.WorkspaceVcsRepository
import io.askimo.ui.agent.git.state.AgentGitRepoAction
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.state.AgentGitRepoView
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.Spacing
import java.nio.file.Path

/**
 * A divider and the `Git ▸` item of a folder's context menu, once the folder's repository is known.
 * Nothing shows for a folder outside a repository. Every item calls [onDismissMenu] to close the
 * context menu before it acts.
 */
@Composable
internal fun workspaceGitMenuSection(
    target: WorkspaceGitMenuTarget,
    onCopy: (String) -> Unit,
    onDismissMenu: () -> Unit,
) {
    val knownRoot = target.repo?.root
    val repoRoot by produceState(knownRoot, target.folder, knownRoot, target.repository) {
        value = knownRoot ?: target.repository.repoRootFor(target.folder)
    }
    val root = repoRoot ?: return
    // Only the snapshot knows the branch and whether there are commits; a looked-up repository has neither yet.
    val repo = target.repo?.takeIf { it.root == root }
    var isSubmenuVisible by remember { mutableStateOf(false) }
    var itemWidth by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    HorizontalDivider()
    Box {
        DropdownMenuItem(
            text = { Text(stringResource("agents.workspace.git.menu")) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.CallSplit, null, modifier = Modifier.size(16.dp)) },
            trailingIcon = { Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(16.dp)) },
            onClick = { isSubmenuVisible = !isSubmenuVisible },
            modifier = Modifier
                .pointerHoverIcon(PointerIcon.Hand)
                .onGloballyPositioned { coordinates -> itemWidth = with(density) { coordinates.size.width.toDp() } },
        )
        if (isSubmenuVisible) {
            Box(modifier = Modifier.offset(x = itemWidth, y = -Spacing.small)) {
                AppComponents.dropdownMenu(expanded = true, onDismissRequest = { isSubmenuVisible = false }) {
                    fun act(action: () -> Unit) {
                        isSubmenuVisible = false
                        onDismissMenu()
                        action()
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.repository", Icons.Default.AccountTree) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root)) }
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.branchCommits", Icons.Default.Commit) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, view = AgentGitRepoView.COMMITS)) }
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.compareWithBase", Icons.AutoMirrored.Filled.CompareArrows) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, view = AgentGitRepoView.COMPARE)) }
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.uncommitted", Icons.Default.Difference) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, view = AgentGitRepoView.CHANGES)) }
                    }
                    val isRoot = target.folder == root
                    val historyKey = if (isRoot) "agents.workspace.git.menu.repoHistory" else "agents.workspace.git.menu.folderHistory"
                    workspaceGitMenuItem(historyKey, Icons.Default.History) {
                        val folder = target.folder.takeUnless { isRoot }
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, folder = folder, view = AgentGitRepoView.HISTORY)) }
                    }
                    val branch = repo?.branch
                    val onShowBranchLog = target.onShowBranchLog?.takeIf { repo?.headOid != null }
                    if (branch != null || onShowBranchLog != null) HorizontalDivider()
                    if (branch != null) {
                        workspaceGitMenuItem("agents.workspace.git.menu.copyBranch", Icons.Default.ContentCopy) {
                            act { onCopy(branch) }
                        }
                    }
                    if (onShowBranchLog != null) {
                        workspaceGitMenuItem("agents.workspace.git.menu.branchLogInTerminal", Icons.Default.Terminal) {
                            act { onShowBranchLog(root) }
                        }
                    }
                    HorizontalDivider()
                    workspaceGitMenuItem("agents.workspace.git.menu.fetch", Icons.Default.CloudDownload) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.FETCH)) }
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.pull", Icons.Default.Download) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.PULL)) }
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.push", Icons.Default.Upload) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.PUSH)) }
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.switchBranch", Icons.AutoMirrored.Filled.AltRoute) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.SWITCH_BRANCH)) }
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.newBranch", Icons.Default.Add) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.NEW_BRANCH)) }
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.stash", Icons.Default.Inventory2) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.STASH)) }
                    }
                    workspaceGitMenuItem("agents.workspace.git.menu.commit", Icons.Default.Check) {
                        act { target.onOpenRepository(AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.COMMIT)) }
                    }
                }
            }
        }
    }
}

/**
 * What the `Git ▸` submenu of the folder at [folder] needs. [repo] is the snapshot's repository that
 * contains the folder; when the snapshot does not know one yet, [repository] looks it up.
 */
internal data class WorkspaceGitMenuTarget(
    val folder: Path,
    val repo: VcsRepoInfo?,
    val repository: WorkspaceVcsRepository,
    val onOpenRepository: (AgentGitRepoDialogRequest) -> Unit,
    val onShowBranchLog: ((repoRoot: Path) -> Unit)?,
)

@Composable
private fun workspaceGitMenuItem(labelKey: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(labelKey)) },
        leadingIcon = { Icon(icon, null, modifier = Modifier.size(16.dp)) },
        onClick = onClick,
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
    )
}
