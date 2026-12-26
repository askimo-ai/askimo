/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.chat.domain.ChatDirective
import io.askimo.core.chat.domain.DirectiveScope
import io.askimo.core.chat.domain.ResourceCollection
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.chat.service.ResourceCollectionService
import io.askimo.core.chat.service.SuggestionService
import io.askimo.core.chat.util.FileContentExtractor
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.event.internal.ImageCapabilityDetectedEvent
import io.askimo.core.event.internal.McpInstancesChangedEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.event.internal.ReasoningEffortChangedEvent
import io.askimo.core.event.internal.ThinkingSupportDetectedEvent
import io.askimo.core.event.internal.ToolSupportDetectedEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.intent.ToolRegistry
import io.askimo.core.intent.requiresApproval
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.mcp.McpInstanceService
import io.askimo.core.mcp.McpServerInfo
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.core.providers.ModelCapabilitiesCache
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ReasoningEffort
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexStatus
import io.askimo.core.util.TimeUtil
import io.askimo.core.util.formatFileSize
import io.askimo.ui.common.components.indexStatusIcon
import io.askimo.ui.common.components.indexStatusLabel
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalFontScale
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.accessibleFocusable
import io.askimo.ui.common.ui.themedRichTooltip
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.session.manageDirectivesDialog
import io.askimo.ui.session.newDirectiveDialog
import io.askimo.ui.voice.VoiceRecordingState
import io.askimo.ui.voice.rememberVoiceRecordingController
import io.askimo.ui.voice.voiceModelRequiredDialog
import io.askimo.ui.voice.voiceRecordingControls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.java.KoinJavaComponent
import java.awt.Cursor
import java.io.File
import java.util.UUID
import kotlin.collections.minus
import kotlin.collections.plus
import kotlin.ranges.coerceIn
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

private val log = currentFileLogger()

/**
 * Reusable chat input field component with attachment support.
 *
 * @param inputText Current input text value
 * @param onInputTextChange Callback when input text changes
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
    inputText: TextFieldValue,
    onInputTextChange: (TextFieldValue) -> Unit,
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

    // Creation mode (Chat, Image, ...); resets to Chat when the session changes.
    var creationMode by remember(sessionId) { mutableStateOf<CreationMode>(CreationMode.Chat) }

    // Current provider/model — reactive to switches.
    val appParams = AppContext.getInstance().params
    val resolvedProvider: ModelProvider? = appParams.activeProviderType.takeIf { it != ModelProvider.UNKNOWN }
    val currentModel: String = appParams.model

    // Whether the current model supports extended reasoning.
    var isReasoningSupported by remember(resolvedProvider, currentModel) {
        mutableStateOf(
            resolvedProvider != null && currentModel.isNotBlank() && ModelCapabilitiesCache.supportsThinking(resolvedProvider, currentModel),
        )
    }

    // Tool-calling support; disabled only after a probe returns false (unknown stays enabled).
    var canModelUseTools by remember(resolvedProvider, currentModel) {
        mutableStateOf(
            if (resolvedProvider != null && currentModel.isNotBlank() &&
                ModelCapabilitiesCache.hasTestedToolSupport(resolvedProvider, currentModel)
            ) {
                ModelCapabilitiesCache.supportsTools(resolvedProvider, currentModel)
            } else {
                true // Not yet probed — optimistically keep enabled
            },
        )
    }

    // Update when the thinking-support probe result arrives for the active model.
    LaunchedEffect(resolvedProvider, currentModel) {
        EventBus.internalEvents.collect { event ->
            if (event is ThinkingSupportDetectedEvent &&
                event.provider == resolvedProvider &&
                event.model == currentModel
            ) {
                isReasoningSupported = event.isThinkingSupported
            }
        }
    }

    // Update when the tool-support probe result arrives for the active model.
    LaunchedEffect(resolvedProvider, currentModel) {
        EventBus.internalEvents.collect { event ->
            if (event is ToolSupportDetectedEvent &&
                event.provider == resolvedProvider &&
                event.model == currentModel
            ) {
                canModelUseTools = event.areToolsSupported
            }
        }
    }

    // Whether the current model supports native image generation (in-chat).
    var isNativeImageGenerationSupported by remember(resolvedProvider, currentModel) {
        mutableStateOf(
            if (resolvedProvider != null && currentModel.isNotBlank()) {
                ModelCapabilitiesCache.supportsImage(resolvedProvider, currentModel)
            } else {
                false
            },
        )
    }

    val configuredImageModel = appParams.activeInstance?.run { settings.imageModel }.orEmpty()
    val hasConfiguredImageModel = configuredImageModel.isNotBlank()
    val providerNotSetLabel = stringResource("provider.not.set")
    val missingImageModelTitle = stringResource("chat.image.model.missing.title")

    // Update when the image-capability probe result arrives for the active model.
    LaunchedEffect(resolvedProvider, currentModel) {
        EventBus.internalEvents.collect { event ->
            if (event is ImageCapabilityDetectedEvent &&
                event.provider == resolvedProvider &&
                event.model == currentModel
            ) {
                isNativeImageGenerationSupported = event.isNativeImageSupported
            }
        }
    }

    // Reasoning effort state; synced from cache on provider/model change so `remember`
    // itself never re-runs on dropdown clicks.
    var reasoningEffort by remember { mutableStateOf(ReasoningEffort.DEFAULT) }
    var isReasoningDropdownVisible by remember { mutableStateOf(false) }
    val reasoningEffortScope = rememberCoroutineScope()

    // Sync from cache whenever the active provider/model changes.
    LaunchedEffect(resolvedProvider, currentModel) {
        reasoningEffort = if (resolvedProvider != null && currentModel.isNotBlank()) {
            ModelCapabilitiesCache.getReasoningLevel(resolvedProvider, currentModel)
        } else {
            ReasoningEffort.DEFAULT
        }
    }

    // Called only from the dropdown's onClick (not a LaunchedEffect on reasoningEffort), since
    // that state also changes on session switches and we only want to broadcast real user edits.
    fun updateReasoningEffort(effort: ReasoningEffort) {
        reasoningEffort = effort
        if (isReasoningSupported && resolvedProvider != null && currentModel.isNotBlank()) {
            ModelCapabilitiesCache.setReasoningLevel(resolvedProvider, currentModel, effort)
            reasoningEffortScope.launch {
                EventBus.emit(
                    ReasoningEffortChangedEvent(
                        provider = resolvedProvider,
                        model = currentModel,
                        newEffort = effort,
                    ),
                )
            }
        }
    }

    // Session-scoped web-search-in-RAG toggle. Resets when the session changes.
    var useWebSearchInRag by remember(sessionId) { mutableStateOf(false) }

    // Cache the enabled flag off the UI thread — AppConfig.webSearch hits the OS keychain
    // on every call, which would otherwise block the first composition.
    var isWebSearchEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        isWebSearchEnabled = withContext(Dispatchers.IO) { AppConfig.webSearch.isEnabled }
    }

    // ── Voice input (🎤) ─────────────────────────────────────────────────────
    // Cache off the UI thread like webSearchEnabled above — AppConfig.voice also hits the
    // keychain. Hidden entirely when disabled; unlike before, a not-yet-downloaded
    // LOCAL_WHISPER_FFM model no longer hides the mic — attempting to record instead shows
    // voiceModelRequiredDialog (see voiceRecordingController.modelDownloadPromptRequested below).
    var isVoiceInputEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val voice = withContext(Dispatchers.IO) { AppConfig.voice }
        isVoiceInputEnabled = voice.isEnabled
    }

    // Directives chip popup / dialog state
    var isDirectivePopupExpanded by remember { mutableStateOf(false) }
    var isNewDirectiveDialogVisible by remember { mutableStateOf(false) }
    var isManageDirectivesDialogVisible by remember { mutableStateOf(false) }

    val directiveService = remember {
        KoinJavaComponent.get<ChatDirectiveService>(ChatDirectiveService::class.java)
    }
    var availableDirectives by remember { mutableStateOf<List<ChatDirective>>(emptyList()) }
    var defaultDirectiveId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        availableDirectives = directiveService.listAllDirectives()
        defaultDirectiveId = directiveService.getGlobalDefaultDirectiveId()
    }

    // ── Inline autocomplete (ghost text) ────────────────────────────────────────
    // Suggests the remainder of a previously-sent message, like shell history
    // autocomplete. Accept with Tab, dismiss with Escape (see key handler below).
    val suggestionService = remember {
        KoinJavaComponent.get<SuggestionService>(SuggestionService::class.java)
    }
    var inlineSuggestion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(inputText.text, inputText.selection, sessionId) {
        val text = inputText.text
        val isCursorAtEnd = inputText.selection.start == text.length
        inlineSuggestion = null // clear stale suggestion immediately; avoid accepting a suffix for old text
        if (text.isNotBlank() && isCursorAtEnd) {
            delay(150.milliseconds) // debounce — avoid recompute on every keystroke
            inlineSuggestion = withContext(Dispatchers.IO) {
                suggestionService.suggest(text, sessionId)
            }
        }
    }

    // Resource Collections chip state (see ChatActions.setActiveResourceCollections). At most
    // one collection is selectable; it feeds the RAG retriever like a project's knowledge
    // sources (see ChatSessionService.createRetrieverForContainer).
    var isResourceCollectionsPopupExpanded by remember { mutableStateOf(false) }
    val resourceCollectionService = remember {
        KoinJavaComponent.get<ResourceCollectionService>(ResourceCollectionService::class.java)
    }
    var availableResourceCollections by remember { mutableStateOf<List<ResourceCollection>>(emptyList()) }
    LaunchedEffect(Unit) {
        availableResourceCollections = withContext(Dispatchers.IO) {
            resourceCollectionService.getAllCollections()
        }
    }
    // Refresh on each popup open so collections created/edited elsewhere (e.g. the sidebar)
    // show up without a full reload.
    LaunchedEffect(isResourceCollectionsPopupExpanded) {
        if (isResourceCollectionsPopupExpanded) {
            availableResourceCollections = withContext(Dispatchers.IO) {
                resourceCollectionService.getAllCollections()
            }
        }
    }

    // State for resizable text field.
    val fontScale = LocalFontScale.current
    val inlineControlsBottomPadding = 44.dp
    val lineHeight = 20.dp * fontScale
    val padding = 36.dp
    val defaultTextFieldHeight = (padding + lineHeight + inlineControlsBottomPadding)
        .coerceAtLeast(104.dp)
    // Re-key on fontScale so the height resets when the user changes font size mid-session.
    var textFieldHeight by remember(sessionId, fontScale) { mutableStateOf(defaultTextFieldHeight) }
    var isManuallyResized by remember(sessionId, fontScale) { mutableStateOf(false) }

    // Measured text-block height (TextMeasurer) instead of lineHeight * lineCount, avoiding
    // per-line rounding drift when the font's actual line height differs from our constant.
    var textFieldWidthPx by remember { mutableStateOf(0f) }
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val measurementTextStyle = AppTextStyles.input
    val measuredTextHeight = remember(inputText.text, textFieldWidthPx, measurementTextStyle) {
        // Subtract OutlinedTextField's default horizontal content padding (M3 spec) so the
        // measured width matches the actual space available for text.
        val horizontalPaddingPx = with(density) { 32.dp.toPx() }
        val availableWidthPx = (textFieldWidthPx - horizontalPaddingPx).coerceAtLeast(0f).toInt()
        if (inputText.text.isEmpty() || availableWidthPx <= 0) {
            lineHeight
        } else {
            val layoutResult = textMeasurer.measure(
                text = AnnotatedString(inputText.text),
                style = measurementTextStyle,
                constraints = Constraints(maxWidth = availableWidthPx),
                softWrap = true,
            )
            with(density) { layoutResult.size.height.toDp() }
        }
    }

    // Approximate height per line, adjustable based on text style.
    val calculatedHeight = measuredTextHeight + padding + inlineControlsBottomPadding
    val maxVisibleInputLines = ((textFieldHeight - inlineControlsBottomPadding - 1.dp - 32.dp) / lineHeight)
        .toInt()
        .coerceAtLeast(1)

    // Reset height and creation mode to default when message is sent (detected by empty input text)
    LaunchedEffect(inputText.text) {
        if (inputText.text.isEmpty()) {
            textFieldHeight = defaultTextFieldHeight
            isManuallyResized = false
            creationMode = CreationMode.Chat
        }
    }

    // Focus input field when entering edit mode
    LaunchedEffect(editingMessage) {
        if (editingMessage != null) {
            inputFocusRequester.requestFocus()
        }
    }

    val selectFileTitle = stringResource("chat.select.file")
    val scope = rememberCoroutineScope()

    // Always reflects the latest inputText (via rememberUpdatedState) so edits made while
    // transcription is in flight aren't overwritten by a stale snapshot.
    val latestInputText by rememberUpdatedState(inputText)

    // Snapshot of inputText.text taken the moment live dictation first starts overwriting the
    // field (see the liveTranscript LaunchedEffect below) — null whenever we're not currently
    // live-overwriting it. Needed because once live updates start replacing the field's content
    // with "<base> <liveTranscript>", `latestInputText` itself is no longer a reliable "what did
    // the user have typed before dictation" snapshot — only matters for providers that implement
    // StreamingSpeechToTextService (currently whisper.cpp); for everything else this just stays
    // null and onTranscript falls back to its original latestInputText-based behavior.
    var voiceLiveBaseText by remember { mutableStateOf<String?>(null) }

    // Shared voice-recording lifecycle (mic capture, waveform, auto-stop timer, STT) — see
    // io.askimo.ui.voice.VoiceRecordingController. onTranscript inserts the transcript and
    // optionally auto-sends (see AppConfig.voice.autoSendTranscript).
    val voiceRecordingController = rememberVoiceRecordingController(
        busy = isLoading,
        onTranscript = { transcript ->
            val currentText = voiceLiveBaseText ?: latestInputText.text
            val newText = if (currentText.isBlank()) {
                transcript
            } else {
                "$currentText $transcript"
            }
            onInputTextChange(
                TextFieldValue(text = newText, selection = TextRange(newText.length)),
            )
            voiceLiveBaseText = null

            // Hands-free mode: auto-send instead of waiting for the user to press Send.
            // Off by default — see AppConfig.voice.autoSendTranscript.
            scope.launch {
                val shouldAutoSend = withContext(Dispatchers.IO) { AppConfig.voice.shouldAutoSendTranscript }
                if (shouldAutoSend && newText.isNotBlank() && !isLoading) {
                    onSendMessage(creationMode)
                }
            }
        },
    )
    val toggleVoiceRecording: () -> Unit = {
        if (isVoiceInputEnabled) voiceRecordingController.toggle()
    }

    // Live captions — writes the growing transcript straight into the input
    // field as it arrives, instead of only after the recording stops. Only ever fires for a
    // streaming-capable STT provider (currently whisper.cpp via FFM); liveTranscript stays blank
    // for every other provider, so this is a no-op for them.
    LaunchedEffect(voiceRecordingController.liveTranscript) {
        val transcript = voiceRecordingController.liveTranscript
        if (voiceRecordingController.voiceRecordingState == VoiceRecordingState.RECORDING && transcript.isNotBlank()) {
            val base = voiceLiveBaseText ?: latestInputText.text.also { voiceLiveBaseText = it }
            val combined = if (base.isBlank()) transcript else "$base $transcript"
            onInputTextChange(TextFieldValue(text = combined, selection = TextRange(combined.length)))
        }
    }

    // Reset the live-overwrite snapshot only once IDLE (not just "left RECORDING") — leaving
    // RECORDING also fires the instant stopping transitions to TRANSCRIBING, which raced with the
    // in-flight onTranscript still needing this snapshot and caused it to double the transcript.
    LaunchedEffect(voiceRecordingController.voiceRecordingState) {
        if (voiceRecordingController.voiceRecordingState == VoiceRecordingState.IDLE) {
            voiceLiveBaseText = null
        }
    }

    // Keep the parent's copy of (enabled, toggle) fresh whenever voiceInputEnabled changes
    LaunchedEffect(isVoiceInputEnabled) {
        onVoiceToggleHandlerReady?.invoke(isVoiceInputEnabled, toggleVoiceRecording)
    }

    // ── Rotating placeholder hints ─────────────────────────────────────────────
    // Cycles discoverability hints (attach, directives, collections) while input is empty
    // and the AI isn't responding.
    val placeholderHints = buildList {
        add(placeholder)
        add(
            stringResource(
                "chat.input.placeholder.hint.attach",
                KeyMapManager.AppShortcut.ATTACH_FILE.getDisplayString(),
            ),
        )
        add(stringResource("chat.input.placeholder.hint.directive"))
        // Same condition as the Collections chip, so the hint never points at a hidden control.
        if (onActiveResourceCollectionsChange != null && !isProjectSession) {
            add(stringResource("chat.input.placeholder.hint.collection"))
        }
    }
    var placeholderIndex by remember { mutableStateOf(0) }
    val activePlaceholder = if (inputText.text.isEmpty() && !isLoading && !isThinking) {
        placeholderHints[placeholderIndex % placeholderHints.size]
    } else {
        placeholder
    }
    LaunchedEffect(inputText.text, isLoading, isThinking) {
        if (inputText.text.isEmpty() && !isLoading && !isThinking) {
            while (true) {
                delay(5_000L.milliseconds)
                placeholderIndex = (placeholderIndex + 1) % placeholderHints.size
            }
        } else {
            placeholderIndex = 0
        }
    }
    val openFileDialog = {
        scope.launch {
            val paths = FileDialogUtils.pickFilePaths(selectFileTitle)
            if (paths.isNotEmpty()) {
                try {
                    val maxFileSizeBytes = AppConfig.indexing.maxFileBytes
                    val files = paths.map { File(it) }
                    val invalidFiles = files.filter { it.length() > maxFileSizeBytes }

                    if (invalidFiles.isNotEmpty()) {
                        val firstInvalidFile = invalidFiles.first()
                        EventBus.post(
                            AppErrorEvent(
                                title = "File Too Large",
                                message = "File '${firstInvalidFile.name}' is too large (${formatFileSize(firstInvalidFile.length())}). Maximum allowed size is ${formatFileSize(maxFileSizeBytes)}.",
                            ),
                        )
                    } else {
                        val newAttachments = files.map { file ->
                            FileAttachmentDTO(
                                id = UUID.randomUUID().toString(),
                                fileName = file.name,
                                mimeType = file.extension,
                                size = file.length(),
                                createdAt = Clock.System.now(),
                                content = null,
                                filePath = file.absolutePath,
                            )
                        }
                        onAttachmentsChange(attachments + newAttachments)
                    }
                } catch (e: Exception) {
                    log.error("Error adding file attachments: ${e.message ?: e.javaClass.simpleName}", e)
                }
            }
        }
        Unit
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .onImeAwarePreviewKeyEvent(inputText.composition) { keyEvent ->
                val shortcut = KeyMapManager.handleKeyEvent(keyEvent)
                when {
                    shortcut == KeyMapManager.AppShortcut.ATTACH_FILE -> {
                        if (!isLoading) {
                            openFileDialog()
                            true
                        } else {
                            false
                        }
                    }

                    shortcut == KeyMapManager.AppShortcut.TOGGLE_VOICE_RECORDING -> {
                        if (isVoiceInputEnabled && !isLoading) {
                            toggleVoiceRecording()
                            true
                        } else {
                            false
                        }
                    }

                    else -> false
                }
            },
    ) {
        // Edit mode banner
        if (editingMessage != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Spacing.small),
                colors = AppColors.cardColors(AppColors.Elevation.ACCENT),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Spacing.medium),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = null,
                            tint = AppColors.contentColorFor(AppColors.Elevation.ACCENT),
                        )
                        Text(
                            text = editingMessage.timestamp?.let { timestamp ->
                                val formattedTime = TimeUtil.formatDisplay(timestamp)
                                stringResource("message.editing.banner.from", formattedTime)
                            } ?: stringResource("message.editing.banner"),
                            style = AppTextStyles.body,
                            color = AppColors.contentColorFor(AppColors.Elevation.ACCENT),
                        )
                    }
                    IconButton(
                        onClick = onCancelEdit,
                        modifier = Modifier
                            .size(32.dp)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource("message.cancel.edit"),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // File attachments display
        if (attachments.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                attachments.forEach { attachment ->
                    fileAttachmentItem(
                        attachment = attachment,
                        onRemove = {
                            onAttachmentsChange(attachments - attachment)
                        },
                    )
                }
            }
        }

        // Wrap in BoxWithConstraints to get max available height
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
        ) {
            val maxAvailableHeight = maxHeight
            val maxTextFieldHeight = (maxAvailableHeight * 0.5f).coerceAtLeast(defaultTextFieldHeight)

            // Auto-calculate height if not manually resized
            LaunchedEffect(sessionId, calculatedHeight, isManuallyResized) {
                if (!isManuallyResized) {
                    textFieldHeight = calculatedHeight.coerceIn(defaultTextFieldHeight, maxTextFieldHeight)
                }
            }

            Column {
                // Resize handle, scoped to the text field column so it doesn't overlap the send button.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED))
                        .pointerHoverIcon(
                            PointerIcon(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)),
                        )
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { change, dragAmount ->
                                change.consume()
                                val newHeight = textFieldHeight - dragAmount.toDp()
                                textFieldHeight = newHeight.coerceIn(defaultTextFieldHeight, maxTextFieldHeight)
                                isManuallyResized = true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    // Visual grip indicator
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .background(
                                AppColors.tertiaryIconColor(),
                                RoundedCornerShape(2.dp),
                            ),
                    )
                }

                // Custom two-section input container:
                // ┌─────────────────────────────────────────┐
                // │  Text area  (weight 1f, scrollable)     │
                // ├─────────────────────────────────────────┤
                // │  Controls row  (fixed height)           │
                // └─────────────────────────────────────────┘
                // Text can never overlap the controls because they are structurally separate.
                val interactionSource = remember { MutableInteractionSource() }
                val isFocused by interactionSource.collectIsFocusedAsState()
                val containerBorderColor = when {
                    errorMessage != null -> MaterialTheme.colorScheme.error
                    isFocused -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.outlineVariant
                }
                val containerBorderWidth = if (isFocused || errorMessage != null) 2.dp else 1.dp
                // Resolved in composable scope — AppColors.tertiaryIconColor() is @Composable
                // and can't be called from the VisualTransformation lambda below (runs outside
                // composition).
                val ghostTextColor = AppColors.tertiaryIconColor()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(textFieldHeight)
                        .border(containerBorderWidth, containerBorderColor, RoundedCornerShape(4.dp))
                        .clip(RoundedCornerShape(4.dp)),
                ) {
                    // ── Text area ──────────────────────────────────────────────────
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = onInputTextChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .focusRequester(inputFocusRequester)
                            .onGloballyPositioned { coordinates ->
                                textFieldWidthPx = coordinates.size.width.toFloat()
                            }
                            .onImeAwarePreviewKeyEvent(inputText.composition) { keyEvent ->
                                val isKeyDown = keyEvent.type == KeyEventType.KeyDown
                                val suggestion = inlineSuggestion
                                val shortcut = KeyMapManager.handleKeyEvent(keyEvent)
                                when {
                                    // Accept inline suggestion with Tab.
                                    keyEvent.key == Key.Tab && isKeyDown && suggestion != null -> {
                                        val newText = inputText.text + suggestion
                                        onInputTextChange(
                                            TextFieldValue(text = newText, selection = TextRange(newText.length)),
                                        )
                                        inlineSuggestion = null
                                        true
                                    }

                                    // Dismiss inline suggestion with Escape, without consuming
                                    // the event further (e.g. other Escape handlers elsewhere).
                                    keyEvent.key == Key.Escape && isKeyDown && suggestion != null -> {
                                        inlineSuggestion = null
                                        true
                                    }

                                    shortcut == KeyMapManager.AppShortcut.NEW_LINE -> {
                                        inlineSuggestion = null
                                        val cursorPosition = inputText.selection.start
                                        val textBeforeCursor = inputText.text.substring(0, cursorPosition)
                                        val textAfterCursor = inputText.text.substring(cursorPosition)
                                        val newText = textBeforeCursor + "\n" + textAfterCursor
                                        val newCursorPosition = cursorPosition + 1
                                        onInputTextChange(
                                            TextFieldValue(
                                                text = newText,
                                                selection = TextRange(newCursorPosition),
                                            ),
                                        )
                                        true
                                    }

                                    shortcut == KeyMapManager.AppShortcut.SEND_MESSAGE -> {
                                        if (inputText.text.isNotBlank() && !isLoading && !isThinking) {
                                            inlineSuggestion = null
                                            onSendMessage(creationMode)
                                        }
                                        true
                                    }

                                    else -> false
                                }
                            },
                        textStyle = AppTextStyles.input,
                        placeholder = { Text(activePlaceholder, style = AppTextStyles.input) },
                        maxLines = maxVisibleInputLines,
                        interactionSource = interactionSource,
                        visualTransformation = remember(inlineSuggestion, ghostTextColor) {
                            val suffix = inlineSuggestion
                            if (suffix.isNullOrEmpty()) {
                                VisualTransformation.None
                            } else {
                                VisualTransformation { text ->
                                    val originalLength = text.length
                                    val annotated = buildAnnotatedString {
                                        append(text)
                                        withStyle(SpanStyle(color = ghostTextColor)) {
                                            append(suffix)
                                        }
                                    }
                                    // The suggestion is appended past the real text's length,
                                    // so forward mapping is 1:1, but reverse mapping must clamp
                                    // any offset within the ghost suffix back to the end of the
                                    // real text — OffsetMapping.Identity assumes transformed and
                                    // original lengths match, which isn't true here and crashes
                                    // (transformedToOriginal returned invalid mapping).
                                    val offsetMapping = object : OffsetMapping {
                                        override fun originalToTransformed(offset: Int): Int = offset
                                        override fun transformedToOriginal(offset: Int): Int = offset.coerceAtMost(originalLength)
                                    }
                                    TransformedText(annotated, offsetMapping)
                                }
                            }
                        },
                        // Border is provided by the outer container; keep OutlinedTextField's own border transparent.
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            errorBorderColor = Color.Transparent,
                            focusedLabelColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            cursorColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    )

                    // ── Controls row ───────────────────────────────────────────────
                    // Layout: [attach | image | tools | directive | image-mode-chip] <spacer> [memory | reasoning chip | voice | send/stop]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(inlineControlsBottomPadding)
                            .padding(horizontal = Spacing.small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // ── Left: action controls ──────────────────────────────────
                        themedTooltip(
                            text = stringResource(
                                "chat.attach.file",
                                KeyMapManager.AppShortcut.ATTACH_FILE.getDisplayString(),
                            ),
                        ) {
                            IconButton(
                                onClick = openFileDialog,
                                enabled = !isLoading,
                                modifier = Modifier
                                    .size(28.dp)
                                    .pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.AttachFile,
                                    contentDescription = stringResource("chat.attach.file.menu"),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(Spacing.micro))

                        // Image button — only shown for models without native image generation.
                        if (!isNativeImageGenerationSupported) {
                            themedTooltip(
                                text = stringResource("chat.create.image.menu"),
                            ) {
                                IconButton(
                                    onClick = {
                                        if (creationMode is CreationMode.Image) {
                                            creationMode = CreationMode.Chat
                                        } else if (!hasConfiguredImageModel) {
                                            // Keep icon visible but prevent toggling into image mode
                                            creationMode = CreationMode.Chat
                                            val providerName = resolvedProvider?.name ?: providerNotSetLabel
                                            EventBus.post(
                                                AppErrorEvent(
                                                    title = missingImageModelTitle,
                                                    message = LocalizationManager.getString("chat.image.model.missing.message", providerName),
                                                ),
                                            )
                                        } else {
                                            creationMode = CreationMode.Image
                                        }
                                    },
                                    enabled = !isLoading,
                                    colors = if (creationMode is CreationMode.Image) {
                                        AppColors.primaryIconButtonColors()
                                    } else {
                                        IconButtonDefaults.iconButtonColors()
                                    },
                                    modifier = Modifier
                                        .size(28.dp)
                                        .pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(
                                        Icons.Default.Image,
                                        contentDescription = stringResource("chat.create.image.menu"),
                                        tint = if (creationMode is CreationMode.Image) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(Spacing.extraSmall))
                        }

                        toolsIndicatorButton(
                            isLoading = isLoading,
                            enabledServerIds = enabledServerIds,
                            onEnabledServerIdsChange = { updated ->
                                onEnabledServerIdsChange?.invoke(updated)
                            },
                            onNavigateToMcpSettings = onNavigateToMcpSettings,
                            iconSize = 28.dp,
                            modelSupportsTools = canModelUseTools,
                        )

                        // ── Directive chip — inline in controls row ─────────────────
                        Spacer(modifier = Modifier.width(Spacing.extraSmall))
                        directiveChip(
                            availableDirectives = availableDirectives,
                            selectedDirective = selectedDirective,
                            isLoading = isLoading,
                            onToggleDirective = onToggleDirective,
                            directivePopupExpanded = isDirectivePopupExpanded,
                            onDirectivePopupExpandedChange = { isDirectivePopupExpanded = it },
                            onShowNewDirectiveDialog = { isNewDirectiveDialogVisible = true },
                            onShowManageDirectivesDialog = { isManageDirectivesDialogVisible = true },
                        )

                        // ── Resource Collections chip — persistent selection (see
                        // ChatActions.setActiveResourceCollections). At most one collection is
                        // active per session, feeding the RAG retriever like a project's
                        // knowledge sources when the session has no project.
                        if (onActiveResourceCollectionsChange != null && !isProjectSession) {
                            Spacer(modifier = Modifier.width(Spacing.extraSmall))
                            resourceCollectionsChip(
                                availableCollections = availableResourceCollections,
                                activeCollectionIds = activeResourceCollectionIds,
                                isLoading = isLoading,
                                onToggleCollection = { collectionId ->
                                    val updated = if (collectionId in activeResourceCollectionIds) {
                                        emptyList()
                                    } else {
                                        listOf(collectionId)
                                    }
                                    onActiveResourceCollectionsChange(updated)
                                },
                                popupExpanded = isResourceCollectionsPopupExpanded,
                                onPopupExpandedChange = { isResourceCollectionsPopupExpanded = it },
                                onNavigateToResourceCollections = onNavigateToResourceCollections,
                            )
                        }

                        // ── Web search in RAG chip — only in project sessions when web search is configured ──
                        if (isProjectSession && isWebSearchEnabled) {
                            Spacer(modifier = Modifier.width(Spacing.extraSmall))
                            webSearchRagChip(
                                active = useWebSearchInRag,
                                isLoading = isLoading,
                                onToggle = {
                                    useWebSearchInRag = !useWebSearchInRag
                                    onWebSearchInRagChange?.invoke(useWebSearchInRag)
                                },
                            )
                        }

                        // Image mode chip — shown only when the user has explicitly toggled to
                        // Image mode on a model without native image generation.
                        if (creationMode is CreationMode.Image && !isNativeImageGenerationSupported) {
                            Spacer(modifier = Modifier.width(Spacing.extraSmall))
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                tonalElevation = 2.dp,
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.micro, bottom = Spacing.micro),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource("chat.create.image.mode"),
                                        style = AppTextStyles.hint,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource("chat.create.image.mode.cancel"),
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable { creationMode = CreationMode.Chat }
                                            .pointerHoverIcon(PointerIcon.Hand),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                        }

                        // ── Push right-side controls to the far right ─────────────
                        Spacer(modifier = Modifier.weight(1f))

                        // ── Memory usage chip — grouped with reasoning chip on far right ──
                        memoryUsageChip(
                            utilization = memoryUtilization,
                            pressureLevel = memoryPressureLevel,
                            isCompressing = isCompressing,
                            isContextSizeLearned = isContextSizeLearned,
                            onCompress = onCompressMemory,
                            usedTokens = memoryUsedTokens,
                            budgetTokens = memoryBudgetTokens,
                        )

                        // Reasoning effort chip — shown only for models that support it;
                        // positioned far right as a model-setting indicator.
                        if (isReasoningSupported) {
                            Spacer(modifier = Modifier.width(Spacing.small))
                            Box {
                                themedTooltip(text = stringResource("chat.reasoning.effort.tooltip")) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        tonalElevation = 2.dp,
                                        modifier = Modifier
                                            .clickable(
                                                enabled = !isLoading,
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = { isReasoningDropdownVisible = true },
                                            )
                                            .pointerHoverIcon(PointerIcon.Hand),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(
                                                start = Spacing.small,
                                                end = Spacing.small,
                                                top = Spacing.micro,
                                                bottom = Spacing.micro,
                                            ),
                                            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = stringResource("chat.reasoning.effort.label") + ":",
                                                style = AppTextStyles.hint,
                                                color = AppColors.secondaryIconColor(),
                                            )
                                            Text(
                                                text = reasoningEffort.value.replaceFirstChar { it.uppercase() },
                                                style = AppTextStyles.hint,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            )
                                            Icon(
                                                imageVector = Icons.Default.KeyboardArrowDown,
                                                contentDescription = null,
                                                modifier = Modifier.size(12.dp),
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            )
                                        }
                                    }
                                }

                                dropdownMenu(
                                    expanded = isReasoningDropdownVisible,
                                    onDismissRequest = { isReasoningDropdownVisible = false },
                                ) {
                                    ReasoningEffort.entries.forEach { effort ->
                                        val label = when (effort) {
                                            ReasoningEffort.OFF -> stringResource("chat.reasoning.effort.off")
                                            ReasoningEffort.LOW -> stringResource("chat.reasoning.effort.low")
                                            ReasoningEffort.MEDIUM -> stringResource("chat.reasoning.effort.medium")
                                            ReasoningEffort.HIGH -> stringResource("chat.reasoning.effort.high")
                                        }
                                        val description = when (effort) {
                                            ReasoningEffort.OFF -> stringResource("chat.reasoning.effort.off.description")
                                            ReasoningEffort.LOW -> stringResource("chat.reasoning.effort.low.description")
                                            ReasoningEffort.MEDIUM -> stringResource("chat.reasoning.effort.medium.description")
                                            ReasoningEffort.HIGH -> stringResource("chat.reasoning.effort.high.description")
                                        }
                                        themedTooltip(text = description) {
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = label,
                                                        style = AppTextStyles.body,
                                                    )
                                                },
                                                trailingIcon = null,
                                                onClick = {
                                                    updateReasoningEffort(effort)
                                                    isReasoningDropdownVisible = false
                                                },
                                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                                colors = AppColors.menuItemColors(),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // ── Voice input (🎤) — hidden entirely when disabled in Settings > Voice ──
                        // Grouped near Send since it's an input-modality toggle (dictation),
                        // not a content-attachment action like Attach/Image on the left.
                        // Live captions (when supported — see StreamingSpeechToTextService) are
                        // written directly into the input field itself, not shown separately here.
                        if (isVoiceInputEnabled) {
                            Spacer(modifier = Modifier.width(Spacing.small))
                            voiceRecordingControls(
                                controller = voiceRecordingController,
                                enabled = !isLoading,
                            )
                        }

                        // ── Send / Stop button — beside reasoning chip ──────────────
                        Spacer(modifier = Modifier.width(Spacing.medium))
                        if (isLoading || isThinking) {
                            IconButton(
                                onClick = onStopResponse,
                                modifier = Modifier
                                    .size(28.dp)
                                    .pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.Stop,
                                    contentDescription = "Chat stop",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            val sendInteractionSource = remember { MutableInteractionSource() }
                            themedTooltip(
                                text = if (editingMessage != null) {
                                    stringResource("message.update.regenerate")
                                } else {
                                    stringResource("message.send")
                                },
                            ) {
                                IconButton(
                                    onClick = { onSendMessage(creationMode) },
                                    enabled = inputText.text.isNotBlank(),
                                    colors = IconButtonDefaults.filledIconButtonColors(),
                                    interactionSource = sendInteractionSource,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .accessibleFocusable(sendInteractionSource)
                                        .pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(
                                        if (editingMessage != null) Icons.Default.Check else Icons.Default.ArrowUpward,
                                        contentDescription = if (editingMessage != null) {
                                            stringResource("message.update.regenerate")
                                        } else {
                                            stringResource("message.send")
                                        },
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Error text shown below the container
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = AppTextStyles.errorText,
                        modifier = Modifier.padding(start = Spacing.large, top = Spacing.extraSmall),
                    )
                }
            }
        }
    }

    // ── Directive dialogs ────────────────────────────────────────────────────
    // Owned here so the chip is their natural trigger point.
    if (isNewDirectiveDialogVisible) {
        newDirectiveDialog(
            onDismiss = { isNewDirectiveDialogVisible = false },
            onConfirm = { name, content, applyToCurrent ->
                val newDirective = directiveService.createDirective(name, content)
                availableDirectives = directiveService.listAllDirectives()
                if (applyToCurrent) onToggleDirective(newDirective.id)
                isNewDirectiveDialogVisible = false
            },
        )
    }

    if (isManageDirectivesDialogVisible) {
        manageDirectivesDialog(
            directives = availableDirectives,
            onDismiss = { isManageDirectivesDialogVisible = false },
            onAdd = { name, content, applyToCurrent ->
                val newDirective = directiveService.createDirective(name, content)
                availableDirectives = directiveService.listAllDirectives()
                if (applyToCurrent) onToggleDirective(newDirective.id)
            },
            onUpdate = { id, newName, newContent ->
                directiveService.updateDirective(id, newName, newContent)
                availableDirectives = directiveService.listAllDirectives()
            },
            onDelete = { id ->
                directiveService.deleteDirective(id)
                if (selectedDirective == id) onToggleDirective(null)
                availableDirectives = directiveService.listAllDirectives()
            },
            onExport = { directiveService.exportToJson() },
            onImport = { json ->
                val result = directiveService.importFromJson(json)
                availableDirectives = directiveService.listAllDirectives()
                result
            },
            defaultDirectiveId = defaultDirectiveId,
            onSetDefault = { id ->
                directiveService.setGlobalDefaultDirectiveId(id)
                defaultDirectiveId = directiveService.getGlobalDefaultDirectiveId()
            },
        )
    }

    // ── Voice model-required dialog ──────────────────────────────────────────
    // Shown instead of starting a recording when voiceRecordingController.toggle() detects the
    // configured STT provider needs a one-time model download (see VoiceRecordingController's
    // modelDownloadPromptRequested kdoc). Re-opening this after closing it mid-download (e.g. the
    // user clicks 🎤 again before it finishes) is "free" — WhisperModelDownloadManager's download
    // state is app-scoped, so it just picks the same live progress back up.
    if (voiceRecordingController.isModelDownloadPromptRequested) {
        voiceModelRequiredDialog(onDismiss = voiceRecordingController::dismissModelDownloadPrompt)
    }
}

/**
 * Indicator button showing available MCP servers/tools as a count badge; opens a popup
 * with the server/tool hierarchy.
 *
 * @param isLoading Whether the chat is currently loading
 * @param enabledServerIds IDs of the MCP servers whose tools are enabled
 * @param onEnabledServerIdsChange Callback when the set of enabled MCP servers changes
 * @param onNavigateToMcpSettings If provided, the popup offers a link to the MCP settings
 * @param iconSize Height of the button
 * @param modelSupportsTools Whether the current model supports tool calling; the button is disabled otherwise
 */
@Composable
private fun toolsIndicatorButton(
    isLoading: Boolean,
    enabledServerIds: Set<String>,
    onEnabledServerIdsChange: (Set<String>) -> Unit,
    onNavigateToMcpSettings: (() -> Unit)? = null,
    iconSize: Dp = 36.dp,
    modelSupportsTools: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var isToolsPopupVisible by remember { mutableStateOf(false) }
    var mcpServers by remember { mutableStateOf<List<McpServerInfo>>(emptyList()) }
    var isLoadingServers by remember { mutableStateOf(false) }

    // LaunchedEffect(Unit) below never restarts, so loadMcpServers() would otherwise close over
    // stale enabledServerIds/onEnabledServerIdsChange from first composition.
    val currentEnabledServerIds by rememberUpdatedState(enabledServerIds)
    val currentOnEnabledServerIdsChange by rememberUpdatedState(onEnabledServerIdsChange)

    // serverId:toolName -> locally-set value not yet confirmed by a reload that reflects it.
    // Prevents a slow/racy background reload (triggered by this or another toggle's
    // McpInstancesChangedEvent) from reverting a checkbox the user just clicked.
    val pendingToolSelections = remember { mutableMapOf<String, Boolean>() }

    // Get services
    val globalMcpService = remember {
        try {
            KoinJavaComponent.get<McpInstanceService>(
                McpInstanceService::class.java,
            )
        } catch (_: Exception) {
            null
        }
    }

    // Load MCP servers eagerly once attached. Backed by McpInstanceService.listActiveMcpServers,
    // which caches the server/tool list across all chat sessions
    suspend fun loadMcpServers() {
        isLoadingServers = true
        val builtInTools = ToolRegistry.getIntentBased()
        val builtInServer = if (builtInTools.isNotEmpty()) {
            listOf(
                McpServerInfo(
                    name = "Askimo Built-in Tools",
                    id = ToolRegistry.BUILTIN_SERVER_ID,
                    isGlobal = true,
                    isBuiltIn = true,
                    tools = builtInTools,
                ),
            )
        } else {
            emptyList()
        }

        val (globalServers, mcpCatalogLoadSucceeded) = withContext(Dispatchers.IO) {
            val result = globalMcpService?.listActiveMcpServers()
            val servers = result?.getOrElse { e ->
                log.error("Error loading active MCP servers", e)
                emptyList()
            }.orEmpty()
            // A failed load still needs a "servers" list to render, but isn't an authoritative
            // empty catalog — don't let a transient failure wipe the enabled-server selection.
            servers to (globalMcpService == null || result?.isSuccess == true)
        }

        // Overlay any not-yet-confirmed local toggle onto the fresh fetch, self-healing once a
        // reload naturally reflects the persisted value, so a slow/racy fetch can't silently
        // flip a checkbox the user just clicked back to its previous state.
        mcpServers = (builtInServer + globalServers).map { server ->
            if (server.isBuiltIn) {
                server
            } else {
                server.copy(
                    tools = server.tools.map { tool ->
                        val key = "${server.id}:${tool.specification.name()}"
                        when (val isPendingSelected = pendingToolSelections[key]) {
                            null -> tool

                            tool.isSelected -> {
                                pendingToolSelections.remove(key)
                                tool
                            }

                            else -> tool.copy(isSelected = isPendingSelected)
                        }
                    },
                )
            }
        }
        isLoadingServers = false

        // Drop any enabled id no longer in the live catalog (server deleted from MCP Manager)
        // and persist the trimmed set, so a stale id doesn't linger or resurface if reused.
        // Skip entirely on a failed catalog load to avoid wiping the selection (see above).
        if (mcpCatalogLoadSucceeded) {
            val liveServerIds = mcpServers.map { it.id }.toSet()
            val reconciledEnabledIds = currentEnabledServerIds.filter { it in liveServerIds }.toSet()
            if (reconciledEnabledIds != currentEnabledServerIds) {
                currentOnEnabledServerIdsChange(reconciledEnabledIds)
            }
        }
    }

    LaunchedEffect(Unit) {
        loadMcpServers()
    }

    // Refresh when MCP instances or tool configs change elsewhere (e.g. the MCP settings
    // screen, or a tool toggle in another session's tools popup).
    LaunchedEffect(Unit) {
        EventBus.internalEvents.collect { event ->
            if (event is McpInstancesChangedEvent) {
                loadMcpServers()
            }
        }
    }

    val totalServers = mcpServers.size
    val enabledServers = mcpServers.count { it.id in enabledServerIds }
    val hasAnyEnabled = enabledServers > 0
    val hasDisabled = enabledServers < totalServers && totalServers > 0

    Box {
        themedTooltip(
            text = when {
                !modelSupportsTools -> stringResource("chat.tools.button.model.no.support")
                hasDisabled -> stringResource("chat.tools.button.disabled", (totalServers - enabledServers).toString())
                else -> stringResource("chat.tools.button")
            },
        ) {
            // Inline chip: [🔧 3] or [🔧 3/5] — avoids all badge clipping issues
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = when {
                    !modelSupportsTools -> AppColors.surfaceColor(AppColors.Elevation.RECESSED)
                    !hasAnyEnabled -> Color.Transparent
                    else -> MaterialTheme.colorScheme.secondaryContainer
                },
                tonalElevation = if (hasAnyEnabled && modelSupportsTools) 2.dp else 0.dp,
                modifier = Modifier
                    .height(iconSize)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        enabled = !isLoading && modelSupportsTools,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { isToolsPopupVisible = true },
                    )
                    .pointerHoverIcon(if (modelSupportsTools) PointerIcon.Hand else PointerIcon.Default),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    modifier = Modifier.padding(horizontal = Spacing.small),
                ) {
                    Icon(
                        Icons.Default.Build,
                        contentDescription = stringResource("chat.tools.button"),
                        tint = when {
                            !modelSupportsTools -> AppColors.tertiaryIconColor()
                            !hasAnyEnabled -> AppColors.tertiaryIconColor()
                            hasAnyEnabled -> MaterialTheme.colorScheme.onSecondaryContainer
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    if (totalServers > 0 && modelSupportsTools) {
                        Text(
                            text = "$enabledServers/$totalServers",
                            style = AppTextStyles.hint,
                            color = if (hasDisabled) {
                                AppColors.tertiaryIconColor()
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                        )
                    }
                }
            }
        }

        if (isToolsPopupVisible) {
            AppComponents.anchoredPopup(
                positionProvider = object : PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: IntRect,
                        windowSize: IntSize,
                        layoutDirection: LayoutDirection,
                        popupContentSize: IntSize,
                    ): IntOffset = IntOffset(
                        x = anchorBounds.left,
                        y = anchorBounds.top - popupContentSize.height - 4,
                    )
                },
                onDismissRequest = { isToolsPopupVisible = false },
                modifier = Modifier.widthIn(min = 300.dp, max = 420.dp),
            ) {
                // Header: title on left, settings icon button on right
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = Spacing.medium,
                            end = Spacing.extraSmall,
                            top = Spacing.small,
                            bottom = Spacing.small,
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource("chat.tools.popup.title"),
                        style = AppTextStyles.sectionTitle,
                    )
                    if (onNavigateToMcpSettings != null) {
                        themedTooltip(text = stringResource("chat.tools.popup.manage")) {
                            IconButton(
                                onClick = {
                                    isToolsPopupVisible = false
                                    onNavigateToMcpSettings()
                                },
                                modifier = Modifier
                                    .size(32.dp)
                                    .pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Outlined.Settings,
                                    contentDescription = stringResource("chat.tools.popup.manage"),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                // Content
                when {
                    isLoadingServers && mcpServers.isEmpty() -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Spacing.medium, vertical = Spacing.medium),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppComponents.loadingSpinner(size = 24.dp)
                            Spacer(modifier = Modifier.width(Spacing.small))
                            Text(stringResource("chat.tools.popup.loading"))
                        }
                    }

                    mcpServers.isEmpty() -> {
                        Text(
                            text = stringResource("chat.tools.popup.no.servers.global"),
                            style = AppTextStyles.bodySecondary,
                            modifier = Modifier.padding(
                                horizontal = Spacing.medium,
                                vertical = Spacing.medium,
                            ),
                        )
                    }

                    else -> {
                        // Server list — scrollable, capped at max height; popup expands freely
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 300.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(Spacing.small),
                            verticalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            mcpServers.forEach { server ->
                                mcpServerItem(
                                    server = server,
                                    isEnabled = server.id in enabledServerIds,
                                    onToggle = {
                                        onEnabledServerIdsChange(
                                            if (server.id in enabledServerIds) {
                                                enabledServerIds - server.id
                                            } else {
                                                enabledServerIds + server.id
                                            },
                                        )
                                    },
                                    onToolSelectedChange = @Suppress("UnsafeLaunchInStreamingCallback") { toolName, selected ->
                                        if (!server.isBuiltIn) {
                                            pendingToolSelections["${server.id}:$toolName"] = selected

                                            // Keep popup state reactive to instant user toggles.
                                            mcpServers = mcpServers.map { currentServer ->
                                                if (currentServer.id == server.id) {
                                                    currentServer.copy(
                                                        tools = currentServer.tools.map { currentTool ->
                                                            if (currentTool.specification.name() == toolName) {
                                                                currentTool.copy(isSelected = selected)
                                                            } else {
                                                                currentTool
                                                            }
                                                        },
                                                    )
                                                } else {
                                                    currentServer
                                                }
                                            }

                                            // Not a streaming/ordered-event callback despite the "onTool*" name —
                                            // a one-shot settings toggle, not shared-state append; plain
                                            // `scope.launch` fire-and-forget is safe here.
                                            scope.launch(Dispatchers.IO) {
                                                globalMcpService?.setToolSelected(server.id, toolName, selected)
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Single MCP server row with a toggle checkbox and a submenu popup listing its tools.
 *
 * Two interaction zones: the checkbox toggles enabled state; the row body opens the
 * read-only tools submenu.
 */
@Composable
private fun mcpServerItem(
    server: McpServerInfo,
    isEnabled: Boolean = true,
    onToggle: () -> Unit = {},
    onToolSelectedChange: (toolName: String, selected: Boolean) -> Unit = { _, _ -> },
) {
    var isToolsSubmenuVisible by remember { mutableStateOf(false) }

    val contentAlpha = if (isEnabled) 1f else 0.4f

    Box {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = AppColors.cardColors(AppColors.Elevation.RAISED),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.extraSmall, end = Spacing.medium, top = Spacing.extraSmall, bottom = Spacing.extraSmall),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompositionLocalProvider(LocalRippleConfiguration provides null) {
                    Checkbox(
                        checked = isEnabled,
                        onCheckedChange = { onToggle() },
                        modifier = Modifier
                            .size(36.dp)
                            .pointerHoverIcon(PointerIcon.Hand),
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(
                            enabled = server.tools.isNotEmpty(),
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                // One-click flow: disabled -> enable + open tools, enabled -> open tools only.
                                if (!isEnabled) onToggle()
                                isToolsSubmenuVisible = true
                            },
                        )
                        .pointerHoverIcon(
                            if (server.tools.isNotEmpty()) PointerIcon.Hand else PointerIcon.Default,
                        )
                        .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Server info
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = server.name,
                                style = AppTextStyles.body,
                                color = if (isEnabled) MaterialTheme.colorScheme.onSurface else AppTextStyles.disabledContent,
                            )
                            if (server.tools.isNotEmpty()) {
                                val badgeTone = if (server.isBuiltIn) AppColors.BadgeTone.BUILT_IN else AppColors.BadgeTone.CUSTOM
                                Badge(
                                    containerColor = AppColors.variantBadgeContainerColor(badgeTone, contentAlpha),
                                    contentColor = AppColors.variantBadgeContentColor(badgeTone, contentAlpha, isEnabled),
                                ) {
                                    Text(
                                        text = server.tools.size.toString(),
                                        style = AppTextStyles.hint,
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (server.isBuiltIn) {
                                stringResource("chat.tools.server.scope.builtin")
                            } else if (server.isGlobal) {
                                stringResource("chat.tools.server.scope.global")
                            } else {
                                stringResource("chat.tools.server.scope.project")
                            },
                            style = AppTextStyles.caption,
                            color = if (isEnabled) MaterialTheme.colorScheme.onSurfaceVariant else AppColors.tertiaryIconColor(),
                        )
                    }

                    // Submenu indicator — only shown when there are tools to browse
                    if (server.tools.isNotEmpty()) {
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = if (isEnabled) MaterialTheme.colorScheme.onSurfaceVariant else AppColors.tertiaryIconColor(),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Submenu popup with tools — top-right of the row to avoid overlapping server rows.
        if (isToolsSubmenuVisible) {
            AppComponents.anchoredPopup(
                positionProvider = object : PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: IntRect,
                        windowSize: IntSize,
                        layoutDirection: LayoutDirection,
                        popupContentSize: IntSize,
                    ): IntOffset {
                        val spacingPx = 8
                        val preferredRightX = anchorBounds.right + spacingPx
                        val fallbackLeftX = anchorBounds.left - popupContentSize.width - spacingPx
                        val x = when {
                            preferredRightX + popupContentSize.width <= windowSize.width -> preferredRightX
                            fallbackLeftX >= 0 -> fallbackLeftX
                            else -> (windowSize.width - popupContentSize.width).coerceAtLeast(0)
                        }

                        val preferredY = anchorBounds.top - spacingPx
                        val y = preferredY.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0))

                        return IntOffset(x = x, y = y)
                    }
                },
                onDismissRequest = { isToolsSubmenuVisible = false },
                modifier = Modifier.widthIn(min = 450.dp, max = 600.dp),
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    server.tools.forEachIndexed { index, tool ->
                        val toolName = tool.specification.name()
                        val toolDescription =
                            tool.specification.description() ?: stringResource("chat.tools.tool.no.description")
                        val canToggleTool = !server.isBuiltIn && tool.isEnabled
                        val isToolSelected = tool.isEnabled && tool.isSelected
                        val isToolApprovalRequired = tool.requiresApproval()
                        val rowBackground = if (index % 2 == 0) {
                            MaterialTheme.colorScheme.surface
                        } else {
                            AppColors.surfaceColor(AppColors.Elevation.RAISED)
                        }

                        Box(modifier = Modifier.background(rowBackground)) {
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(vertical = Spacing.extraSmall),
                                    ) {
                                        CompositionLocalProvider(LocalRippleConfiguration provides null) {
                                            Checkbox(
                                                checked = isToolSelected,
                                                enabled = canToggleTool,
                                                onCheckedChange = { checked ->
                                                    onToolSelectedChange(toolName, checked)
                                                },
                                                modifier = Modifier
                                                    .size(20.dp)
                                                    .pointerHoverIcon(
                                                        if (canToggleTool) PointerIcon.Hand else PointerIcon.Default,
                                                    ),
                                            )
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(Spacing.micro),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(
                                                    text = toolName,
                                                    style = AppTextStyles.body,
                                                )
                                                Spacer(modifier = Modifier.weight(1f))
                                                val approvalTone = if (isToolApprovalRequired) {
                                                    AppColors.warningColor()
                                                } else {
                                                    AppColors.statusIconColor(AppColors.StatusTone.SUCCESS)
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(approvalTone.copy(alpha = 0.15f))
                                                        .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
                                                ) {
                                                    Text(
                                                        text = if (isToolApprovalRequired) {
                                                            stringResource("chat.tools.tool.approval.required")
                                                        } else {
                                                            stringResource("chat.tools.tool.approval.auto")
                                                        },
                                                        style = AppTextStyles.hint,
                                                        color = approvalTone,
                                                    )
                                                }
                                            }
                                            themedTooltip(text = toolDescription, placement = TooltipPlacement.RIGHT) {
                                                Text(
                                                    text = toolDescription,
                                                    style = AppTextStyles.caption,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                },
                                onClick = {
                                    if (canToggleTool) {
                                        onToolSelectedChange(toolName, !isToolSelected)
                                    }
                                },
                                enabled = canToggleTool,
                                colors = AppColors.menuItemColors(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun fileAttachmentItem(
    attachment: FileAttachmentDTO,
    onRemove: () -> Unit,
) {
    var isExpanded by remember { mutableStateOf(false) }
    var previewContent by remember { mutableStateOf<String?>(null) }
    var isLoadingPreview by remember { mutableStateOf(false) }

    // Preview only text files — delegate detection to FileContentExtractor.
    val isTextFile = FileContentExtractor.isTextFile(attachment.fileName)

    LaunchedEffect(isExpanded) {
        if (isExpanded && isTextFile && previewContent == null && !isLoadingPreview) {
            isLoadingPreview = true
            previewContent = withContext(Dispatchers.IO) {
                try {
                    val file = attachment.filePath?.let { File(it) }
                    if (file != null && file.exists() && file.length() < 512 * 1024) {
                        // Read up to 200 lines for preview
                        file.bufferedReader().use { reader ->
                            val lines = reader.readLines()
                            val preview = lines.take(200).joinToString("\n")
                            if (lines.size > 200) {
                                "$preview\n… (${LocalizationManager.getString("chat.attachment.preview.more.lines", lines.size - 200)})"
                            } else {
                                preview
                            }
                        }
                    } else if (file != null && !file.exists()) {
                        LocalizationManager.getString("chat.attachment.preview.file.not.found")
                    } else {
                        LocalizationManager.getString("chat.attachment.preview.too.large")
                    }
                } catch (e: Exception) {
                    LocalizationManager.getString("chat.attachment.preview.cannot.read", e.message.orEmpty())
                }
            }
            isLoadingPreview = false
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isTextFile) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { isExpanded = !isExpanded },
                            ).pointerHoverIcon(PointerIcon.Hand)
                        } else {
                            Modifier
                        },
                    )
                    .padding(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Default.AttachFile,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                    Column {
                        Text(
                            text = attachment.fileName,
                            style = AppTextStyles.caption,
                        )
                        Text(
                            text = formatFileSize(attachment.size),
                            style = AppTextStyles.hint,
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isTextFile) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (isExpanded) "Collapse preview" else "Expand preview",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier
                            .size(24.dp)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource("chat.attachment.remove"),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            // Inline preview panel
            if (isExpanded && isTextFile) {
                HorizontalDivider()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .background(AppColors.surfaceColor(AppColors.Elevation.RAISED))
                        .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                ) {
                    val content = previewContent
                    when {
                        isLoadingPreview -> {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppComponents.loadingSpinner(size = 14.dp)
                                Text(
                                    text = stringResource("chat.attachment.preview.loading"),
                                    style = AppTextStyles.hint,
                                )
                            }
                        }

                        content != null -> {
                            val scrollState = rememberScrollState()
                            Box(
                                modifier = Modifier.verticalScroll(scrollState),
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = content,
                                        style = AppTextStyles.codeStyle(AppTextStyles.hint),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Directive selector chip with an upward-opening popup.
 *
 * Shows the active directive name (or a generic label). The popup lists all directives
 * with toggle checkboxes, plus actions to create/manage them.
 */
@Composable
private fun directiveChip(
    availableDirectives: List<ChatDirective>,
    selectedDirective: String?,
    isLoading: Boolean,
    onToggleDirective: (String?) -> Unit,
    directivePopupExpanded: Boolean,
    onDirectivePopupExpandedChange: (Boolean) -> Unit,
    onShowNewDirectiveDialog: () -> Unit,
    onShowManageDirectivesDialog: () -> Unit,
) {
    val activeDirective = availableDirectives.find { it.id == selectedDirective }
    val activeDirectiveName = activeDirective?.name
    val uriHandler = LocalUriHandler.current

    val chipAnchor: @Composable (@Composable () -> Unit) -> Unit =
        if (activeDirective != null) {
            { content ->
                themedRichTooltip(
                    tooltipContent = {
                        Column(
                            modifier = Modifier
                                .widthIn(min = 400.dp, max = 500.dp)
                                .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                            verticalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            Text(
                                text = activeDirective.name,
                                style = AppTextStyles.caption,
                            )
                            HorizontalDivider(
                                color = AppColors.codeBlockBorderColor(),
                            )
                            Text(
                                text = activeDirective.content,
                                style = AppTextStyles.hint,
                                maxLines = 10,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    content = content,
                )
            }
        } else {
            { content ->
                themedTooltip(text = stringResource("chat.directive"), content = content)
            }
        }

    Box {
        chipAnchor {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (selectedDirective != null) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    AppColors.surfaceColor(AppColors.Elevation.EMPHASIS)
                },
                tonalElevation = 2.dp,
                modifier = Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        enabled = !isLoading,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onDirectivePopupExpandedChange(true) },
                    )
                    .pointerHoverIcon(PointerIcon.Hand),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    modifier = Modifier.padding(horizontal = Spacing.small),
                ) {
                    Icon(
                        Icons.Default.AutoAwesome,
                        contentDescription = stringResource("chat.directive"),
                        tint = if (selectedDirective != null) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            AppColors.tertiaryIconColor()
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = activeDirectiveName ?: stringResource("chat.directive"),
                        style = AppTextStyles.hint,
                        color = if (selectedDirective != null) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            AppColors.tertiaryIconColor()
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 80.dp),
                    )
                }
            }
        }

        // Upward-opening popup anchored to the chip's top edge
        if (directivePopupExpanded) {
            AppComponents.anchoredPopup(
                positionProvider = object : PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: IntRect,
                        windowSize: IntSize,
                        layoutDirection: LayoutDirection,
                        popupContentSize: IntSize,
                    ): IntOffset = IntOffset(
                        x = anchorBounds.left,
                        y = anchorBounds.top - popupContentSize.height - 4,
                    )
                },
                onDismissRequest = { onDirectivePopupExpandedChange(false) },
                modifier = Modifier.widthIn(min = 350.dp, max = 420.dp),
            ) {
                // Header: title on left, action icon buttons on right
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = Spacing.medium,
                            end = Spacing.extraSmall,
                            top = Spacing.small,
                            bottom = Spacing.small,
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource("chat.directive"),
                        style = AppTextStyles.sectionTitle,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                        themedTooltip(text = stringResource("chat.directive.new")) {
                            IconButton(
                                onClick = {
                                    onShowNewDirectiveDialog()
                                    onDirectivePopupExpandedChange(false)
                                },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = stringResource("chat.directive.new"),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        themedTooltip(text = stringResource("chat.directive.manage")) {
                            IconButton(
                                onClick = {
                                    onShowManageDirectivesDialog()
                                    onDirectivePopupExpandedChange(false)
                                },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Outlined.Settings,
                                    contentDescription = stringResource("chat.directive.manage"),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        themedTooltip(text = stringResource("chat.directive.learn.more")) {
                            IconButton(
                                onClick = {
                                    uriHandler.openUri("https://$DOMAIN/docs/desktop/directives/")
                                    onDirectivePopupExpandedChange(false)
                                },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Outlined.Info,
                                    contentDescription = stringResource("chat.directive.learn.more"),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                // Directive rows — scrollable list capped at max height; popup expands freely
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (availableDirectives.isEmpty()) {
                        Text(
                            text = stringResource("chat.directive.empty"),
                            style = AppTextStyles.bodySecondary,
                            modifier = Modifier.padding(
                                horizontal = Spacing.medium,
                                vertical = Spacing.medium,
                            ),
                        )
                    }
                    availableDirectives.forEach { directive ->
                        val isSelected = selectedDirective == directive.id
                        themedRichTooltip(
                            placement = TooltipPlacement.RIGHT,
                            tooltipContent = {
                                Column(
                                    modifier = Modifier
                                        .widthIn(min = 350.dp, max = 420.dp)
                                        .padding(
                                            horizontal = Spacing.medium,
                                            vertical = Spacing.small,
                                        ),
                                    verticalArrangement = Arrangement.spacedBy(Spacing.small),
                                ) {
                                    Text(
                                        text = directive.name,
                                        style = AppTextStyles.caption,
                                    )
                                    HorizontalDivider(
                                        color = AppColors.codeBlockBorderColor(),
                                    )
                                    Text(
                                        text = directive.content,
                                        style = AppTextStyles.hint,
                                        maxLines = 10,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onToggleDirective(if (isSelected) null else directive.id)
                                    }
                                    .padding(
                                        start = Spacing.extraSmall,
                                        end = Spacing.small,
                                        top = Spacing.micro,
                                        bottom = Spacing.micro,
                                    )
                                    .pointerHoverIcon(PointerIcon.Hand),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CompositionLocalProvider(LocalRippleConfiguration provides null) {
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = { checked ->
                                            onToggleDirective(if (checked) directive.id else null)
                                        },
                                        modifier = Modifier
                                            .size(36.dp)
                                            .pointerHoverIcon(PointerIcon.Hand),
                                    )
                                }
                                Text(
                                    text = directive.name,
                                    style = AppTextStyles.body,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (directive.scope == DirectiveScope.TEAM) {
                                    Spacer(modifier = Modifier.width(Spacing.extraSmall))
                                    Surface(
                                        shape = MaterialTheme.shapes.extraSmall,
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                    ) {
                                        Text(
                                            text = stringResource("directive.scope.team"),
                                            style = AppTextStyles.hint,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Resource Collections selector chip with an upward-opening popup (same UX as [directiveChip]).
 *
 * Only one collection can be active at a time; selecting a new one replaces the previous
 * selection. Feeds the RAG retriever like a project's knowledge sources when the session has
 * no project (see `ChatSessionService.createRetrieverForContainer` and
 * [ChatActions.setActiveResourceCollections]).
 */
@Composable
private fun resourceCollectionsChip(
    availableCollections: List<ResourceCollection>,
    activeCollectionIds: List<String>,
    isLoading: Boolean,
    onToggleCollection: (String) -> Unit,
    popupExpanded: Boolean,
    onPopupExpandedChange: (Boolean) -> Unit,
    onNavigateToResourceCollections: (() -> Unit)? = null,
) {
    val activeCollection = availableCollections.find { it.id == activeCollectionIds.firstOrNull() }
    val activeDescription = activeCollection?.description?.takeIf { it.isNotBlank() }
    val uriHandler = LocalUriHandler.current

    val chipAnchor: @Composable (@Composable () -> Unit) -> Unit =
        if (activeCollection != null && activeDescription != null) {
            { content ->
                themedRichTooltip(
                    tooltipContent = {
                        Column(
                            modifier = Modifier
                                .widthIn(min = 250.dp, max = 420.dp)
                                .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                            verticalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            Text(
                                text = activeCollection.name,
                                style = AppTextStyles.caption,
                            )
                            HorizontalDivider(
                                color = AppColors.codeBlockBorderColor(),
                            )
                            Text(
                                text = activeDescription,
                                style = AppTextStyles.hint,
                                maxLines = 10,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    content = content,
                )
            }
        } else {
            { content ->
                themedTooltip(
                    text = activeCollection?.name ?: stringResource("chat.resourceCollections"),
                    content = content,
                )
            }
        }

    Box {
        chipAnchor {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (activeCollection != null) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    AppColors.surfaceColor(AppColors.Elevation.EMPHASIS)
                },
                tonalElevation = 2.dp,
                modifier = Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        enabled = !isLoading,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onPopupExpandedChange(true) },
                    )
                    .pointerHoverIcon(PointerIcon.Hand),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    modifier = Modifier.padding(horizontal = Spacing.small),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.LibraryBooks,
                        contentDescription = stringResource("chat.resourceCollections"),
                        tint = if (activeCollection != null) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            AppColors.tertiaryIconColor()
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = activeCollection?.name ?: stringResource("chat.resourceCollections"),
                        style = AppTextStyles.hint,
                        color = if (activeCollection != null) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            AppColors.tertiaryIconColor()
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 100.dp),
                    )
                    // Hint that the collection isn't ready for retrieval yet; indexing must be
                    // triggered manually (see the dropdown action below).
                    if (activeCollection != null &&
                        activeCollection.indexStatus != IndexStatus.READY &&
                        activeCollection.indexStatus != IndexStatus.WATCHING
                    ) {
                        indexStatusIcon(status = activeCollection.indexStatus, size = 12.dp)
                    }
                }
            }
        }

        // Upward-opening popup anchored to the chip's top edge
        if (popupExpanded) {
            AppComponents.anchoredPopup(
                positionProvider = object : PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: IntRect,
                        windowSize: IntSize,
                        layoutDirection: LayoutDirection,
                        popupContentSize: IntSize,
                    ): IntOffset = IntOffset(
                        x = anchorBounds.left,
                        y = anchorBounds.top - popupContentSize.height - 4,
                    )
                },
                onDismissRequest = { onPopupExpandedChange(false) },
                modifier = Modifier.widthIn(min = 350.dp, max = 420.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = Spacing.medium,
                            end = Spacing.extraSmall,
                            top = Spacing.small,
                            bottom = Spacing.small,
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource("chat.resourceCollections"),
                        style = AppTextStyles.sectionTitle,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                        if (onNavigateToResourceCollections != null) {
                            themedTooltip(text = stringResource("chat.resourceCollections.manage")) {
                                IconButton(
                                    onClick = {
                                        onNavigateToResourceCollections()
                                        onPopupExpandedChange(false)
                                    },
                                    modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(
                                        Icons.Outlined.Settings,
                                        contentDescription = stringResource("chat.resourceCollections.manage"),
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        themedTooltip(text = stringResource("chat.resourceCollections.learn.more")) {
                            IconButton(
                                onClick = {
                                    uriHandler.openUri("https://$DOMAIN/docs/desktop/rag/")
                                    onPopupExpandedChange(false)
                                },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Outlined.Info,
                                    contentDescription = stringResource("chat.resourceCollections.learn.more"),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (availableCollections.isEmpty()) {
                        Text(
                            text = stringResource("chat.resourceCollections.empty"),
                            style = AppTextStyles.bodySecondary,
                            modifier = Modifier.padding(
                                horizontal = Spacing.medium,
                                vertical = Spacing.medium,
                            ),
                        )
                    }
                    availableCollections.forEach { collection ->
                        val isSelected = collection.id in activeCollectionIds
                        val collectionDescription = collection.description?.takeIf { it.isNotBlank() }
                        themedTooltip(
                            text = collectionDescription.orEmpty(),
                            placement = TooltipPlacement.RIGHT,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggleCollection(collection.id) }
                                    .padding(
                                        start = Spacing.extraSmall,
                                        end = Spacing.small,
                                        top = Spacing.micro,
                                        bottom = Spacing.micro,
                                    )
                                    .pointerHoverIcon(PointerIcon.Hand),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CompositionLocalProvider(LocalRippleConfiguration provides null) {
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = { onToggleCollection(collection.id) },
                                        modifier = Modifier
                                            .size(36.dp)
                                            .pointerHoverIcon(PointerIcon.Hand),
                                    )
                                }
                                Text(
                                    text = collection.name,
                                    style = AppTextStyles.body,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                themedTooltip(text = indexStatusLabel(collection.indexStatus)) {
                                    indexStatusIcon(
                                        status = collection.indexStatus,
                                        modifier = Modifier.padding(end = Spacing.extraSmall),
                                    )
                                }
                                if (collection.indexStatus == IndexStatus.NOT_STARTED || collection.indexStatus == IndexStatus.FAILED) {
                                    themedTooltip(text = stringResource("resourcecollection.reindex")) {
                                        IconButton(
                                            onClick = {
                                                EventBus.post(
                                                    ReIndexEvent(
                                                        containerId = collection.id,
                                                        containerType = IndexingContainerType.RESOURCE_COLLECTION,
                                                        reason = "Manual index requested from chat resource collections chip",
                                                    ),
                                                )
                                            },
                                            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Icon(
                                                Icons.Default.Refresh,
                                                contentDescription = stringResource("resourcecollection.reindex"),
                                                modifier = Modifier.size(14.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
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
 * Circular arc chip showing memory utilisation.
 *
 * - Arc colour: [MemoryPressureLevel.NORMAL] → primary, WARNING → amber, CRITICAL → error.
 * - Clickable at WARNING/CRITICAL (calls [onCompress]).
 * - Replaced by a [CircularProgressIndicator] while [isCompressing].
 */
@Composable
private fun memoryUsageChip(
    utilization: Float,
    pressureLevel: MemoryPressureLevel,
    isCompressing: Boolean,
    isContextSizeLearned: Boolean,
    onCompress: (() -> Unit)?,
    usedTokens: Int = 0,
    budgetTokens: Int = 0,
) {
    val fillColor = when (pressureLevel) {
        MemoryPressureLevel.NORMAL -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        MemoryPressureLevel.WARNING -> Color(0xFFF59E0B)
        MemoryPressureLevel.CRITICAL -> MaterialTheme.colorScheme.error
    }
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val chipSize = 20.dp
    val strokeDp = 2.5.dp

    fun formatTokens(n: Int): String = when {
        n >= 1_000_000 -> "${"%.1f".format(LocalizationManager.getCurrentLocale(), n / 1_000_000f)}M"
        n >= 1_000 -> "${"%.1f".format(LocalizationManager.getCurrentLocale(), n / 1_000f)}K"
        else -> "$n"
    }

    val tooltipText = when {
        isCompressing -> stringResource("memory.pressure.compressing")

        !isContextSizeLearned -> {
            if (usedTokens > 0) {
                "${formatTokens(usedTokens)} tokens used — ${stringResource("memory.pressure.chip.tooltip.unknown")}"
            } else {
                stringResource("memory.pressure.chip.tooltip.unknown")
            }
        }

        budgetTokens > 0 -> {
            val pct = (utilization * 100).toInt()
            val actionHint = when (pressureLevel) {
                MemoryPressureLevel.NORMAL -> stringResource("memory.pressure.chip.tooltip.normal")
                MemoryPressureLevel.WARNING -> stringResource("memory.pressure.chip.tooltip.warning")
                MemoryPressureLevel.CRITICAL -> stringResource("memory.pressure.chip.tooltip.critical")
            }
            "${formatTokens(usedTokens)} / ${formatTokens(budgetTokens)} tokens ($pct%) — $actionHint"
        }

        else -> "${(utilization * 100).toInt()}% ${stringResource("memory.pressure.chip.tooltip.normal")}"
    }

    val isClickable = isContextSizeLearned && pressureLevel != MemoryPressureLevel.NORMAL && onCompress != null && !isCompressing

    themedTooltip(text = tooltipText) {
        Box(
            modifier = Modifier
                .size(chipSize)
                .then(
                    if (isClickable) {
                        Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onCompress() },
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (isCompressing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(chipSize),
                    strokeWidth = strokeDp,
                    color = fillColor,
                )
            } else if (!isContextSizeLearned) {
                // Context size not yet calibrated — show a dashed ring with a "?" label
                Canvas(modifier = Modifier.size(chipSize)) {
                    val stroke = Stroke(
                        width = strokeDp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                            floatArrayOf(4f, 3f),
                            0f,
                        ),
                    )
                    drawArc(
                        color = trackColor,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = stroke,
                    )
                }
                Text(
                    text = "?",
                    style = AppTextStyles.badge.copy(
                        color = AppColors.contentColorFor(AppColors.Elevation.ACCENT),
                    ),
                )
            } else {
                Canvas(modifier = Modifier.size(chipSize)) {
                    val stroke = Stroke(width = strokeDp.toPx(), cap = StrokeCap.Round)
                    // Track (full circle)
                    drawArc(
                        color = trackColor,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = stroke,
                    )
                    // Fill arc proportional to utilization
                    if (utilization > 0f) {
                        drawArc(
                            color = fillColor,
                            startAngle = -90f,
                            sweepAngle = 360f * utilization,
                            useCenter = false,
                            style = stroke,
                        )
                    }
                }
            }
        }
    }
}
