/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.view

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.shell.state.AgentWindowController

/**
 * The questions [controller] asks before closing an Agent window or quitting while agents run.
 * Call it from every window: the close question shows in the window being closed, the Quit question
 * in the active window.
 */
@Composable
fun agentWindowDialogs(controller: AgentWindowController, windowId: AskimoWindowId) {
    val pendingQuitRunCount = controller.pendingQuitRunCount
    if (pendingQuitRunCount != null && controller.activeWindowId == windowId) {
        confirmStopDialog(
            title = stringResource("app.quit.running.title"),
            message = stringResource("app.quit.running.message", pendingQuitRunCount),
            confirmLabel = stringResource("app.quit.running.confirm"),
            onConfirm = controller::confirmQuit,
            onDismiss = controller::dismissQuit,
        )
    } else if (controller.pendingClose == windowId) {
        confirmStopDialog(
            title = stringResource("agents.window.close.title"),
            message = stringResource("agents.window.close.message", controller.workspaceOf(windowId)?.name.orEmpty()),
            confirmLabel = stringResource("agents.window.close.confirm"),
            onConfirm = controller::confirmClose,
            onDismiss = controller::dismissClose,
        )
    }
}

@Composable
private fun confirmStopDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            dangerButton(onClick = onConfirm) { Text(confirmLabel) }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) { Text(stringResource("action.cancel")) }
        },
    )
}
