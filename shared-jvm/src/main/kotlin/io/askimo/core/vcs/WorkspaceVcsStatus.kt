/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs

import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.vcs.git.GitWorkspaceStatusProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path

/**
 * Entry point and on/off switch for workspace version-control status.
 *
 * Controlled by `git_status.enabled` in askimo.yml (default true). Toggling [setEnabled]
 * persists the flag and notifies [enabled] observers, so open file trees swap between the
 * real provider and [NoOpWorkspaceVcsStatusProvider] without a restart.
 */
object WorkspaceVcsStatus {
    private val log = logger<WorkspaceVcsStatus>()
    private val enabledState = MutableStateFlow(AppConfig.gitStatus.isEnabled)

    val enabled: StateFlow<Boolean> = enabledState.asStateFlow()

    fun setEnabled(value: Boolean) {
        log.debug("[git-status] feature {} from settings", if (value) "enabled" else "disabled")
        AppConfig.updateField("gitStatus.enabled", value)
        enabledState.value = value
    }

    /**
     * Returns a provider for [workspaceRoot]. Cheap to call on the UI thread: locating the
     * `git` executable and discovering repositories happen later on a background thread.
     */
    fun create(workspaceRoot: Path): WorkspaceVcsStatusProvider {
        if (!enabledState.value) {
            log.debug("[git-status] feature disabled (git_status.enabled=false); no status for {}", workspaceRoot)
            return NoOpWorkspaceVcsStatusProvider
        }
        return GitWorkspaceStatusProvider(workspaceRoot.toAbsolutePath().normalize(), AppConfig.gitStatus)
    }
}
