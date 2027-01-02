/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.i18n.LocalizationManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The rename-session dialog for [SessionsViewModel]. After a successful rename, `onRenamed`
 * runs (refreshing the lists), then the dialog closes, then `onRenameComplete` runs.
 */
class SessionRenameState internal constructor(
    private val scope: CoroutineScope,
    private val sessionService: ChatSessionService,
    private val ioDispatcher: CoroutineDispatcher,
    private val onRenamed: () -> Unit,
    private val onRenameComplete: () -> Unit,
    private val onError: (String) -> Unit,
) {
    var isRenameDialogVisible by mutableStateOf(false)
        private set

    var renameSessionId by mutableStateOf<String?>(null)
        private set

    var renameCurrentTitle by mutableStateOf("")
        private set

    fun showRenameDialog(sessionId: String) {
        scope.launch {
            try {
                val session = withContext(ioDispatcher) {
                    sessionService.getSessionById(sessionId)
                }
                if (session == null) {
                    onError(LocalizationManager.getString("sessions.error.not.found"))
                } else {
                    renameSessionId = sessionId
                    renameCurrentTitle = session.title
                    isRenameDialogVisible = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(
                    ExceptionHandler.handle(
                        e,
                        "preparing rename",
                        "Failed to prepare rename: ${e.message ?: e.javaClass.simpleName}",
                    ),
                )
            }
        }
    }

    fun dismissRenameDialog() {
        isRenameDialogVisible = false
        renameSessionId = null
        renameCurrentTitle = ""
    }

    fun executeRename(newTitle: String) {
        val sessionId = renameSessionId ?: return

        scope.launch {
            try {
                val wasUpdated = withContext(ioDispatcher) {
                    sessionService.renameTitle(sessionId, newTitle)
                }
                if (wasUpdated) {
                    onRenamed()
                    dismissRenameDialog()
                    onRenameComplete()
                } else {
                    onError(LocalizationManager.getString("sessions.error.rename.failed"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(
                    ExceptionHandler.handle(
                        e,
                        "renaming session",
                        LocalizationManager.getString("sessions.error.renaming"),
                    ),
                )
            }
        }
    }
}
