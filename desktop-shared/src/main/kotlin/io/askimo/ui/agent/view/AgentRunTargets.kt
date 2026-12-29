/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.RunService
import io.askimo.core.run.RunTarget
import io.askimo.ui.agent.quickrun.state.EditorQuickRunTargetDocuments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

private val RUN_TARGET_DEBOUNCE = 300.milliseconds

/**
 * The run targets in an editor's [text], once a build was found for [path]. Empty when [isEnabled] is false, the
 * language can't run, or there is no build. Detection waits until typing pauses.
 */
@Composable
internal fun rememberRunTargets(path: String, text: String, language: CodeLanguage?, isEnabled: Boolean): List<RunTarget> {
    val canRun = isEnabled && RunService.shared.supports(language)
    val hasBuild by produceState(false, path, canRun) {
        value = canRun && RunService.shared.locate(File(path).toPath()) != null
    }
    val targets by produceState(emptyList<RunTarget>(), path, text, hasBuild) {
        value = if (hasBuild) {
            delay(RUN_TARGET_DEBOUNCE)
            withContext(Dispatchers.Default) { RunService.shared.targets(File(path).toPath(), text) }
        } else {
            emptyList()
        }
    }
    return targets
}

/** The primary target of [file], from its open buffer or the disk, when a build was found for it. */
internal suspend fun findPrimaryRunTarget(file: File): RunTarget? = withContext(Dispatchers.IO) {
    val service = RunService.shared
    val path = file.toPath()
    val text = if (service.supports(CodeLanguage.fromPath(path)) && service.locate(path) != null) {
        EditorQuickRunTargetDocuments.currentText(file)
    } else {
        null
    }
    text?.let { service.targetAt(service.targets(path, it), offset = null) }
}

/** The target that runs every test under [directory], when it is a test folder of a build. */
internal suspend fun findTestFolderTarget(directory: File): RunTarget? = withContext(Dispatchers.IO) {
    val service = RunService.shared
    val path = directory.toPath()
    service.locateFolder(path)?.let { project -> service.testFolderTarget(path, project) }
}
