/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalFontScale
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.voice.voiceModelRequiredDialog
import io.askimo.ui.voice.voiceRecordingControls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.collections.minus
import kotlin.collections.plus

/**
 * Reusable chat input field component with attachment support.
 *
 * @param inputState The input's text, selection and IME composition; the field edits it, and the caller reads and
 *   clears it
 * @param attachments List of file attachments
 * @param onAttachmentsChange Callback when attachments list changes
 * @param onSendMessage Callback when send button is clicked, receives the current CreationMode
 * @param isLoading Whether the chat is currently loading
 * @param isThinking Whether the AI is thinking
 * @param onStopResponse Callback to stop the current response
 * @param errorMessage Optional error message to display
 * @param editingMessage Optional message being edited
 * @param onCancelEdit Callback to cancel edit mode
 * @param sessionId Optional session ID for file attachments
 * @param placeholder Optional placeholder text
 * @param enabledServerIds IDs of the MCP servers whose tools are enabled for this chat
 * @param onEnabledServerIdsChange Callback when the set of enabled MCP servers changes
 * @param onNavigateToMcpSettings If provided, the tools popup offers a link to the MCP settings
 * @param selectedDirective ID of the directive applied to this chat, or null
 * @param onToggleDirective Callback to apply a directive by ID, or clear it with null
 * @param isProjectSession Whether this chat belongs to a project
 * @param onWebSearchInRagChange Callback when web search in RAG is toggled (project chats only)
 * @param activeResourceCollectionIds IDs of the resource collections active for this chat
 * @param onActiveResourceCollectionsChange If provided, shows the resource collections chip (non-project chats only)
 * @param onNavigateToResourceCollections Opens the resource collections screen
 * @param memoryPressureLevel Memory pressure level shown by the memory usage chip
 * @param memoryUtilization Fraction of the memory budget in use
 * @param memoryUsedTokens Number of tokens currently used
 * @param memoryBudgetTokens Token budget of the conversation memory
 * @param isCompressing Whether memory compression is in progress
 * @param isContextSizeLearned Whether the model's context size is known
 * @param onCompressMemory Callback to compress memory, offered under memory pressure
 * @param onVoiceToggleHandlerReady Receives whether voice input is enabled and a handler that toggles voice recording
 * @param modifier Optional modifier for the component
 */
@Composable
fun chatInputField(
    inputState: TextFieldState,
    attachments: List<FileAttachmentDTO>,
    onAttachmentsChange: (List<FileAttachmentDTO>) -> Unit,
    onSendMessage: (CreationMode) -> Unit,
    isLoading: Boolean = false,
    isThinking: Boolean = false,
    onStopResponse: () -> Unit = {},
    errorMessage: String? = null,
    editingMessage: ChatMessageDTO? = null,
    onCancelEdit: () -> Unit = {},
    sessionId: String? = null,
    placeholder: String = stringResource("chat.input.placeholder"),
    enabledServerIds: Set<String> = emptySet(),
    onEnabledServerIdsChange: ((Set<String>) -> Unit)? = null,
    onNavigateToMcpSettings: (() -> Unit)? = null,
    selectedDirective: String? = null,
    onToggleDirective: (String?) -> Unit = {},
    isProjectSession: Boolean = false,
    onWebSearchInRagChange: ((Boolean) -> Unit)? = null,
    activeResourceCollectionIds: List<String> = emptyList(),
    onActiveResourceCollectionsChange: ((List<String>) -> Unit)? = null,
    onNavigateToResourceCollections: (() -> Unit)? = null,
    memoryPressureLevel: MemoryPressureLevel = MemoryPressureLevel.NORMAL,
    memoryUtilization: Float = 0f,
    memoryUsedTokens: Int = 0,
    memoryBudgetTokens: Int = 0,
    isCompressing: Boolean = false,
    isContextSizeLearned: Boolean = false,
    onCompressMemory: (() -> Unit)? = null,
    // Lets a parent (e.g. ChatView) hook into the mic toggle so its own global keyboard
    // shortcut handler can trigger voice recording even when this field isn't focused —
    // see ChatView.kt's onPreviewKeyEvent for AppShortcut.TOGGLE_VOICE_RECORDING. Invoked via
    // LaunchedEffect(voiceInputEnabled) below so the parent always holds a current (enabled, toggle).
    onVoiceToggleHandlerReady: ((enabled: Boolean, toggle: () -> Unit) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val inputFocusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    // Creation mode (Chat, Image, ...); resets to Chat when the session changes.
    var creationMode by remember(sessionId) { mutableStateOf<CreationMode>(CreationMode.Chat) }

    // Current provider/model — reactive to switches.
    val appParams = AppContext.getInstance().params
    val resolvedProvider: ModelProvider? = appParams.activeProviderType.takeIf { it != ModelProvider.UNKNOWN }
    val capabilities = rememberChatModelCapabilities(resolvedProvider, appParams.model)
    val hasConfiguredImageModel = appParams.activeInstance?.run { settings.imageModel }.orEmpty().isNotBlank()
    val providerNotSetLabel = stringResource("provider.not.set")
    val missingImageModelTitle = stringResource("chat.image.model.missing.title")

    // Session-scoped web-search-in-RAG toggle. Resets when the session changes.
    var useWebSearchInRag by remember(sessionId) { mutableStateOf(false) }

    // Cache the enabled flag off the UI thread — AppConfig.webSearch hits the OS keychain
    // on every call, which would otherwise block the first composition.
    var isWebSearchEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        isWebSearchEnabled = withContext(Dispatchers.IO) { AppConfig.webSearch.isEnabled }
    }

    val directives = rememberChatInputDirectives()
    LaunchedEffect(Unit) { directives.load() }

    // Read during composition, so that typing recomposes what depends on the text. Event handlers read
    // inputState itself, which already holds the keystroke that came just before them.
    val inputText = inputState.text.toString()
    val suggestion = rememberInlineSuggestion(inputText, inputState.selection, sessionId)

    // At most one collection is selectable; it feeds the RAG retriever like a project's knowledge
    // sources (see ChatActions.setActiveResourceCollections).
    // Project chats use the project's knowledge sources instead, so the chip is hidden there.
    val onCollectionsChange = onActiveResourceCollectionsChange?.takeUnless { isProjectSession }
    val collections = rememberChatInputResourceCollections()

    // Re-keyed on fontScale so the height resets when the user changes font size mid-session.
    val fontScale = LocalFontScale.current
    val sizing = remember(sessionId, fontScale) { ChatInputSizing(lineHeight = 20.dp * fontScale) }
    var textFieldWidthPx by remember { mutableStateOf(0f) }
    val measuredTextHeight = rememberMeasuredTextHeight(inputText, textFieldWidthPx, sizing.lineHeight)

    // Reset height and creation mode to default when message is sent (detected by empty input text)
    LaunchedEffect(inputText) {
        if (inputText.isEmpty()) {
            sizing.reset()
            creationMode = CreationMode.Chat
        }
    }

    LaunchedEffect(editingMessage) {
        if (editingMessage != null) inputFocusRequester.requestFocus()
    }

    val selectFileTitle = stringResource("chat.select.file")
    val voice = rememberChatVoiceInput(
        inputState = inputState,
        isLoading = isLoading,
        onAutoSend = { onSendMessage(creationMode) },
        onVoiceToggleHandlerReady = onVoiceToggleHandlerReady,
    )
    val activePlaceholder = rememberRotatingPlaceholder(
        placeholder = placeholder,
        showCollectionHint = onCollectionsChange != null,
        isIdle = inputText.isEmpty() && !isLoading && !isThinking,
    )
    val openFileDialog = { pickAttachments(scope, selectFileTitle, attachments, onAttachmentsChange) }
    val onImageButtonClick = {
        val result = toggleImageMode(creationMode, hasConfiguredImageModel)
        creationMode = result.mode
        if (result.isImageModelMissing) {
            EventBus.post(
                AppErrorEvent(
                    title = missingImageModelTitle,
                    message = LocalizationManager.getString("chat.image.model.missing.message", resolvedProvider?.name ?: providerNotSetLabel),
                ),
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .onImeAwarePreviewKeyEvent(inputState.composition) { keyEvent ->
                handleInputShortcut(
                    shortcut = KeyMapManager.handleKeyEvent(keyEvent),
                    isLoading = isLoading,
                    isVoiceInputEnabled = voice.isEnabled,
                    onAttachFile = openFileDialog,
                    onToggleVoice = voice.toggle,
                )
            },
    ) {
        if (editingMessage != null) editModeBanner(editingMessage, onCancelEdit)
        if (attachments.isNotEmpty()) pendingAttachmentsList(attachments, onAttachmentsChange)

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val maxTextFieldHeight = sizing.maxHeight(maxHeight)

            // Auto-fit the height to the text unless manually resized.
            LaunchedEffect(sessionId, measuredTextHeight, sizing.isManuallyResized) {
                sizing.fitText(measuredTextHeight, maxTextFieldHeight)
            }

            Column {
                // Resize handle, scoped to the text field column so it doesn't overlap the send button.
                inputResizeHandle { dragAmount -> sizing.resizeBy(dragAmount, maxTextFieldHeight) }

                val interactionSource = remember { MutableInteractionSource() }
                inputContainer(height = sizing.height, hasError = errorMessage != null, interactionSource = interactionSource) {
                    chatInputTextArea(
                        inputState = inputState,
                        suggestion = suggestion,
                        placeholder = activePlaceholder,
                        maxVisibleLines = sizing.maxVisibleLines,
                        isBusy = isLoading || isThinking,
                        focusRequester = inputFocusRequester,
                        interactionSource = interactionSource,
                        onWidthChange = { textFieldWidthPx = it },
                        onSend = {
                            suggestion.suggestion = null
                            onSendMessage(creationMode)
                        },
                        modifier = Modifier.weight(1f),
                    )

                    // Layout: [attach | image | tools | directive | collections | web | image-mode-chip] <spacer>
                    //         [memory | reasoning chip | voice | send/stop]
                    controlsRow {
                        attachFileButton(isLoading = isLoading, onClick = openFileDialog)
                        Spacer(modifier = Modifier.width(Spacing.micro))
                        imageModeControl(
                            isVisible = !capabilities.isNativeImageGenerationSupported,
                            isImageMode = creationMode is CreationMode.Image,
                            isLoading = isLoading,
                            onClick = onImageButtonClick,
                        )
                        selectorChips(
                            isLoading = isLoading,
                            canUseTools = capabilities.canUseTools,
                            enabledServerIds = enabledServerIds,
                            onEnabledServerIdsChange = { updated -> onEnabledServerIdsChange?.invoke(updated) },
                            onNavigateToMcpSettings = onNavigateToMcpSettings,
                            directives = directives,
                            selectedDirective = selectedDirective,
                            onToggleDirective = onToggleDirective,
                            collections = collections,
                            activeCollectionIds = activeResourceCollectionIds,
                            onActiveCollectionsChange = onCollectionsChange,
                            onNavigateToResourceCollections = onNavigateToResourceCollections,
                            isWebSearchChipVisible = isProjectSession && isWebSearchEnabled,
                            isWebSearchActive = useWebSearchInRag,
                            onToggleWebSearch = {
                                useWebSearchInRag = !useWebSearchInRag
                                onWebSearchInRagChange?.invoke(useWebSearchInRag)
                            },
                        )
                        // Shown only when the user has explicitly toggled to Image mode.
                        imageModeIndicator(
                            isVisible = creationMode is CreationMode.Image && !capabilities.isNativeImageGenerationSupported,
                            onCancel = { creationMode = CreationMode.Chat },
                        )

                        Spacer(modifier = Modifier.weight(1f))

                        memoryUsageChip(
                            utilization = memoryUtilization,
                            pressureLevel = memoryPressureLevel,
                            isCompressing = isCompressing,
                            isContextSizeLearned = isContextSizeLearned,
                            onCompress = onCompressMemory,
                            usedTokens = memoryUsedTokens,
                            budgetTokens = memoryBudgetTokens,
                        )
                        trailingControls(
                            capabilities = capabilities,
                            voice = voice,
                            isLoading = isLoading,
                            isBusy = isLoading || isThinking,
                            isEditing = editingMessage != null,
                            canSend = inputText.isNotBlank(),
                            onReasoningEffortSelected = { effort -> capabilities.updateReasoningEffort(effort, scope) },
                            onSend = { onSendMessage(creationMode) },
                            onStop = onStopResponse,
                        )
                    }
                }

                errorMessage?.let { inputErrorText(it) }
            }
        }
    }

    // Owned here so the chip is their natural trigger point.
    directiveDialogs(directives, selectedDirective, onToggleDirective)

    // Shown instead of starting a recording when the configured STT provider needs a one-time model
    // download (see VoiceRecordingController.isModelDownloadPromptRequested).
    if (voice.controller.isModelDownloadPromptRequested) {
        voiceModelRequiredDialog(onDismiss = voice.controller::dismissModelDownloadPrompt)
    }
}

/** Handles the attach-file and voice shortcuts anywhere in the input; returns whether the event was consumed. */
private fun handleInputShortcut(
    shortcut: KeyMapManager.AppShortcut?,
    isLoading: Boolean,
    isVoiceInputEnabled: Boolean,
    onAttachFile: () -> Unit,
    onToggleVoice: () -> Unit,
): Boolean {
    val action = when {
        isLoading -> null
        shortcut == KeyMapManager.AppShortcut.ATTACH_FILE -> onAttachFile
        shortcut == KeyMapManager.AppShortcut.TOGGLE_VOICE_RECORDING && isVoiceInputEnabled -> onToggleVoice
        else -> null
    }
    action?.invoke()
    return action != null
}

/**
 * Two-section container: the text area above a fixed-height controls row, structurally separate so text
 * can never overlap the controls.
 */
@Composable
private fun inputContainer(
    height: Dp,
    hasError: Boolean,
    interactionSource: MutableInteractionSource,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isFocused by interactionSource.collectIsFocusedAsState()
    val borderColor = when {
        hasError -> MaterialTheme.colorScheme.error
        isFocused -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .border(if (isFocused || hasError) 2.dp else 1.dp, borderColor, RoundedCornerShape(4.dp))
            .clip(RoundedCornerShape(4.dp)),
        content = content,
    )
}

@Composable
private fun controlsRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(CHAT_INPUT_CONTROLS_HEIGHT)
            .padding(horizontal = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun RowScope.imageModeControl(isVisible: Boolean, isImageMode: Boolean, isLoading: Boolean, onClick: () -> Unit) {
    // Only for models without native image generation.
    if (!isVisible) return
    imageModeButton(isImageMode = isImageMode, isLoading = isLoading, onClick = onClick)
    Spacer(modifier = Modifier.width(Spacing.extraSmall))
}

@Composable
private fun RowScope.imageModeIndicator(isVisible: Boolean, onCancel: () -> Unit) {
    if (!isVisible) return
    Spacer(modifier = Modifier.width(Spacing.extraSmall))
    imageModeChip(onCancel = onCancel)
}

/** Tools, directive, resource collections (when [onActiveCollectionsChange] is set) and web search chips. */
@Composable
private fun RowScope.selectorChips(
    isLoading: Boolean,
    canUseTools: Boolean,
    enabledServerIds: Set<String>,
    onEnabledServerIdsChange: (Set<String>) -> Unit,
    onNavigateToMcpSettings: (() -> Unit)?,
    directives: ChatInputDirectives,
    selectedDirective: String?,
    onToggleDirective: (String?) -> Unit,
    collections: ChatInputResourceCollections,
    activeCollectionIds: List<String>,
    onActiveCollectionsChange: ((List<String>) -> Unit)?,
    onNavigateToResourceCollections: (() -> Unit)?,
    isWebSearchChipVisible: Boolean,
    isWebSearchActive: Boolean,
    onToggleWebSearch: () -> Unit,
) {
    toolsIndicatorButton(
        isLoading = isLoading,
        enabledServerIds = enabledServerIds,
        onEnabledServerIdsChange = onEnabledServerIdsChange,
        onNavigateToMcpSettings = onNavigateToMcpSettings,
        iconSize = 28.dp,
        modelSupportsTools = canUseTools,
    )

    Spacer(modifier = Modifier.width(Spacing.extraSmall))
    directiveChip(state = directives, selectedDirective = selectedDirective, isLoading = isLoading, onToggleDirective = onToggleDirective)

    if (onActiveCollectionsChange != null) {
        Spacer(modifier = Modifier.width(Spacing.extraSmall))
        resourceCollectionsChip(
            state = collections,
            activeCollectionIds = activeCollectionIds,
            isLoading = isLoading,
            onToggleCollection = { id -> onActiveCollectionsChange(toggleSingleSelection(activeCollectionIds, id)) },
            onNavigateToResourceCollections = onNavigateToResourceCollections,
        )
    }

    // Web search in RAG — only in project sessions when web search is configured.
    if (isWebSearchChipVisible) {
        Spacer(modifier = Modifier.width(Spacing.extraSmall))
        webSearchRagChip(active = isWebSearchActive, isLoading = isLoading, onToggle = onToggleWebSearch)
    }
}

/** Reasoning effort (when supported), voice input (when enabled) and the send/stop button. */
@Composable
private fun RowScope.trailingControls(
    capabilities: ChatModelCapabilities,
    voice: ChatVoiceInput,
    isLoading: Boolean,
    isBusy: Boolean,
    isEditing: Boolean,
    canSend: Boolean,
    onReasoningEffortSelected: (ReasoningEffort) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    if (capabilities.isReasoningSupported) {
        Spacer(modifier = Modifier.width(Spacing.small))
        reasoningEffortChip(effort = capabilities.reasoningEffort, isLoading = isLoading, onEffortSelected = onReasoningEffortSelected)
    }

    // Hidden entirely when disabled in Settings > Voice.
    if (voice.isEnabled) {
        Spacer(modifier = Modifier.width(Spacing.small))
        voiceRecordingControls(controller = voice.controller, enabled = !isLoading)
    }

    Spacer(modifier = Modifier.width(Spacing.medium))
    sendOrStopButton(isBusy = isBusy, isEditing = isEditing, canSend = canSend, onSend = onSend, onStop = onStop)
}

@Composable
private fun inputErrorText(errorMessage: String) {
    Text(
        text = errorMessage,
        style = AppTextStyles.errorText,
        modifier = Modifier.padding(start = Spacing.large, top = Spacing.extraSmall),
    )
}

/**
 * Toggles live web search inclusion in the RAG pipeline.
 *
 * Shown in project sessions when [AppConfig.webSearch.isEnabled] is true. When active, the
 * [HybridContentRetriever] includes live web results in its RRF fusion.
 */
@Composable
private fun webSearchRagChip(
    active: Boolean,
    isLoading: Boolean,
    onToggle: () -> Unit,
) {
    themedTooltip(
        text = if (active) {
            stringResource("chat.rag.web_search.tooltip.on")
        } else {
            stringResource("chat.rag.web_search.tooltip.off")
        },
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (active) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                AppColors.surfaceColor(AppColors.Elevation.RAISED)
            },
            tonalElevation = if (active) 2.dp else 0.dp,
            modifier = Modifier
                .height(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    enabled = !isLoading,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onToggle,
                )
                .pointerHoverIcon(PointerIcon.Hand),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                modifier = Modifier.padding(horizontal = Spacing.small),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Language,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = if (active) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        AppColors.tertiaryIconColor()
                    },
                )
                Text(
                    text = stringResource("chat.rag.web_search.chip"),
                    style = AppTextStyles.hint,
                    color = if (active) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        AppColors.tertiaryIconColor()
                    },
                )
            }
        }
    }
}

/**
 * Shows [suggestion] after the input's text in [color], without adding it to the text. The cursor can't go into it:
 * a click on it puts the cursor at the end of the text.
 */
internal fun ghostSuggestion(suggestion: String, color: Color): OutputTransformation = OutputTransformation {
    val start = length
    append(suggestion)
    addStyle(SpanStyle(color = color), start, length)
}
