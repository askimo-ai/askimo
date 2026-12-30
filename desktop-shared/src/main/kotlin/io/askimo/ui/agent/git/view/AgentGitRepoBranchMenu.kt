/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.MoveUp
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsRef
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsTag
import io.askimo.ui.agent.git.action.GitBranchRename
import io.askimo.ui.agent.git.action.GitCherryPickRequest
import io.askimo.ui.agent.git.action.GitRebaseRequest
import io.askimo.ui.agent.git.action.GitResetRequest
import io.askimo.ui.agent.git.action.GitRevertRequest
import io.askimo.ui.agent.git.action.GitTagCreation
import io.askimo.ui.agent.git.action.GitTagDeletion
import io.askimo.ui.agent.git.action.GitTagPush
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.gitBranchDeletion
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.agent.git.model.gitInteractiveRebaseCommand
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppContextMenuItem

private const val GROUP_REMOTE = "remote"
private const val GROUP_SWITCH = "switch"
private const val GROUP_CHECKOUT = "checkout"
private const val GROUP_TAG = "tag"
private const val GROUP_REBASE = "rebase"
private const val GROUP_CHERRY_PICK = "cherryPick"
private const val GROUP_REVERT = "revert"
private const val GROUP_RESET = "reset"
private const val GROUP_RENAME = "rename"
private const val GROUP_COPY = "copy"
private const val GROUP_DELETE = "delete"

/**
 * What the Branches column's menus need besides the row: the [summary], the [writes] that open the Pull, Push,
 * Rebase and Delete Branch dialogs, the [switch] flow, which switches with the [uncommitted] count and asks for a new
 * branch's name, the [block] that disables every write, [onRunInTerminal], which runs Interactive Rebase in a terminal
 * and closes the dialog, the loaded [branches], which pair a branch with its upstream for Delete Branch, and the
 * [tagRemote] that the tag menu pushes to and deletes from.
 */
internal class GitBranchMenuContext(
    val summary: VcsRepoSummary,
    val writes: GitWriteCoordinator,
    val switch: GitSwitchFlow,
    val uncommitted: VcsRepoResult<Int>?,
    val block: GitWriteBlock?,
    val onRunInTerminal: (command: String, title: String) -> Unit,
    val branches: List<VcsBranch>,
    val tagRemote: String? = null,
)

/**
 * The menu of [branch]'s row. The checked-out branch: Pull…, Push…, New Branch from it, Rebase onto the target
 * (hidden without one) and Interactive Rebase in Terminal from the merge base with it. Another branch: Switch to it
 * when [isSwitchable], Rebase the checked-out branch onto it, for a local one Switch to it and Rebase It onto the
 * checked-out branch, and Interactive Rebase onto it in Terminal. Every local branch: Rename Branch…, the checked-out one
 * too. Every branch: Copy Name; then Delete Branch…, but not for the checked-out one, which git can't delete. A disabled
 * item says why in its description.
 */
@Composable
internal fun gitBranchMenuEntries(branch: VcsBranch, isSwitchable: Boolean, context: GitBranchMenuContext): List<AppContextMenuItem> {
    val clipboard = LocalClipboardManager.current
    val copyName = menuItem(stringResource("agents.workspace.gitRepo.branchMenu.copyName"), Icons.Default.ContentCopy, GROUP_COPY) {
        clipboard.setText(AnnotatedString(branch.ref.shortName))
    }
    val rename = menuItem(stringResource("agents.workspace.gitRepo.branchMenu.rename"), Icons.Default.Edit, GROUP_RENAME, gitBranchMenuWriteReason(context)) {
        context.writes.renameBranchRequest = GitBranchRename(branch)
    }
    val renameItems = if (branch.isRemote) emptyList() else listOf(rename)
    if (branch.isCurrent) return gitCurrentBranchEntries(context) + renameItems + copyName
    val delete = menuItem(stringResource("agents.workspace.gitRepo.branchMenu.delete"), Icons.Default.Delete, GROUP_DELETE, gitBranchMenuWriteReason(context)) {
        context.writes.deleteBranchRequest = gitBranchDeletion(branch, context.branches)
    }
    return buildList {
        addAll(gitOtherBranchEntries(branch, isSwitchable, context))
        addAll(renameItems)
        add(copyName)
        add(delete)
    }
}

/** The menu of the detached `HEAD` row: New Branch from its commit, and Copy Commit ID. */
@Composable
internal fun gitDetachedMenuEntries(headOid: String, context: GitBranchMenuContext): List<AppContextMenuItem> {
    val clipboard = LocalClipboardManager.current
    return listOf(
        newBranchItem(headOid, context),
        menuItem(stringResource("agents.workspace.gitRepo.branchMenu.copyCommitId"), Icons.Default.ContentCopy, GROUP_COPY) {
            clipboard.setText(AnnotatedString(headOid))
        },
    )
}

/**
 * The menu of [tag]'s row: New Branch from it, Push Tag to the [GitBranchMenuContext.tagRemote], Copy Name, Copy
 * Commit ID, and Delete Tag…. Without a remote, Push Tag says so. A disabled item says why in its description.
 */
@Composable
internal fun gitTagMenuEntries(tag: VcsTag, context: GitBranchMenuContext): List<AppContextMenuItem> {
    val clipboard = LocalClipboardManager.current
    val writeReason = gitBranchMenuWriteReason(context)
    val remote = context.tagRemote
    val pushLabel = remote?.let { stringResource("agents.workspace.gitRepo.tagMenu.push", it) } ?: stringResource("agents.workspace.gitRepo.tagMenu.pushNoRemote")
    return listOf(
        menuItem(stringResource("agents.workspace.gitRepo.branchMenu.newBranch", tag.name), Icons.Default.Add, GROUP_SWITCH, writeReason) {
            context.switch.startNewBranchAt(tag.oid, tag.name, context.uncommitted)
        },
        menuItem(pushLabel, Icons.Default.Upload, GROUP_REMOTE, writeReason ?: stringResource("agents.workspace.gitRepo.tagMenu.noRemote").takeIf { remote == null }) {
            if (remote != null) context.writes.pushTagRequest = GitTagPush(tag, remote)
        },
        menuItem(stringResource("agents.workspace.gitRepo.branchMenu.copyName"), Icons.Default.ContentCopy, GROUP_COPY) {
            clipboard.setText(AnnotatedString(tag.name))
        },
        menuItem(stringResource("agents.workspace.gitRepo.branchMenu.copyCommitId"), Icons.Default.ContentCopy, GROUP_COPY) {
            clipboard.setText(AnnotatedString(tag.oid))
        },
        menuItem(stringResource("agents.workspace.gitRepo.tagMenu.delete"), Icons.Default.Delete, GROUP_DELETE, writeReason) {
            context.writes.deleteTagRequest = GitTagDeletion(tag, remote)
        },
    )
}

/**
 * The menu of a commit's row: Checkout Commit, Create Tag…, Cherry-pick onto the checked-out branch, which opens the
 * Cherry-pick dialog, Reset {branch} to Here…, then Copy Commit ID. Cherry-pick says why it is disabled: no commits yet,
 * no branch checked out, a merge commit, which git can only pick with a mainline parent (use the terminal), or a write
 * that can't start.
 */
@Composable
internal fun gitCommitMenuEntries(commit: VcsCommit, context: GitBranchMenuContext): List<AppContextMenuItem> {
    val summary = context.summary
    val reason = gitBranchMenuWriteReason(context) ?: when {
        summary.headOid == null -> stringResource("agents.workspace.gitRepo.noCommits")
        summary.branch == null -> stringResource("agents.workspace.gitRepo.cherryPick.detached")
        commit.parentIds.size > 1 -> stringResource("agents.workspace.gitRepo.cherryPick.mergeCommit")
        else -> null
    }
    return listOf(
        checkoutItem(commit, context),
        createTagItem(commit, context),
        menuItem(stringResource("agents.workspace.gitRepo.branchMenu.cherryPick", gitBranchLogLabel(summary)), Icons.AutoMirrored.Filled.CallMerge, GROUP_CHERRY_PICK, reason) {
            context.writes.cherryPickRequest = GitCherryPickRequest(commit)
        },
        resetItem(commit, context),
        copyIdItem(commit),
    )
}

/**
 * The menu of a row of the checked-out branch's own commits: Checkout Commit, Create Tag…, Revert Commit…, which opens the
 * Revert dialog, Reset {branch} to Here…, then Copy Commit ID. Revert says why it is disabled: no commits yet, a merge
 * commit, which git can only revert with a mainline parent (use the terminal), or a write that can't start.
 */
@Composable
internal fun gitHeadCommitMenuEntries(commit: VcsCommit, context: GitBranchMenuContext): List<AppContextMenuItem> {
    val reason = gitBranchMenuWriteReason(context) ?: when {
        context.summary.headOid == null -> stringResource("agents.workspace.gitRepo.noCommits")
        commit.parentIds.size > 1 -> stringResource("agents.workspace.gitRepo.revert.mergeCommit")
        else -> null
    }
    return listOf(
        checkoutItem(commit, context),
        createTagItem(commit, context),
        menuItem(stringResource("agents.workspace.gitRepo.branchMenu.revert"), Icons.AutoMirrored.Filled.Undo, GROUP_REVERT, reason) {
            context.writes.revertRequest = GitRevertRequest(commit)
        },
        resetItem(commit, context),
        copyIdItem(commit),
    )
}

/**
 * Reset {branch} to Here…, which opens the Reset dialog for [commit]. Disabled while a write can't start, before the
 * first commit, with no branch checked out, which the dialog's `git reset` would move `HEAD` for, and when the branch is
 * at [commit] already. A merge commit is fine: the branch just points at it.
 */
@Composable
private fun resetItem(commit: VcsCommit, context: GitBranchMenuContext): AppContextMenuItem {
    val summary = context.summary
    val branch = gitBranchLogLabel(summary)
    val reason = gitBranchMenuWriteReason(context) ?: when {
        summary.headOid == null -> stringResource("agents.workspace.gitRepo.noCommits")
        summary.branch == null -> stringResource("agents.workspace.gitRepo.reset.detached")
        summary.headOid == commit.id -> stringResource("agents.workspace.gitRepo.reset.alreadyHere", branch)
        else -> null
    }
    return menuItem(stringResource("agents.workspace.gitRepo.branchMenu.reset", branch), Icons.Default.RestartAlt, GROUP_RESET, reason) {
        context.writes.resetRequest = GitResetRequest(commit)
    }
}

/** Copy Commit ID: puts [commit]'s full 40-character SHA-1 on the clipboard. It writes nothing, so it is never disabled. */
@Composable
private fun copyIdItem(commit: VcsCommit): AppContextMenuItem {
    val clipboard = LocalClipboardManager.current
    return menuItem(stringResource("agents.workspace.gitRepo.branchMenu.copyCommitId"), Icons.Default.ContentCopy, GROUP_COPY) {
        clipboard.setText(AnnotatedString(commit.id))
    }
}

/** Create Tag…, which opens the Create Tag dialog for [commit]; disabled while a write can't start. */
@Composable
private fun createTagItem(commit: VcsCommit, context: GitBranchMenuContext): AppContextMenuItem = menuItem(
    stringResource("agents.workspace.gitRepo.branchMenu.createTag"),
    Icons.Default.LocalOffer,
    GROUP_TAG,
    gitBranchMenuWriteReason(context),
) {
    context.writes.createTagRequest = GitTagCreation(commit)
}

/**
 * Checkout Commit: switches to [commit] with a detached `HEAD`, with no dialog of its own; with uncommitted changes it
 * asks whether to keep or stash them first, as switching branches does. Disabled while a write can't start, and when
 * `HEAD` is already detached at the commit.
 */
@Composable
private fun checkoutItem(commit: VcsCommit, context: GitBranchMenuContext): AppContextMenuItem {
    val summary = context.summary
    val reason = gitBranchMenuWriteReason(context)
        ?: stringResource("agents.workspace.gitRepo.checkout.alreadyHere").takeIf { summary.branch == null && summary.headOid == commit.id }
    return menuItem(stringResource("agents.workspace.gitRepo.branchMenu.checkout"), Icons.AutoMirrored.Filled.AltRoute, GROUP_CHECKOUT, reason) {
        context.switch.checkout(commit, context.uncommitted)
    }
}

/** New Branch from what is checked out, [headOid]; it creates the branch at HEAD and switches to it. */
@Composable
private fun newBranchItem(headOid: String, context: GitBranchMenuContext): AppContextMenuItem {
    val label = stringResource("agents.workspace.gitRepo.branchMenu.newBranch", gitBranchLogLabel(context.summary))
    return menuItem(label, Icons.Default.Add, GROUP_SWITCH, gitBranchMenuWriteReason(context)) { context.switch.startNewBranch(headOid) }
}

@Composable
private fun gitCurrentBranchEntries(context: GitBranchMenuContext): List<AppContextMenuItem> {
    val summary = context.summary
    val writes = context.writes
    val writeReason = gitBranchMenuWriteReason(context)
    val rebaseReason = writeReason ?: gitRebaseReason(summary)
    val current = gitBranchLogLabel(summary)
    return buildList {
        add(
            menuItem(stringResource("agents.workspace.git.menu.pull"), Icons.Default.Download, GROUP_REMOTE, writeReason ?: gitPullDisabledReason(summary)) {
                writes.isPullDialogOpen = true
            },
        )
        add(
            menuItem(stringResource("agents.workspace.gitRepo.branchMenu.push"), Icons.Default.Upload, GROUP_REMOTE, writeReason ?: gitPushDialogReason(summary)) {
                writes.isPushDialogOpen = true
            },
        )
        // Like the Branches header's +, there is nothing to branch from before the first commit.
        summary.headOid?.let { add(newBranchItem(it, context)) }
        val target = summary.target
        if (target != null) {
            val name = target.ref.shortName
            val ontoReason = rebaseReason ?: stringResource("agents.workspace.gitRepo.branchMenu.hasEveryCommit", current, name).takeIf { target.behind == 0 }
            add(
                menuItem(stringResource("agents.workspace.gitRepo.branchMenu.rebaseOntoTarget", name), Icons.Default.MoveUp, GROUP_REBASE, ontoReason) {
                    writes.rebaseRequest = GitRebaseRequest(target.ref)
                },
            )
            // From the merge base, so it edits the branch's own commits without moving it onto newer ones.
            val command = target.mergeBase?.let(::gitInteractiveRebaseCommand)
            val interactiveReason = rebaseReason ?: when {
                target.ahead == 0 -> stringResource("agents.workspace.gitRepo.branchMenu.noOwnCommits", current, name)
                command == null -> stringResource("agents.workspace.gitRepo.branchMenu.noCommonHistory", name)
                else -> null
            }
            add(interactiveRebaseItem(stringResource("agents.workspace.gitRepo.branchMenu.interactive"), command, current, interactiveReason, context))
        }
    }
}

@Composable
private fun gitOtherBranchEntries(branch: VcsBranch, isSwitchable: Boolean, context: GitBranchMenuContext): List<AppContextMenuItem> {
    val summary = context.summary
    val writes = context.writes
    val writeReason = gitBranchMenuWriteReason(context)
    val rebaseReason = writeReason ?: gitRebaseReason(summary)
    val current = gitBranchLogLabel(summary)
    val name = branch.ref.shortName
    return buildList {
        if (isSwitchable) {
            add(
                menuItem(stringResource("agents.workspace.gitRepo.branches.switch", name), Icons.AutoMirrored.Filled.AltRoute, GROUP_SWITCH, writeReason) {
                    context.switch.switchTo(branch, context.uncommitted)
                },
            )
        }
        add(
            menuItem(stringResource("agents.workspace.gitRepo.branchMenu.rebaseOnto", current, name), Icons.Default.MoveUp, GROUP_REBASE, rebaseReason) {
                writes.rebaseRequest = GitRebaseRequest(branch.ref)
            },
        )
        // A remote branch is not checked out locally, so it has no "rebase it onto the current one".
        val currentRef = summary.branch?.let { local -> summary.headOid?.let { VcsRef(local, "refs/heads/$local", it) } }
        if (!branch.isRemote) {
            add(
                menuItem(stringResource("agents.workspace.gitRepo.branchMenu.switchAndRebase", name, current), Icons.Default.MoveUp, GROUP_REBASE, rebaseReason) {
                    if (currentRef != null) writes.rebaseRequest = GitRebaseRequest(currentRef, branch)
                },
            )
        }
        val label = stringResource("agents.workspace.gitRepo.branchMenu.interactiveOnto", current, name)
        add(interactiveRebaseItem(label, gitInteractiveRebaseCommand(branch.ref.oid), current, rebaseReason, context))
    }
}

/**
 * Interactive Rebase in Terminal: [command] in a terminal titled with the [branch] it rebases. Without a [command],
 * only for an id that is not a commit's, it is disabled.
 */
@Composable
private fun interactiveRebaseItem(label: String, command: String?, branch: String, reason: String?, context: GitBranchMenuContext): AppContextMenuItem {
    val title = stringResource("agents.workspace.gitRepo.branchMenu.interactiveTitle", branch)
    return menuItem(label, Icons.Default.Terminal, GROUP_REBASE, reason, isAvailable = command != null) {
        if (command != null) context.onRunInTerminal(command, title)
    }
}

/** Why no write can start from the menu: an agent run, another write, or the operation in progress. */
@Composable
private fun gitBranchMenuWriteReason(context: GitBranchMenuContext): String? = context.block?.let { stringResource(it.messageKey) }
    ?: context.summary.operation?.let { stringResource(it.messageKey()) }

/** Why the checked-out branch can't be rebased: no commits yet, or no branch checked out. */
@Composable
private fun gitRebaseReason(summary: VcsRepoSummary): String? = when {
    summary.headOid == null -> stringResource("agents.workspace.gitRepo.noCommits")
    summary.branch == null -> stringResource("agents.workspace.gitRepo.branchMenu.detached")
    else -> null
}

/** Why Push… can't open: no branch checked out, or no commits yet. Nothing to push is the dialog's to say. */
@Composable
private fun gitPushDialogReason(summary: VcsRepoSummary): String? = when {
    summary.branch == null -> stringResource("agents.workspace.gitRepo.push.detached")
    summary.headOid == null -> stringResource("agents.workspace.gitRepo.noCommits")
    else -> null
}

/** An item that is disabled, with [reason] as its description, while there is one, and while it is not [isAvailable]. */
private fun menuItem(
    label: String,
    icon: ImageVector,
    group: String,
    reason: String? = null,
    isAvailable: Boolean = true,
    onClick: () -> Unit,
) = AppContextMenuItem(
    label = label,
    icon = icon,
    group = group,
    enabled = reason == null && isAvailable,
    description = reason,
    onClick = onClick,
)
