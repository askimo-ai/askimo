/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.askimo.core.vcs.git.GitCloner
import io.askimo.ui.agent.git.view.agentGitCloneDialog
import java.io.File

/**
 * The Clone Git repository dialog, for the screens that bring a repository in as an agent workspace: the workspace
 * switcher, and the start page, which takes it as a slot because it never imports the Agent feature. It starts in the
 * folder that holds the workspace at [workspacePath], or in the home folder without one. [onCloned] gets the new
 * folder, which is the repository's root; the caller closes the dialog then. [onDismiss] runs when the user cancels.
 */
@Composable
fun agentCloneRepositoryDialog(
    workspacePath: String?,
    onCloned: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val cloner = remember { GitCloner() }
    agentGitCloneDialog(
        startFolder = remember(workspacePath) { workspacePath?.let(::cloneStartFolder) ?: System.getProperty("user.home") },
        clone = cloner::clone,
        onCloned = onCloned,
        onDismiss = onDismiss,
    )
}
