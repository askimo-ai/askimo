/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.GitChangeRow
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppTextStyles
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

internal const val GIT_DISCARD_CONFIRM_TEST_TAG = "gitDiscardConfirm"

private const val GIT_DISCARD_MENU_GROUP = "discard"

/** What the confirmation asks about: Discard Changes for [paths], or Remove for [path]. */
internal sealed interface GitDiscardRequest {
    /** The row's path, which the title names. */
    val path: String

    /** Both paths of a rename, the new one last, or the file's own path. */
    data class Discard(override val path: String, val paths: List<String>) : GitDiscardRequest

    /**
     * [isOnDisk] false: a staged new file that is already gone, which Remove only takes out of the index; [isStagedNew]:
     * the index has it and `HEAD` does not, so Remove takes it out of the index too.
     */
    data class Remove(override val path: String, val isFolder: Boolean, val isOnDisk: Boolean, val isStagedNew: Boolean) : GitDiscardRequest
}

/**
 * **Discard Changes…** on the Staged and Not staged rows of a file `HEAD` has, and **Remove…** on every row of
 * Uncommitted changes (R22). Both ask first, since neither can be undone. An agent run, another write ([block]) or a
 * rebase or merge in progress ([operation]) disables them with the reason, as for the other writes (R11).
 */
@Stable
internal class GitDiscardFlow(
    private val writes: GitWriteCoordinator,
    private val blockOf: () -> GitWriteBlock?,
    private val operationOf: () -> VcsRepoOperation?,
) {
    val block: GitWriteBlock? get() = blockOf()

    val operation: VcsRepoOperation? get() = operationOf()

    val isEnabled: Boolean get() = block == null && operation == null

    var confirming by mutableStateOf<GitDiscardRequest?>(null)
        private set

    fun request(request: GitDiscardRequest) {
        if (isEnabled) confirming = request
    }

    fun confirm() {
        val request = confirming ?: return
        confirming = null
        if (!isEnabled) return
        when (request) {
            is GitDiscardRequest.Discard -> writes.discardChanges(request.paths)
            is GitDiscardRequest.Remove -> writes.remove(request.path)
        }
    }

    fun dismiss() {
        confirming = null
    }
}

/**
 * The menu entries of [row], whose file on disk is [file]: Discard Changes when `HEAD` has the file, and Remove always.
 * Remove is disabled, with the reason, when there is nothing to remove: the path is gone and the index does not have it
 * as a staged new file, or git lists a folder as a file, such as a submodule. Both are checked as the menu opens.
 */
@Composable
internal fun gitDiscardMenuEntries(flow: GitDiscardFlow, row: GitChangeRow, file: File): List<AppContextMenuItem> {
    val reason = flow.block?.let { stringResource(it.messageKey) } ?: flow.operation?.let { stringResource(it.messageKey()) }
    val discardLabel = stringResource("agents.workspace.gitRepo.discard.menu")
    val removeLabel = stringResource("agents.workspace.gitRepo.remove.menu")
    val discardPaths = row.discardPaths
    val path = file.toPath()
    val isFolderOnDisk = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
    val isOnDisk = if (row.entry.isDirectory) isFolderOnDisk else Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !isFolderOnDisk
    val removeReason = when {
        !row.entry.isDirectory && isFolderOnDisk -> stringResource("agents.workspace.gitRepo.remove.submodule")
        isOnDisk || row.isStagedNew -> reason
        else -> stringResource("agents.workspace.gitRepo.remove.gone")
    }
    return buildList {
        if (discardPaths != null) {
            add(
                AppContextMenuItem(discardLabel, Icons.AutoMirrored.Filled.Undo, group = GIT_DISCARD_MENU_GROUP, enabled = reason == null, description = reason) {
                    flow.request(GitDiscardRequest.Discard(row.path, discardPaths))
                },
            )
        }
        add(
            AppContextMenuItem(removeLabel, Icons.Default.Delete, group = GIT_DISCARD_MENU_GROUP, enabled = removeReason == null, description = removeReason) {
                flow.request(GitDiscardRequest.Remove(row.path, isFolder = row.entry.isDirectory, isOnDisk = isOnDisk, isStagedNew = row.isStagedNew))
            },
        )
    }
}

/** Asks before Discard Changes or Remove, saying what goes. */
@Composable
internal fun gitDiscardConfirmation(flow: GitDiscardFlow) {
    val request = flow.confirming ?: return
    val isEnabled = flow.isEnabled
    val (title, text, action) = when (request) {
        is GitDiscardRequest.Discard -> Triple(
            stringResource("agents.workspace.gitRepo.discard.confirm", request.path),
            if (request.paths.size > 1) {
                stringResource("agents.workspace.gitRepo.discard.renameText", request.paths.first(), request.paths.last())
            } else {
                stringResource("agents.workspace.gitRepo.discard.text")
            },
            stringResource("agents.workspace.gitRepo.discard.title"),
        )

        is GitDiscardRequest.Remove -> Triple(
            stringResource("agents.workspace.gitRepo.remove.confirm", request.path),
            stringResource(
                when {
                    request.isFolder -> "agents.workspace.gitRepo.remove.folderText"
                    !request.isOnDisk -> "agents.workspace.gitRepo.remove.goneText"
                    request.isStagedNew -> "agents.workspace.gitRepo.remove.stagedText"
                    else -> "agents.workspace.gitRepo.remove.fileText"
                },
            ),
            stringResource("agents.workspace.gitRepo.remove.title"),
        )
    }
    AppComponents.alertDialog(
        onDismissRequest = flow::dismiss,
        title = { Text(title) },
        text = { Text(text = text, style = AppTextStyles.body) },
        confirmButton = {
            dangerButton(
                onClick = flow::confirm,
                enabled = isEnabled,
                modifier = Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_DISCARD_CONFIRM_TEST_TAG),
            ) { Text(action) }
        },
        dismissButton = {
            secondaryButton(onClick = flow::dismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}
