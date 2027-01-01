/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The Mermaid CLI setup card: whether npm is there for a one-click install, and that install's progress and output. */
@Stable
internal class MermaidSetupState(private val backend: MermaidChartBackend, private val scope: CoroutineScope) {
    var isNpmAvailable by mutableStateOf<Boolean?>(null)
        private set
    var isInstalling by mutableStateOf(false)
        private set
    var hasInstallFailed by mutableStateOf(false)
        private set
    var installLog by mutableStateOf("")
        private set

    suspend fun checkNpm() {
        isNpmAvailable = backend.isNpmAvailable()
    }

    /** Installs the CLI with npm, collecting its output; calls [onInstalled] when it succeeds. */
    fun install(onInstalled: () -> Unit) {
        isInstalling = true
        hasInstallFailed = false
        installLog = ""
        scope.launch {
            val isSuccess = backend.installCli { line -> installLog += line + "\n" }
            isInstalling = false
            if (isSuccess) onInstalled() else hasInstallFailed = true
        }
    }
}

@Composable
internal fun rememberMermaidSetupState(backend: MermaidChartBackend): MermaidSetupState {
    val scope = rememberCoroutineScope()
    val state = remember(backend, scope) { MermaidSetupState(backend, scope) }
    LaunchedEffect(state) { state.checkNpm() }
    return state
}
