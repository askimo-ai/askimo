/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.util.Platform
import java.io.File

private const val GIT_FILE_MENU_GROUP = "file"
private const val GIT_FILE_HISTORY_MENU_GROUP = "fileHistory"

/**
 * The right-click menu of a file row in the Repository dialog. While [file] is on disk: Open File, which calls
 * [onOpenFile] to close the dialog and open it in the editor, and Open with Default App. Open Containing Folder shows
 * the file in the file manager, or opens its folder when the file is a folder or gone, such as one the commit deleted.
 * Copy Path is always there. The disk is checked as the menu opens. With [onShowHistory], Show File History follows in
 * a group of its own; it is disabled, with its reason, while [hasHistory] is false, for a file no commit has.
 */
@Composable
internal fun gitFileMenuEntries(
    file: File,
    onOpenFile: (() -> Unit)?,
    onShowHistory: (() -> Unit)? = null,
    hasHistory: Boolean = true,
): List<AppContextMenuItem> {
    val openFileLabel = stringResource("agents.workspace.gitRepo.openFile")
    val openWithDefaultAppLabel = stringResource("agents.workspace.gitRepo.openWithDefaultApp")
    val openFolderLabel = stringResource("agents.view.workspace.open.folder")
    val copyPathLabel = stringResource("agents.view.workspace.copy.path")
    val historyLabel = stringResource("agents.workspace.gitRepo.fileHistory")
    val noHistoryReason = stringResource("agents.workspace.gitRepo.fileHistory.notTracked")
    val clipboard = LocalClipboardManager.current
    val shown = file.absoluteFile
    val isFileOnDisk = shown.isFile
    val revealed = if (isFileOnDisk) shown else shown.parentFile?.takeIf { it.isDirectory }
    return buildList {
        if (isFileOnDisk && onOpenFile != null) {
            add(AppContextMenuItem(openFileLabel, Icons.AutoMirrored.Filled.InsertDriveFile, group = GIT_FILE_MENU_GROUP, onClick = onOpenFile))
        }
        if (isFileOnDisk) {
            add(
                AppContextMenuItem(openWithDefaultAppLabel, Icons.AutoMirrored.Filled.OpenInNew, group = GIT_FILE_MENU_GROUP) {
                    Platform.openWithDefaultApp(shown)
                },
            )
        }
        if (revealed != null) {
            add(AppContextMenuItem(openFolderLabel, Icons.Default.FolderOpen, group = GIT_FILE_MENU_GROUP) { Platform.openInFileManager(revealed) })
        }
        add(AppContextMenuItem(copyPathLabel, Icons.Default.ContentCopy, group = GIT_FILE_MENU_GROUP) { clipboard.setText(AnnotatedString(shown.path)) })
        if (onShowHistory != null) {
            add(
                AppContextMenuItem(
                    label = historyLabel,
                    icon = Icons.Default.History,
                    group = GIT_FILE_HISTORY_MENU_GROUP,
                    enabled = hasHistory,
                    description = noHistoryReason.takeIf { !hasHistory },
                    onClick = onShowHistory,
                ),
            )
        }
    }
}
