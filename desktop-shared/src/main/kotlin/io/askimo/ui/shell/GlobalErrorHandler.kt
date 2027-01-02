/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.askimo.core.AppConstants
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.event.error.IndexingErrorEvent
import io.askimo.core.event.error.IndexingErrorType
import io.askimo.core.event.error.LlamaServerStartFailedEvent
import io.askimo.core.event.error.ModelNotAvailableEvent
import io.askimo.core.event.error.SendMessageErrorEvent
import io.askimo.core.event.internal.NavigateToProviderSettingsEvent
import io.askimo.core.exception.AuthenticationException
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.exception.ExceptionMapper
import io.askimo.core.exception.ModelNotFoundChatException
import io.askimo.core.exception.ProviderNotConfiguredException
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.window.LocalAskimoWindowId
import io.askimo.ui.shell.state.LocalAgentWindowController
import kotlinx.coroutines.flow.filter

/**
 * Appends the localized "need help? visit our forum" hint to [message] — same wording/link as
 * [io.askimo.core.exception.ExceptionHandler]'s report-bug hint, kept consistent across every
 * error surface in the app (CLI exception rendering and this global error dialog alike).
 */
private fun withForumHint(message: String): String {
    val hint = LocalizationManager.getString(
        "error.report_bug_hint",
        "https://${AppConstants.DOMAIN}/forum/section/?s=help",
    )
    return "$message\n\n$hint"
}

/**
 * Listens to [EventBus.errorEvents] and surfaces errors through [ErrorDialogState].
 *
 * Call this composable once at the top-level app scope.
 *
 * For errors the user can fix by reconfiguring their provider
 * ([AuthenticationException], [ProviderNotConfiguredException], [ModelNotFoundChatException]),
 * the resulting [ErrorDialogState] includes an action button that posts
 * [NavigateToProviderSettingsEvent] on the internal event bus.
 * The top-level composable should listen for that event and open the provider wizard.
 *
 * @param onStateChange called whenever a new [ErrorDialogState] should be applied.
 */
@Composable
fun globalErrorHandler(onStateChange: (ErrorDialogState) -> Unit) {
    val window = LocalAskimoWindowId.current
    val windowId = window.value
    val windowController = LocalAgentWindowController.current
    LaunchedEffect(Unit) {
        EventBus.errorEvents.filter { windowController?.presents(window, it) != false }.collect { event ->
            errorDialogState(event, windowId)?.let(onStateChange)
        }
    }
}

private fun errorDialogState(event: Event, windowId: String): ErrorDialogState? = when (event) {
    is IndexingErrorEvent -> indexingErrorState(event)

    is ModelNotAvailableEvent -> modelNotAvailableState(event)

    is LlamaServerStartFailedEvent -> llamaServerErrorState(event)

    is SendMessageErrorEvent -> sendMessageErrorState(event, windowId)

    is AppErrorEvent -> ErrorDialogState(
        isVisible = true,
        title = event.title,
        message = withForumHint(event.message),
        details = event.cause?.message,
    )

    else -> null
}

private fun indexingErrorState(event: IndexingErrorEvent): ErrorDialogState = when (event.errorType) {
    IndexingErrorType.EMBEDDING_MODEL_NOT_FOUND -> ErrorDialogState(
        isVisible = true,
        title = LocalizationManager.getString("error.indexing.model_not_found.title"),
        message = withForumHint(
            LocalizationManager.getString(
                "error.indexing.model_not_found.message",
                event.details["modelName"] ?: "unknown",
                event.details["provider"] ?: "AI provider",
            ),
        ),
    )

    IndexingErrorType.EMBEDDING_INPUT_TOO_LARGE -> ErrorDialogState(
        isVisible = true,
        title = LocalizationManager.getString("error.indexing.input_too_large.title"),
        message = withForumHint(
            LocalizationManager.getString("error.indexing.input_too_large.message", event.details["files"] ?: "unknown"),
        ),
        details = event.details["message"],
    )

    IndexingErrorType.IO_ERROR -> indexingMessageState(event, "io_error")

    IndexingErrorType.UNKNOWN_ERROR -> indexingMessageState(event, "unknown")
}

private fun indexingMessageState(event: IndexingErrorEvent, kind: String) = ErrorDialogState(
    isVisible = true,
    title = LocalizationManager.getString("error.indexing.$kind.title"),
    message = withForumHint(event.details["message"] ?: LocalizationManager.getString("error.indexing.$kind.message")),
)

private fun modelNotAvailableState(event: ModelNotAvailableEvent): ErrorDialogState {
    val kind = if (event.isEmbedding) "embedding" else "chat"
    return ErrorDialogState(
        isVisible = true,
        title = LocalizationManager.getString("error.model.not_available.title.$kind"),
        message = withForumHint(LocalizationManager.getString("error.model.not_available.message.$kind", event.modelName)),
        linkText = if (event.isEmbedding) LocalizationManager.getString("error.model.not_available.config_link") else null,
        linkUrl = if (event.isEmbedding) LocalizationManager.getString("error.model.not_available.config_url") else null,
    )
}

private fun llamaServerErrorState(event: LlamaServerStartFailedEvent): ErrorDialogState {
    val kind = if (event.isEmbedding) "embedding" else "chat"
    return ErrorDialogState(
        isVisible = true,
        title = LocalizationManager.getString("error.llama_server.start_failed.title.$kind"),
        message = withForumHint(
            LocalizationManager.getString("error.llama_server.start_failed.message", event.modelFileName, event.reason),
        ),
        details = event.cause.stackTraceToString(),
    )
}

private fun sendMessageErrorState(event: SendMessageErrorEvent, windowId: String): ErrorDialogState {
    val mapped = ExceptionMapper.map(event.throwable)
    val isProviderConfigError = mapped is AuthenticationException ||
        mapped is ProviderNotConfiguredException ||
        mapped is ModelNotFoundChatException
    return ErrorDialogState(
        isVisible = true,
        title = LocalizationManager.getString("error.send_message.title"),
        message = withForumHint(ExceptionHandler.localizedMessage(mapped)),
        actionLabel = if (isProviderConfigError) LocalizationManager.getString("error.action.configure_provider") else null,
        action = if (isProviderConfigError) {
            { EventBus.post(NavigateToProviderSettingsEvent(windowId = windowId)) }
        } else {
            null
        },
    )
}
