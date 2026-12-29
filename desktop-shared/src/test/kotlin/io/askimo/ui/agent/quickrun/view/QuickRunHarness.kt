/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.view

import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.service.QuickRunEnvironmentResolver
import io.askimo.core.agent.service.ShellEnvironmentLoadResult
import io.askimo.core.agent.service.ShellEnvironmentProvider
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.ProcessBuilderExt
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.state.QuickRunSession
import io.askimo.ui.agent.quickrun.state.QuickRunStore
import io.askimo.ui.agent.quickrun.state.QuickRunTargetPlanner
import io.askimo.ui.agent.quickrun.state.fakeTargetPlanner
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

internal data class QuickRunHarness(
    val databaseManager: DatabaseManager,
    val scope: CoroutineScope,
    val quickRunStore: QuickRunStore,
    val panel: QuickRunPanelState,
    val root: File,
)

internal fun newQuickRunHarness(
    tempDir: Path,
    testInstance: Any,
    withWorkspace: Boolean = true,
    targetPlanner: QuickRunTargetPlanner = fakeTargetPlanner(),
): QuickRunHarness {
    val databaseManager = DatabaseManager.getInMemoryTestInstance(testInstance)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val root = Files.createDirectories(tempDir.resolve("workspace")).toFile().canonicalFile
    val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root)
    val activeWorkspace = MutableStateFlow<Workspace?>(workspace.takeIf { withWorkspace })
    val quickRunStore = QuickRunStore(
        WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository()),
        activeWorkspace,
        scope,
    )
    val panel = QuickRunPanelState(
        quickRunStore = quickRunStore,
        activeWorkspace = activeWorkspace,
        scope = scope,
        sessionFactory = { quickRun, directory, sessionScope, background, foreground ->
            QuickRunSession(
                quickRun = quickRun,
                workspaceRoot = directory,
                environmentResolver = QuickRunEnvironmentResolver(
                    shellEnvironmentProvider = ShellEnvironmentProvider {
                        ShellEnvironmentLoadResult.Loaded(System.getenv())
                    },
                    appEnvironment = { System.getenv() },
                    enrichedPath = { it },
                    isWindows = ProcessBuilderExt::isWindows,
                    scope = sessionScope,
                ),
                terminalBackground = background,
                terminalForeground = foreground,
                scope = sessionScope,
            )
        },
        installShutdownHook = false,
        targetPlanner = targetPlanner,
    )
    return QuickRunHarness(databaseManager, scope, quickRunStore, panel, root)
}

internal suspend fun closeQuickRunHarness(harness: QuickRunHarness) {
    harness.panel.disposeAndJoin()
    harness.scope.cancel()
    harness.databaseManager.close()
}

internal fun longRunningCommand(): String = if (ProcessBuilderExt.isWindows()) {
    "Start-Sleep -Seconds 30"
} else {
    "sleep 30"
}

internal suspend fun awaitCondition(condition: () -> Boolean) {
    withTimeout(20_000) {
        while (!condition()) delay(20)
    }
}
