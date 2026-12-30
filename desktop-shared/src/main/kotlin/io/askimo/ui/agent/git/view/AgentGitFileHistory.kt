/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.git.model.gitFileHistoryCommand
import io.askimo.ui.agent.git.state.GitHistoryState
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import java.nio.file.Path

internal const val GIT_FILE_HISTORY_DIALOG_TEST_TAG = "gitFileHistoryDialog"

/**
 * The dialog over the Repository dialog that lists the commits that changed [file], newest first, like the editor's
 * History view. It follows the renames of the file from the checked-out branch's `HEAD`, so a file only another branch
 * has shows no commits. Open in Terminal runs `git log` for the file with [onRunInTerminal], and a commit's own
 * Open in Terminal calls [onOpenCommitInTerminal]; the caller closes both dialogs first. [headOid] is the
 * repository's current `HEAD`; when it moves, the list reloads. Closing the dialog stops its git work.
 */
@Composable
internal fun gitFileHistoryDialog(
    file: Path,
    repoRoot: Path,
    vcs: WorkspaceVcsStatusProvider,
    headOid: String?,
    onOpenCommitInTerminal: (VcsCommit) -> Unit,
    onRunInTerminal: (command: String, title: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val displayPath = remember(file, repoRoot) { repoRoot.relativize(file).joinToString("/") }
    val scope = rememberCoroutineScope()
    val history = remember(file, repoRoot, vcs) { GitHistoryState(vcs, file, repoRoot, scope) }
    LaunchedEffect(history, headOid) { history.onHeadChanged(headOid) }
    val terminalCommand = gitFileHistoryCommand(displayPath)
    val terminalTitle = stringResource("agents.editor.gitHistory.terminalTitle", displayPath)
    AppComponents.scaffoldDialogFixedBody(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(GIT_FILE_HISTORY_DIALOG_TEST_TAG),
        bodyBottomPadding = 0.dp,
        bodyHorizontalPadding = 0.dp,
        title = {
            Text(
                text = stringResource("agents.editor.gitHistory.title", displayPath),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) {
        gitHistoryPane(
            state = history,
            onOpenCommitInTerminal = onOpenCommitInTerminal,
            onOpenHistoryInTerminal = { onRunInTerminal(terminalCommand, terminalTitle) },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
