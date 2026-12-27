/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color.Companion.Transparent
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.backup.BackupManager
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.chat.service.PhraseHabitRefreshService
import io.askimo.core.config.AppConfig
import io.askimo.core.config.FeatureFlags
import io.askimo.core.context.AppContext
import io.askimo.core.context.ExecutionMode
import io.askimo.core.context.MessageRole
import io.askimo.core.context.getConfigInfo
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ChatCompletedEvent
import io.askimo.core.event.internal.LanguageDirectiveChangedEvent
import io.askimo.core.event.internal.NavigateToProviderSettingsEvent
import io.askimo.core.event.internal.OpenFileInEditorEvent
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.event.system.InvalidateCacheEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.LoggingService
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.mcp.McpInstanceService
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.llama.LlamaServerCatalog
import io.askimo.core.providers.llama.LlamaServerProcessManager
import io.askimo.core.user.domain.UserProfile
import io.askimo.core.util.AskimoHome
import io.askimo.core.util.PersonalAskimoHome
import io.askimo.desktop.chat.communityProjectSidePanel
import io.askimo.desktop.di.allDesktopModules
import io.askimo.desktop.notifications.AppNotifier
import io.askimo.desktop.plan.planEditorView
import io.askimo.desktop.project.ProjectsViewModel
import io.askimo.desktop.project.editProjectDialog
import io.askimo.desktop.project.newProjectDialog
import io.askimo.desktop.project.projectView
import io.askimo.desktop.project.projectsView
import io.askimo.desktop.resourcecollection.ResourceCollectionsViewModel
import io.askimo.desktop.resourcecollection.resourceCollectionView
import io.askimo.desktop.resourcecollection.resourceCollectionsView
import io.askimo.desktop.settings.AIProviderViewModel
import io.askimo.desktop.settings.SettingsSection
import io.askimo.desktop.settings.aboutDialog
import io.askimo.desktop.settings.fileViewerDialog
import io.askimo.desktop.settings.localLlmQuickSetupDialog
import io.askimo.desktop.settings.providerWizardDialog
import io.askimo.desktop.settings.settingsViewWithSidebar
import io.askimo.desktop.shell.footerBar
import io.askimo.desktop.shell.navigationSidebar
import io.askimo.desktop.shell.telemetryPanel
import io.askimo.desktop.user.userProfileDialog
import io.askimo.ui.agent.model.AgentOpenRequest
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.agent.model.AgentShellCommandRequest
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.state.rememberQuickRunPanelState
import io.askimo.ui.agent.view.agentsView
import io.askimo.ui.bookmarks.BookmarksViewModel
import io.askimo.ui.bookmarks.bookmarksView
import io.askimo.ui.chat.ChatViewModel
import io.askimo.ui.chat.chatView
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.components.successIcon
import io.askimo.ui.common.dialog.errorDialog
import io.askimo.ui.common.footer.LocalFooterSlot
import io.askimo.ui.common.footer.rememberFooterSlot
import io.askimo.ui.common.i18n.provideLocalization
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.keymap.installDevThemeToggleShortcut
import io.askimo.ui.common.preferences.AccountPreferences
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.alertDialog
import io.askimo.ui.common.theme.AppContextMenuRepresentation
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.BackgroundImage
import io.askimo.ui.common.theme.LocalBackgroundActive
import io.askimo.ui.common.theme.LocalLayoutDensity
import io.askimo.ui.common.theme.LocalSpacing
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.SpacingValues
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.appBackground
import io.askimo.ui.common.theme.applyAccentToColorScheme
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.theme.generateAppColorScheme
import io.askimo.ui.common.theme.parseAccentColor
import io.askimo.ui.common.ui.clickableCard
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.ui.util.CustomUriHandler
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.common.workspace.WorkspaceStateStore
import io.askimo.ui.discover.DiscoverViewModel
import io.askimo.ui.discover.discoverView
import io.askimo.ui.onboarding.onboardingWizardDialog
import io.askimo.ui.plan.PlansViewModel
import io.askimo.ui.plan.planDetailView
import io.askimo.ui.plan.plansGalleryView
import io.askimo.ui.service.TelemetryExportService
import io.askimo.ui.session.SessionManager
import io.askimo.ui.session.SessionsViewModel
import io.askimo.ui.session.command.DeleteSessionFromProjectCommand
import io.askimo.ui.session.exportSessionDialog
import io.askimo.ui.session.renameSessionDialog
import io.askimo.ui.session.sessionMemoryDialog
import io.askimo.ui.session.sessionsView
import io.askimo.ui.shell.ChatViewState
import io.askimo.ui.shell.ErrorDialogState
import io.askimo.ui.shell.NativeMenuBar
import io.askimo.ui.shell.UpdateViewModel
import io.askimo.ui.shell.composeTopMenuBar
import io.askimo.ui.shell.feedbackPromptDialog
import io.askimo.ui.shell.globalErrorHandler
import io.askimo.ui.shell.globalSearchDialog
import io.askimo.ui.shell.happinessGateDialog
import io.askimo.ui.shell.isScreenshotMode
import io.askimo.ui.shell.keyboardShortcutsDialog
import io.askimo.ui.shell.navigationSidebarFractionAfterDrag
import io.askimo.ui.shell.navigationSidebarWidth
import io.askimo.ui.shell.quickSwitcherDialog
import io.askimo.ui.shell.rememberAppShellNavigationState
import io.askimo.ui.shell.rememberPersistedWindowState
import io.askimo.ui.shell.rememberThemeState
import io.askimo.ui.shell.sharePromptDialog
import io.askimo.ui.shell.splashScreen
import io.askimo.ui.shell.starPromptDialog
import io.askimo.ui.shell.systemResourcesDialog
import io.askimo.ui.shell.toastHost
import io.askimo.ui.shell.view.bottomPanel
import io.askimo.ui.shell.view.updateCheckDialog
import io.askimo.ui.terminal.PendingTerminalCommand
import io.askimo.ui.terminal.TerminalDirectoryRequest
import io.askimo.ui.terminal.rememberTerminalPanelState
import io.askimo.ui.util.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import org.koin.core.context.GlobalContext.get
import org.koin.core.context.startKoin
import org.koin.core.parameter.parametersOf
import java.awt.Cursor
import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.io.File
import java.net.URI
import java.nio.file.Path
import java.nio.file.Paths
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

private val log = currentFileLogger()

fun main(args: Array<String>) {
    AskimoHome.register(PersonalAskimoHome)
    LoggingService.initialize()
    // UI scale is user-controlled via preferences.
    // Explicit JVM flags (-Dsun.java2d.uiScale, -Dskiko.uiScale) take precedence; otherwise fall
    // back to the saved user preference, then the Linux HiDPI auto-detector.
    val explicitSun = System.getProperty("sun.java2d.uiScale")?.toFloatOrNull()
    val explicitSkiko = System.getProperty("skiko.uiScale")?.toFloatOrNull()
    val savedScale = AccountPreferences.device().getUiScale()
    val effectiveScale = explicitSun ?: explicitSkiko ?: savedScale

    log.info(
        "UI scale startup: os='{}', sun='{}', skiko='{}', saved='{}', effective='{}'",
        System.getProperty("os.name"),
        explicitSun,
        explicitSkiko,
        savedScale,
        effectiveScale,
    )

    if (effectiveScale != null) {
        val scaleText = effectiveScale.toString()
        // Keep both Java2D and Skiko scale properties in sync.
        if (explicitSun == null) System.setProperty("sun.java2d.uiScale", scaleText)
        if (explicitSkiko == null) System.setProperty("skiko.uiScale", scaleText)
        System.setProperty("sun.java2d.uiScale.enabled", "true")
        val source = if (explicitSun != null || explicitSkiko != null) "jvm" else "preferences"
        log.info("UI scale: {} (source={})", scaleText, source)
    } else if (System.getProperty("os.name")?.contains("Linux", ignoreCase = true) == true) {
        // No user preference or JVM flag set — auto-detect from environment/DRM on Linux.
        val decision = LinuxUiScaleResolver.resolve()
        log.info(
            "UI scale: no explicit/saved scale, linux resolver scale='{}', source='{}'",
            decision.scale,
            decision.source,
        )
        if (decision.scale != 1.0f) {
            val scaleText = decision.scale.toString()
            System.setProperty("sun.java2d.uiScale", scaleText)
            System.setProperty("skiko.uiScale", scaleText)
            log.info("Linux HiDPI auto-detected: scale={} (source={})", scaleText, decision.source)
        } else {
            log.info("Linux HiDPI: no scale hint detected (source={}); using platform default", decision.source)
        }
    }

    // Force AWT to initialize NOW so it picks up the uiScale properties we just set.
    // On Wayland/XWayland, AWT initializes lazily — if Skiko starts first it reads scale
    // from the Wayland compositor and ignores our JVM properties.
    runCatching { Toolkit.getDefaultToolkit() }

    // Apply software rendering flags BEFORE any Compose/Skia initialisation.
    // These properties have no effect once the JVM has started, so they must be
    // set here. When hardware acceleration is disabled (user opted out, e.g. to
    // fix VRR/G-Sync frame-rate conflicts on Windows) we force Skiko's software
    // rasteriser and disable Java2D hardware pipelines.
    if (!AccountPreferences.device().getHardwareAccelerationEnabled()) {
        System.setProperty("skiko.renderApi", "SOFTWARE")
        System.setProperty("sun.java2d.d3d", "false")
        System.setProperty("sun.java2d.opengl", "false")
        log.info("Hardware acceleration disabled — running in software rendering mode")
    }

    AppContext.initialize(ExecutionMode.STATEFUL_TOOLS_MODE)

    startKoin {
        modules(allDesktopModules)
    }

    // Kick off background "typing habit" extraction for the default profile so cross-session
    // phrase suggestions are available without requiring an explicit UI trigger.
    runCatching {
        val koin = get()
        val profileId = koin.get<DatabaseManager>().getUserProfileRepository().getProfile().id
        koin.get<PhraseHabitRefreshService>().start(profileId)
    }.onFailure { e -> log.warn("Failed to start PhraseHabitRefreshService: ${e.message ?: e.javaClass.simpleName}") }

    installDevThemeToggleShortcut()

    application {
        val savedLocale = ThemePreferences.locale.value
        LocalizationManager.setLocale(savedLocale)

        val icon = BitmapPainter(
            Image.makeFromEncoded(
                object {}.javaClass.getResourceAsStream("/images/askimo_512.png")?.readBytes()
                    ?: error("Icon not found"),
            ).toComposeImageBitmap(),
        )

        // Load saved window state or use defaults (persisted automatically via rememberPersistedWindowState)
        val windowState = rememberPersistedWindowState()
        val exitScope = rememberCoroutineScope()

        // Single source of truth for "what happens when Askimo quits" — used by both the
        // window close button (onCloseRequest) and the in-app Quit confirmation dialog
        val performExit: () -> Unit = {
            val messageCount = runCatching {
                val t = AppContext.getInstance().telemetry
                t.usageRepository.countByPeriod(t.sessionStart, Clock.System.now())
            }.getOrDefault(0)
            Analytics.trackSessionEnd(messageCount)
            Analytics.shutdown()
            // Stops the reverse-proxy HTTP listener and kills any resident llama-server child
            // process(es) — without this, quitting left llama-server running as an orphaned
            // process. Uses the suspend stopProxy() on a background dispatcher, not the blocking
            // LlamaServerProcessManager.shutdown() — this callback runs on the Compose UI
            // dispatcher, which a suspended loadModel() health-check may need to resume on to
            // release its slot mutex; blocking it here would deadlock app quit.
            exitScope.launch(Dispatchers.IO) {
                try {
                    LlamaServerProcessManager.stopProxy()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn("stopProxy() failed while quitting; exiting anyway", e)
                } finally {
                    WorkspaceStateStore.flushShared()
                    exitApplication()
                }
            }
        }

        Window(
            icon = icon,
            onCloseRequest = performExit,
            title = "Askimo",
            state = windowState,
            undecorated = isScreenshotMode,
        ) {
            app(frameWindowScope = this@Window, windowState = windowState, onQuit = performExit)
        }
    }
}

@Composable
@Preview
fun app(frameWindowScope: FrameWindowScope? = null, windowState: WindowState? = null, onQuit: () -> Unit = {}) {
    var isReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { isReady = true }

    // Tracks whether the Askimo window currently has OS focus — used to decide whether to
    // fire an OS-level notification when a chat response completes (see NotificationsConfig).
    var isWindowFocused by remember { mutableStateOf(true) }
    DisposableEffect(frameWindowScope) {
        val window = frameWindowScope?.window
        if (window == null) {
            onDispose {}
        } else {
            val listener = object : WindowFocusListener {
                override fun windowGainedFocus(e: WindowEvent) {
                    isWindowFocused = true
                }

                override fun windowLostFocus(e: WindowEvent) {
                    isWindowFocused = false
                }
            }
            isWindowFocused = window.isFocused
            window.addWindowFocusListener(listener)
            onDispose { window.removeWindowFocusListener(listener) }
        }
    }

    // Guarantees the app-level keyboard-shortcut handler (see the Row below wrapping both the
    // Settings and main views) always has a focused descendant to tunnel key events through.
    // Without this, since no view other than Chat ever requests Compose focus, launching into
    // any other view (Discover is the default) — or navigating to Settings — left nothing in
    // the app focused, silently breaking every keyboard shortcut (Ctrl+N included) until the
    // user happened to click into some unrelated focusable element.
    val rootFocusRequester = remember { FocusRequester() }
    // Tracks whether the root Row OR any descendant (e.g. ChatView's own focusable Row,
    // the chat input field, etc.) currently holds Compose focus. Used to gate the
    // isWindowFocused reclaim below — see its comment for why this matters.
    var hasAppFocus by remember { mutableStateOf(false) }
    // Initial focus is handled by .focusRequesterAutoFocus(rootFocusRequester) on the Row below
    // (fires once that Row is actually placed, regardless of the isReady gate above it) — this
    // effect only needs to handle re-claiming focus after the OS window regains focus.
    LaunchedEffect(isWindowFocused) {
        // Re-claim focus whenever the OS window regains focus (e.g. after alt-tabbing back),
        // but ONLY if nothing in the app currently holds focus.
        if (isWindowFocused && !hasAppFocus) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    var currentView by remember { mutableStateOf(View.DISCOVER) }
    val appMode = if (currentView == View.AGENTS) AppMode.AGENT else AppMode.CHAT
    var previousView by remember { mutableStateOf(View.CHAT) }
    val appShellNavigationState = rememberAppShellNavigationState()
    val isEffectiveSidebarExpanded = appShellNavigationState.isSidebarExpanded(currentView == View.AGENTS)
    var settingsSection by remember { mutableStateOf(SettingsSection.APPEARANCE) }
    var isSessionsExpanded by remember { mutableStateOf(true) }
    var shouldShowPlansInSidebar by remember { mutableStateOf(ApplicationPreferences.getShowPlansInSidebar()) }
    var shouldShowSkillsInSidebar by remember { mutableStateOf(ApplicationPreferences.getShowSkillsInSidebar()) }
    var shouldShowProjectsInSidebar by remember { mutableStateOf(ApplicationPreferences.getShowProjectsInSidebar()) }
    var shouldShowResourceCollectionsInSidebar by remember { mutableStateOf(ApplicationPreferences.getShowResourceCollectionsInSidebar()) }
    var isTokenUsageCardVisible by remember { mutableStateOf(ApplicationPreferences.getShowTokenUsageCard()) }
    var selectedProjectId by remember { mutableStateOf<String?>(null) }
    var selectedCollectionId by remember { mutableStateOf<String?>(null) }
    var sidebarWidthFraction by remember { mutableStateOf(ThemePreferences.getMainSidebarWidthFraction()) }
    var isFullScreen by remember { mutableStateOf(windowState?.placement == WindowPlacement.Fullscreen) }
    var isInvalidateCacheDialogVisible by remember { mutableStateOf(false) }
    var isCacheDeletedDialogVisible by remember { mutableStateOf(false) }
    var isClearPreferencesDialogVisible by remember { mutableStateOf(false) }
    var isPreferencesClearedDialogVisible by remember { mutableStateOf(false) }
    var isAboutDialogVisible by remember { mutableStateOf(false) }
    var isSystemDiagnosticsDialogVisible by remember { mutableStateOf(false) }
    val terminalPanelState = rememberTerminalPanelState(workspaceViewActive = currentView == View.AGENTS)
    // App-level so Quick Runs keep running while the user is outside the Agent view.
    val quickRunPanelState = rememberQuickRunPanelState()
    var pendingTerminalCommand by remember { mutableStateOf<PendingTerminalCommand?>(null) }
    var terminalDirectoryRequest by remember { mutableStateOf<TerminalDirectoryRequest?>(null) }

    LaunchedEffect(currentView) {
        if (currentView != View.AGENTS) terminalDirectoryRequest = null
    }
    var isStarPromptDialogVisible by remember { mutableStateOf(false) }
    var wasStarPromptOpenedFromMenu by remember { mutableStateOf(false) }
    var isSharePromptDialogVisible by remember { mutableStateOf(false) }
    var isHappinessGateDialogVisible by remember { mutableStateOf(false) }
    var isFeedbackPromptDialogVisible by remember { mutableStateOf(false) }
    var feedbackSentiment by remember { mutableStateOf("neutral") }
    var wasFeedbackOpenedFromMenu by remember { mutableStateOf(false) }
    var isNewProjectDialogVisible by remember { mutableStateOf(false) }
    var isEditProjectDialogVisible by remember { mutableStateOf(false) }
    var isGlobalSearchDialogVisible by remember { mutableStateOf(false) }
    var isQuickSwitcherDialogVisible by remember { mutableStateOf(false) }
    var isKeyboardShortcutsDialogVisible by remember { mutableStateOf(false) }
    var editingProjectId by remember { mutableStateOf<String?>(null) }
    var errorDialogState by remember { mutableStateOf(ErrorDialogState()) }
    var isFileViewerDialogVisible by remember { mutableStateOf(false) }
    var fileViewerPath by remember { mutableStateOf("") }
    var fileViewerContent by remember { mutableStateOf("") }
    var fileViewerTitle by remember { mutableStateOf("File Viewer") }
    var isImportBackupConfirmVisible by remember { mutableStateOf(false) }
    var pendingImportBackupPath by remember { mutableStateOf<Path?>(null) }

    // VRR / G-Sync hint (Windows only, shown once for users with high-refresh displays)
    var isVrrHintDialogVisible by remember { mutableStateOf(false) }

    // User Profile
    var userProfile by remember { mutableStateOf<UserProfile?>(null) }
    var isUserProfileDialogVisible by remember { mutableStateOf(false) }

    // Onboarding
    var isOnboardingWizardVisible by remember { mutableStateOf(false) }

    // Store chat state per session for restoration when switching
    val sessionChatStates = remember { mutableStateMapOf<String, ChatViewState>() }
    // Load user profile on startup and detect first run
    LaunchedEffect(Unit) {
        val profileRepo = DatabaseManager.getInstance().getUserProfileRepository()
        userProfile = withContext(Dispatchers.IO) {
            profileRepo.getProfile()
        }

        if (!ApplicationPreferences.isOnboardingCompleted()) {
            // Seed default directives on first launch
            withContext(Dispatchers.IO) {
                DatabaseManager.getInstance().getChatDirectiveRepository().seedDefaultDirectives()
            }
            isOnboardingWizardVisible = true
        }

        // Set user profile directive in AppContext for AI personalization
        val personalizationContext = withContext(Dispatchers.IO) {
            profileRepo.getPersonalizationContext()
        }
        AppContext.getInstance().setUserProfileDirective(personalizationContext)
    }

    LaunchedEffect(Unit) {
        EventBus.internalEvents.filterIsInstance<RunCodeEvent>().collect { event ->
            if (!terminalPanelState.isOpen) Analytics.track(AnalyticsEvent.TERMINAL_OPENED, mapOf("source" to "run_code"))
            terminalPanelState.open()
            terminalDirectoryRequest = null
            pendingTerminalCommand = PendingTerminalCommand(
                code = event.code,
                canExecute = event.canExecute,
            )
        }
    }

    LaunchedEffect(Unit) {
        EventBus.internalEvents.filterIsInstance<OpenFileInEditorEvent>().collect { event ->
            if (currentView != View.AGENTS) {
                Platform.openWithDefaultApp(File(event.filePath))
            }
        }
    }

    val scope = rememberCoroutineScope()

    // Backup and restore helper functions
    fun exportBackup() {
        scope.launch {
            try {
                val timestamp = withContext(Dispatchers.IO) {
                    LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                }
                val defaultFileName = "askimo_backup_$timestamp.zip"

                val backupFile = FileDialogUtils.pickSavePath(
                    suggestedName = defaultFileName.substringBeforeLast('.'),
                    extension = "zip",
                    title = LocalizationManager.getString("backup.export.title"),
                )

                if (backupFile != null) {
                    val savedFile = withContext(Dispatchers.IO) {
                        BackupManager.exportBackup(Paths.get(backupFile.absolutePath))
                    }

                    errorDialogState = ErrorDialogState(
                        isVisible = true,
                        title = LocalizationManager.getString("backup.export.success.title"),
                        message = LocalizationManager.getString("backup.export.success.message", savedFile.toString()),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorDialogState = ErrorDialogState(
                    isVisible = true,
                    title = LocalizationManager.getString("backup.export.error.title"),
                    message = LocalizationManager.getString("backup.export.error.message", e.message ?: "Unknown error"),
                )
                log.error("Error exporting backup", e)
            }
        }
    }

    fun importBackup() {
        scope.launch {
            try {
                val selectedPath = FileDialogUtils.pickFilePath(
                    title = LocalizationManager.getString("backup.import.title"),
                    extensions = listOf("zip"),
                )

                if (selectedPath != null) {
                    pendingImportBackupPath = Paths.get(selectedPath)
                    isImportBackupConfirmVisible = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorDialogState = ErrorDialogState(
                    isVisible = true,
                    title = LocalizationManager.getString("backup.import.error.title"),
                    message = LocalizationManager.getString("backup.import.error.message", e.message ?: "Unknown error"),
                )
                log.error("Error importing backup", e)
            }
        }
    }

    val koin = get()

    val appContext = remember { koin.get<AppContext>() }
    val chatSessionService = remember { koin.get<ChatSessionService>() }

    val bookmarksViewModel = remember { BookmarksViewModel(chatSessionService, scope) }

    val sessionManager = remember { koin.get<SessionManager>() }
    val sessionsViewModel = remember {
        koin.get<SessionsViewModel> {
            parametersOf(
                scope,
                sessionManager,
                {
                    chatSessionService.createSession(
                        ChatSession(
                            id = "",
                            title = "New Chat",
                            directiveId = null,
                        ),
                    ).id
                },
                {
                    sessionManager.activeSessionId?.let { sessionId ->
                        sessionManager.getOrCreateChatViewModel(sessionId).refreshSessionTitle()
                    }
                },
            )
        }
    }
    val projectsViewModel = remember { koin.get<ProjectsViewModel> { parametersOf(scope) } }
    val plansViewModel = remember { koin.get<PlansViewModel> { parametersOf(scope) } }
    val discoverViewModel = remember { koin.get<DiscoverViewModel> { parametersOf(scope) } }
    val settingsViewModel = remember { koin.get<AIProviderViewModel> { parametersOf(scope) } }
    val updateViewModel = remember { koin.get<UpdateViewModel> { parametersOf(scope) } }
    val resourceCollectionsViewModel = remember { koin.get<ResourceCollectionsViewModel> { parametersOf(scope) } }

    // Listen for errors via the GlobalErrorHandler.
    globalErrorHandler { state -> errorDialogState = state }

    // React to NavigateToProviderSettingsEvent posted by GlobalErrorHandler (and any other
    // component) to open the provider wizard without the emitter holding a UI reference.
    LaunchedEffect(Unit) {
        EventBus.internalEvents
            .filterIsInstance<NavigateToProviderSettingsEvent>()
            .collect { settingsViewModel.onChangeProvider() }
    }

    // Fire an OS-level notification when a chat response finishes, so users who've switched
    // away from Askimo (e.g. during a long agent run) know to come back — see
    // NotificationsConfig for the opt-in settings gating this.
    LaunchedEffect(Unit) {
        EventBus.internalEvents
            .filterIsInstance<ChatCompletedEvent>()
            .collect { event ->
                val notifications = AppConfig.notifications
                val shouldNotify = notifications.isEnabled &&
                    !(notifications.shouldNotifyOnlyWhenUnfocused && isWindowFocused)
                if (shouldNotify) {
                    val title = "Askimo"
                    val preview = event.preview
                    val message = when {
                        event.hasFailed -> "Response failed"
                        notifications.isDetailsVisible && !preview.isNullOrBlank() -> preview
                        else -> "Response ready"
                    }
                    AppNotifier.notify(title, message)
                }
            }
    }

    val deleteSessionCommand = remember {
        koin.get<DeleteSessionFromProjectCommand> { parametersOf(scope) }
    }

    LaunchedEffect(Unit) {
        val newSessionId = UUID.randomUUID().toString()
        sessionManager.createNewSession(newSessionId)
    }

    LaunchedEffect(Unit) {
        delay(5000.milliseconds)
        updateViewModel.checkForUpdates(silent = true)

        while (true) {
            delay((24 * 60 * 60 * 1000L).milliseconds) // 24 hours
            updateViewModel.checkForUpdates(silent = true)
        }
    }

    val activeSessionId = sessionManager.activeSessionId
    val chatViewModel = remember(activeSessionId) {
        activeSessionId?.let { sessionId ->
            sessionManager.getOrCreateChatViewModel(sessionId)
        }
    }

    var isProviderSetupDialogVisible by remember { mutableStateOf(false) }
    var isLocalLlmQuickSetupDialogVisible by remember { mutableStateOf(false) }
    var localAiCapabilityFailureMessage by remember { mutableStateOf<String?>(null) }
    var isSessionMemoryDialogVisible by remember { mutableStateOf(false) }
    var sessionMemorySessionId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (appContext.getActiveProvider() == ModelProvider.UNKNOWN) {
            isProviderSetupDialogVisible = true
        }
    }

    // Detect VRR/high-refresh display on Windows and show a one-time hint to
    // consider disabling hardware acceleration if the user experiences flickering.
    LaunchedEffect(Unit) {
        if (Platform.isWindows &&
            AccountPreferences.device().getHardwareAccelerationEnabled() &&
            !AccountPreferences.device().isVrrHintDismissed()
        ) {
            val refreshRate = withContext(Dispatchers.IO) {
                runCatching {
                    GraphicsEnvironment
                        .getLocalGraphicsEnvironment()
                        .defaultScreenDevice
                        .displayMode
                        .refreshRate
                }.getOrDefault(60)
            }
            if (refreshRate > 60) {
                isVrrHintDialogVisible = true
            }
        }
    }

    // Initialize analytics first, then track retention and show star prompt
    LaunchedEffect(Unit) {
        Analytics.initialize()
        Analytics.sendInstallPingIfNeeded()
        Analytics.sendLaunchPing()
        val hasRag = withContext(Dispatchers.IO) {
            AskimoHome.projectsDir().toFile().let { it.exists() && it.listFiles()?.isNotEmpty() == true }
        }
        val hasMcp = withContext(Dispatchers.IO) {
            runCatching { koin.get<McpInstanceService>().getInstances().isNotEmpty() }.getOrDefault(false)
        }
        Analytics.track(
            AnalyticsEvent.APP_STARTED,
            mapOf(
                "mode" to "desktop",
                "has_rag" to hasRag.toString(),
                "has_mcp" to hasMcp.toString(),
                "language" to ThemePreferences.locale.value.language.take(5).ifBlank { "unknown" },
                "theme" to ThemePreferences.themeMode.value.name.lowercase(),
            ),
        )

        AccountPreferences.device().recordFirstUseIfNeeded()
        val launchCount = AccountPreferences.device().incrementLaunchCount()
        Analytics.trackRetentionMilestone(launchCount)

        val sentMessageCount = withContext(Dispatchers.IO) {
            runCatching { koin.get<DatabaseManager>().getChatMessageRepository().countByRole(MessageRole.USER) }
                .getOrDefault(0)
        }

        if (AccountPreferences.device().shouldShowStarPrompt(sentMessageCount)) {
            isHappinessGateDialogVisible = true
        } else if (AccountPreferences.device().shouldShowSharePrompt(sentMessageCount)) {
            isSharePromptDialogVisible = true
            Analytics.track(AnalyticsEvent.SHARE_PROMPT_SHOWN)
        }
    }

    // Theme state
    val themeState = rememberThemeState()
    val fontSettings = themeState.fontSettings
    val layoutDensity = themeState.layoutDensity
    val locale = themeState.locale
    val backgroundImage = themeState.backgroundImage
    val useDarkMode = themeState.useDarkMode
    val themePaletteStyle = themeState.themePaletteStyle
    val accentColor = remember(themeState.accentColorHex) { parseAccentColor(themeState.accentColorHex) }

    // Watch AI response language config and update directive
    var preferredResponseAILocale by remember { mutableStateOf(AppConfig.chat.defaultResponseAILocale) }

    // Listen for language directive changes from settings
    LaunchedEffect(Unit) {
        EventBus.internalEvents
            .filterIsInstance<LanguageDirectiveChangedEvent>()
            .collect { event ->
                preferredResponseAILocale = event.localeString
            }
    }

    // Watch for window placement changes to update full screen state
    LaunchedEffect(windowState) {
        windowState?.let { state ->
            snapshotFlow { state.placement }
                .collect { placement ->
                    isFullScreen = placement == WindowPlacement.Fullscreen
                }
        }
    }

    LaunchedEffect(preferredResponseAILocale, locale) {
        val localeString = preferredResponseAILocale
        val aiLocale = if (localeString.isNullOrBlank()) {
            null // Let AI auto-detect language
        } else {
            val parts = localeString.split("_")
            if (parts.size == 2) {
                Locale.Builder().setLanguage(parts[0]).setRegion(parts[1]).build()
            } else {
                Locale.Builder().setLanguage(parts[0]).build()
            }
        }
        appContext.setLanguageDirective(aiLocale)
    }

    val onShowAboutMenuAction = {
        isAboutDialogVisible = true
    }
    val onNewStandardChat = {
        sessionManager.activeSessionId
            ?.let { sessionManager.getOrCreateChatViewModel(it).clearChat() }
        currentView = View.CHAT
    }
    val onNewChatMenuAction = {
        if (currentView == View.AGENTS) {
            appShellNavigationState.requestNewAgentConversation()
        } else {
            onNewStandardChat()
        }
    }
    val onNewProjectMenuAction = {
        isNewProjectDialogVisible = true
    }
    val onSearchInSessionsMenuAction = {
        isGlobalSearchDialogVisible = true
    }
    val onFindMenuAction: () -> Unit = {
        if (currentView == View.AGENTS) appShellNavigationState.requestAgentCommand(AgentShellCommand.FIND)
    }
    val onReplaceMenuAction: () -> Unit = {
        if (currentView == View.AGENTS) appShellNavigationState.requestAgentCommand(AgentShellCommand.REPLACE)
    }
    val isEditorFindEnabled = currentView == View.AGENTS && appShellNavigationState.isAgentEditorFindAvailable
    val onFindInFilesMenuAction: () -> Unit = {
        if (currentView == View.AGENTS) appShellNavigationState.requestAgentCommand(AgentShellCommand.FIND_IN_FILES)
    }
    val onReplaceInFilesMenuAction: () -> Unit = {
        if (currentView == View.AGENTS) appShellNavigationState.requestAgentCommand(AgentShellCommand.REPLACE_IN_FILES)
    }
    val onGoToFileMenuAction: () -> Unit = {
        if (currentView == View.AGENTS) appShellNavigationState.requestAgentCommand(AgentShellCommand.GO_TO_FILE)
    }
    val onGoToDefinitionMenuAction: () -> Unit = {
        if (currentView == View.AGENTS) appShellNavigationState.requestAgentCommand(AgentShellCommand.GO_TO_DEFINITION)
    }
    val onFindUsagesMenuAction: () -> Unit = {
        if (currentView == View.AGENTS) appShellNavigationState.requestAgentCommand(AgentShellCommand.FIND_USAGES)
    }
    val onShowSettingsMenuAction = {
        previousView = currentView
        currentView = View.SETTINGS
    }
    val onCheckForUpdatesMenuAction = {
        updateViewModel.checkForUpdates(silent = false)
    }
    val onToggleFullScreenMenuAction: () -> Unit = {
        if (windowState != null) {
            windowState.placement = if (windowState.placement == WindowPlacement.Fullscreen) {
                WindowPlacement.Floating
            } else {
                WindowPlacement.Fullscreen
            }
        }
    }
    val onNavigateToDiscoverMenuAction = {
        currentView = View.DISCOVER
    }
    val onToggleSidebarMenuAction: () -> Unit = {
        appShellNavigationState.toggleSidebar(currentView == View.AGENTS)
    }
    val onInvalidateCachesMenuAction = {
        isInvalidateCacheDialogVisible = true
    }
    val onExportBackupMenuAction = {
        exportBackup()
    }
    val onImportBackupMenuAction = {
        importBackup()
    }
    val onShowGettingStartedMenuAction = {
        isOnboardingWizardVisible = true
    }
    val onOpenTerminalMenuAction = {
        if (terminalPanelState.isOpen) {
            terminalPanelState.close()
            terminalDirectoryRequest = null
        } else {
            terminalPanelState.open()
            Analytics.track(AnalyticsEvent.TERMINAL_OPENED, mapOf("source" to "toolbar"))
        }
    }
    val latestOnOpenTerminalMenuAction by rememberUpdatedState(onOpenTerminalMenuAction)
    val onClearPreferencesMenuAction = {
        isClearPreferencesDialogVisible = true
    }
    val onTogglePlansMenuAction = {
        shouldShowPlansInSidebar = !shouldShowPlansInSidebar
        ApplicationPreferences.setShowPlansInSidebar(shouldShowPlansInSidebar)
        NativeMenuBar.updatePlansMenuLabel(shouldShowPlansInSidebar)
    }
    val onToggleSkillsMenuAction = {
        shouldShowSkillsInSidebar = !shouldShowSkillsInSidebar
        ApplicationPreferences.setShowSkillsInSidebar(shouldShowSkillsInSidebar)
        NativeMenuBar.updateSkillsMenuLabel(shouldShowSkillsInSidebar)
    }
    val onToggleProjectsMenuAction = {
        shouldShowProjectsInSidebar = !shouldShowProjectsInSidebar
        ApplicationPreferences.setShowProjectsInSidebar(shouldShowProjectsInSidebar)
        NativeMenuBar.updateProjectsMenuLabel(shouldShowProjectsInSidebar)
    }
    val onToggleResourceCollectionsMenuAction = {
        shouldShowResourceCollectionsInSidebar = !shouldShowResourceCollectionsInSidebar
        ApplicationPreferences.setShowResourceCollectionsInSidebar(shouldShowResourceCollectionsInSidebar)
        NativeMenuBar.updateResourceCollectionsMenuLabel(shouldShowResourceCollectionsInSidebar)
    }
    val onShowSystemDiagnosticsMenuAction = {
        isSystemDiagnosticsDialogVisible = true
    }
    val onNavigateToBookmarksMenuAction = {
        currentView = View.BOOKMARKS
    }
    val onSupportAskimoMenuAction = {
        wasStarPromptOpenedFromMenu = true
        isStarPromptDialogVisible = true
    }
    val onShareFeedbackMenuAction = {
        feedbackSentiment = "direct"
        wasFeedbackOpenedFromMenu = true
        isFeedbackPromptDialogVisible = true
    }
    val onShowKeyboardShortcutsMenuAction = {
        isKeyboardShortcutsDialogVisible = true
    }

    LaunchedEffect(isEffectiveSidebarExpanded) {
        NativeMenuBar.updateSidebarMenuLabel(isEffectiveSidebarExpanded)
    }

    LaunchedEffect(isEditorFindEnabled) {
        NativeMenuBar.updateEditorFindMenuItems(isEditorFindEnabled)
    }

    // React to locale changes - update menu bar and language settings
    LaunchedEffect(locale, frameWindowScope, appMode) {
        LocalizationManager.setLocale(locale)

        frameWindowScope?.let { scope ->
            NativeMenuBar.setup(
                frameWindowScope = scope,
                onShowAbout = onShowAboutMenuAction,
                onNewChat = onNewChatMenuAction,
                onNewProject = onNewProjectMenuAction,
                onSearchInSessions = onSearchInSessionsMenuAction,
                onShowSettings = onShowSettingsMenuAction,
                onCheckForUpdates = onCheckForUpdatesMenuAction,
                onToggleFullScreen = onToggleFullScreenMenuAction,
                onNavigateToDiscover = onNavigateToDiscoverMenuAction,
                onToggleSidebar = onToggleSidebarMenuAction,
                onInvalidateCaches = onInvalidateCachesMenuAction,
                onExportBackup = onExportBackupMenuAction,
                onImportBackup = onImportBackupMenuAction,
                onShowGettingStarted = onShowGettingStartedMenuAction,
                onOpenTerminal = { latestOnOpenTerminalMenuAction() },
                onClearPreferences = onClearPreferencesMenuAction,
                onTogglePlans = onTogglePlansMenuAction,
                onToggleAgents = onToggleSkillsMenuAction,
                onToggleProjects = onToggleProjectsMenuAction,
                onToggleResourceCollections = onToggleResourceCollectionsMenuAction,
                isPlansVisible = shouldShowPlansInSidebar,
                isAgentsVisible = shouldShowSkillsInSidebar,
                isProjectsVisible = shouldShowProjectsInSidebar,
                isResourceCollectionsVisible = shouldShowResourceCollectionsInSidebar,
                isFullScreen = isFullScreen,
                onShowSystemDiagnostics = onShowSystemDiagnosticsMenuAction,
                onNavigateToBookmarks = onNavigateToBookmarksMenuAction,
                onSupportAskimo = onSupportAskimoMenuAction,
                onShareFeedback = onShareFeedbackMenuAction,
                onShowKeyboardShortcuts = onShowKeyboardShortcutsMenuAction,
                mode = appMode,
                onFind = onFindMenuAction,
                onReplace = onReplaceMenuAction,
                onFindInFiles = onFindInFilesMenuAction,
                onReplaceInFiles = onReplaceInFilesMenuAction,
                onGoToFile = onGoToFileMenuAction,
                onGoToDefinition = onGoToDefinitionMenuAction,
                onFindUsages = onFindUsagesMenuAction,
            )
            NativeMenuBar.updateSidebarMenuLabel(isEffectiveSidebarExpanded)
        }
    }

    val baseColorScheme = generateAppColorScheme(
        isDark = useDarkMode,
        paletteStyle = themePaletteStyle,
    )
    val colorScheme = if (accentColor != null) {
        applyAccentToColorScheme(
            accent = accentColor,
            isDark = useDarkMode,
            paletteStyle = themePaletteStyle,
        )
    } else {
        baseColorScheme
    }

    val handleResumeSession: (String) -> Unit = { sessionId ->
        sessionManager.switchToSession(sessionId)
        selectedProjectId = null
        currentView = View.CHAT
    }

    provideLocalization(locale = locale) {
        CompositionLocalProvider(
            LocalContextMenuRepresentation provides AppContextMenuRepresentation,
            LocalLayoutDensity provides layoutDensity,
            LocalSpacing provides SpacingValues(scale = layoutDensity.scale),
            LocalFooterSlot provides rememberFooterSlot(),
            LocalUriHandler provides CustomUriHandler(
                onShowFileViewer = { title, filePath, content ->
                    fileViewerTitle = title
                    fileViewerPath = filePath
                    fileViewerContent = content
                    isFileViewerDialogVisible = true
                },
                onShowError = { title, message ->
                    errorDialogState = ErrorDialogState(isVisible = true, title = title, message = message)
                },
            ),
        ) {
            askimoTheme(
                colorScheme = colorScheme,
                fontSettings = fontSettings,
            ) {
                if (!isReady) {
                    splashScreen()
                } else {
                    appBackground(
                        backgroundImage = backgroundImage,
                        useDarkMode = useDarkMode,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        // Main application structure: MenuBar → Body (Stack) → Footer
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    if (backgroundImage is BackgroundImage.None) {
                                        MaterialTheme.colorScheme.background
                                    } else {
                                        Transparent
                                    },
                                ),
                        ) {
                            if (Platform.isWindows || Platform.isLinux) {
                                composeTopMenuBar(
                                    onShowAbout = onShowAboutMenuAction,
                                    onNewChat = onNewChatMenuAction,
                                    onNewProject = onNewProjectMenuAction,
                                    onSearchInSessions = onSearchInSessionsMenuAction,
                                    onShowSettings = onShowSettingsMenuAction,
                                    onCheckForUpdates = onCheckForUpdatesMenuAction,
                                    onToggleFullScreen = onToggleFullScreenMenuAction,
                                    onNavigateToDiscover = onNavigateToDiscoverMenuAction,
                                    onToggleSidebar = onToggleSidebarMenuAction,
                                    onInvalidateCaches = onInvalidateCachesMenuAction,
                                    onExportBackup = onExportBackupMenuAction,
                                    onImportBackup = onImportBackupMenuAction,
                                    onShowGettingStarted = onShowGettingStartedMenuAction,
                                    onOpenTerminal = onOpenTerminalMenuAction,
                                    onClearPreferences = onClearPreferencesMenuAction,
                                    onTogglePlans = onTogglePlansMenuAction,
                                    onToggleAgents = onToggleSkillsMenuAction,
                                    onToggleProjects = onToggleProjectsMenuAction,
                                    onToggleResourceCollections = onToggleResourceCollectionsMenuAction,
                                    isPlansVisible = shouldShowPlansInSidebar,
                                    isAgentsVisible = shouldShowSkillsInSidebar,
                                    isProjectsVisible = shouldShowProjectsInSidebar,
                                    isResourceCollectionsVisible = shouldShowResourceCollectionsInSidebar,
                                    isFullScreen = isFullScreen,
                                    onShowSystemDiagnostics = onShowSystemDiagnosticsMenuAction,
                                    onNavigateToBookmarks = onNavigateToBookmarksMenuAction,
                                    onSupportAskimo = onSupportAskimoMenuAction,
                                    onShareFeedback = onShareFeedbackMenuAction,
                                    onShowKeyboardShortcuts = onShowKeyboardShortcutsMenuAction,
                                    isSidebarExpanded = isEffectiveSidebarExpanded,
                                    onExit = onQuit,
                                    mode = appMode,
                                    onFind = onFindMenuAction,
                                    onReplace = onReplaceMenuAction,
                                    isFindEnabled = isEditorFindEnabled,
                                    onFindInFiles = onFindInFilesMenuAction,
                                    onReplaceInFiles = onReplaceInFilesMenuAction,
                                    onGoToFile = onGoToFileMenuAction,
                                    onGoToDefinition = onGoToDefinitionMenuAction,
                                    onFindUsages = onFindUsagesMenuAction,
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .focusRequesterAutoFocus(rootFocusRequester)
                                    .onFocusChanged { hasAppFocus = it.hasFocus }
                                    .focusable()
                                    .onPreviewKeyEvent { keyEvent ->
                                        val shortcut = KeyMapManager.handleKeyEvent(keyEvent, appMode)

                                        when (shortcut) {
                                            AppShortcut.NEW_CHAT -> {
                                                onNewChatMenuAction()
                                                true
                                            }

                                            AppShortcut.CREATE_PROJECT -> {
                                                onNewProjectMenuAction()
                                                true
                                            }

                                            AppShortcut.SEARCH_IN_CHAT -> {
                                                // Outside Chat, let focused views (e.g. the Agent editor) handle find.
                                                if (currentView == View.CHAT) {
                                                    if (chatViewModel?.isSearchMode == false) {
                                                        chatViewModel.enableSearchMode()
                                                    }
                                                    true
                                                } else {
                                                    false
                                                }
                                            }

                                            AppShortcut.GLOBAL_SEARCH -> {
                                                onSearchInSessionsMenuAction()
                                                true
                                            }

                                            AppShortcut.FIND_IN_FILES -> {
                                                onFindInFilesMenuAction()
                                                true
                                            }

                                            AppShortcut.REPLACE_IN_FILES -> {
                                                onReplaceInFilesMenuAction()
                                                true
                                            }

                                            AppShortcut.QUICK_OPEN_SESSION -> {
                                                isQuickSwitcherDialogVisible = true
                                                true
                                            }

                                            AppShortcut.TOGGLE_CHAT_HISTORY -> {
                                                isSessionsExpanded = !isSessionsExpanded
                                                true
                                            }

                                            AppShortcut.OPEN_SETTINGS -> {
                                                onShowSettingsMenuAction()
                                                true
                                            }

                                            AppShortcut.STOP_AI_RESPONSE -> {
                                                if (chatViewModel?.isLoading == true) {
                                                    chatViewModel.cancelResponse()
                                                    true
                                                } else {
                                                    false
                                                }
                                            }

                                            AppShortcut.QUIT_APPLICATION -> {
                                                onQuit()
                                                true
                                            }

                                            AppShortcut.ENTER_FULLSCREEN -> {
                                                onToggleFullScreenMenuAction()
                                                true
                                            }

                                            AppShortcut.NAVIGATE_TO_SESSIONS -> {
                                                currentView = View.SESSIONS
                                                true
                                            }

                                            AppShortcut.NAVIGATE_TO_CHAT -> {
                                                currentView = View.CHAT
                                                true
                                            }

                                            AppShortcut.NAVIGATE_TO_AGENTS -> {
                                                if (FeatureFlags.areAgentsEnabled) {
                                                    appShellNavigationState.collapseAgentSidebar()
                                                    currentView = View.AGENTS
                                                    true
                                                } else {
                                                    false
                                                }
                                            }

                                            AppShortcut.NAVIGATE_TO_PROJECTS -> {
                                                currentView = View.PROJECTS
                                                Analytics.track(AnalyticsEvent.RAG_PANEL_OPENED)
                                                true
                                            }

                                            AppShortcut.SHOW_KEYBOARD_SHORTCUTS -> {
                                                onShowKeyboardShortcutsMenuAction()
                                                true
                                            }

                                            AppShortcut.REPLACE_IN_EDITOR,
                                            AppShortcut.GO_TO_DEFINITION,
                                            AppShortcut.FIND_USAGES,
                                            AppShortcut.NAVIGATE_TO_BOOKMARKS,
                                            AppShortcut.NEW_TERMINAL,
                                            AppShortcut.EXPORT_BACKUP,
                                            AppShortcut.IMPORT_BACKUP,
                                            AppShortcut.CLOSE_SEARCH,
                                            AppShortcut.NEXT_SEARCH_RESULT,
                                            AppShortcut.PREVIOUS_SEARCH_RESULT,
                                            AppShortcut.ATTACH_FILE,
                                            AppShortcut.TOGGLE_VOICE_RECORDING,
                                            AppShortcut.SEND_MESSAGE,
                                            AppShortcut.NEW_LINE,
                                            AppShortcut.TOGGLE_LAST_RESPONSE_PLAYBACK,
                                            AppShortcut.FOCUS_MESSAGE_LIST,
                                            AppShortcut.NEXT_AGENT_TAB,
                                            AppShortcut.PREVIOUS_AGENT_TAB,
                                            AppShortcut.CLOSE_AGENT_TAB,
                                            AppShortcut.REOPEN_CLOSED_AGENT_TAB,
                                            AppShortcut.TOGGLE_MARKDOWN_PREVIEW,
                                            AppShortcut.SELECT_AGENT_TAB_1,
                                            AppShortcut.SELECT_AGENT_TAB_2,
                                            AppShortcut.SELECT_AGENT_TAB_3,
                                            AppShortcut.SELECT_AGENT_TAB_4,
                                            AppShortcut.SELECT_AGENT_TAB_5,
                                            AppShortcut.SELECT_AGENT_TAB_6,
                                            AppShortcut.SELECT_AGENT_TAB_7,
                                            AppShortcut.SELECT_AGENT_TAB_8,
                                            AppShortcut.SELECT_AGENT_TAB_9,
                                            AppShortcut.OPEN_AGENT_FILE,
                                            AppShortcut.REVEAL_OPEN_AGENT_FILE,
                                            AppShortcut.ADD_SELECTION_TO_AGENT,
                                            null,
                                            -> false
                                        }
                                    },
                            ) {
                                if (currentView == View.SETTINGS) {
                                    settingsViewWithSidebar(
                                        onClose = {
                                            currentView = previousView
                                        },
                                        settingsViewModel = settingsViewModel,
                                        selectedSection = settingsSection,
                                        onSectionChange = { section ->
                                            settingsSection = section
                                            if (section == SettingsSection.MCP_SERVERS) {
                                                Analytics.track(AnalyticsEvent.MCP_SETTINGS_OPENED)
                                            }
                                        },
                                    )
                                } else {
                                    // Main View - With sidebar and content

                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(1f),
                                        ) {
                                            var shellWidthPx by remember { mutableIntStateOf(0) }
                                            Row(modifier = Modifier.fillMaxSize().onSizeChanged { shellWidthPx = it.width }) {
                                                BoxWithConstraints {
                                                    // Expanded width follows the saved fraction, capped only by the main content minimum.
                                                    val calculatedWidth = navigationSidebarWidth(maxWidth, sidebarWidthFraction)

                                                    navigationSidebar(
                                                        isExpanded = isEffectiveSidebarExpanded,
                                                        width = calculatedWidth,
                                                        widthAnimationKey = currentView == View.AGENTS,
                                                        currentView = currentView,
                                                        isSessionsExpanded = isSessionsExpanded,
                                                        projectsViewModel = projectsViewModel,
                                                        sessionsViewModel = sessionsViewModel,
                                                        currentSessionId = if (currentView == View.CHAT) activeSessionId else null,
                                                        currentProjectId = if (currentView == View.PROJECT_DETAIL) selectedProjectId else null,
                                                        userProfile = userProfile,
                                                        showPlansInSidebar = shouldShowPlansInSidebar,
                                                        showSkillsInSidebar = shouldShowSkillsInSidebar,
                                                        showProjectsInSidebar = shouldShowProjectsInSidebar,
                                                        showResourceCollectionsInSidebar = shouldShowResourceCollectionsInSidebar,
                                                        onToggleExpand = {
                                                            appShellNavigationState.toggleSidebar(currentView == View.AGENTS)
                                                        },
                                                        onNewChat = onNewStandardChat,
                                                        onToggleProjects = { currentView = View.PROJECTS },
                                                        onNewProject = {
                                                            isNewProjectDialogVisible = true
                                                        },
                                                        onSelectProject = { projectId ->
                                                            selectedProjectId = projectId
                                                            currentView = View.PROJECT_DETAIL
                                                        },
                                                        onToggleSessions = { isSessionsExpanded = !isSessionsExpanded },
                                                        onNavigateToSessions = { currentView = View.SESSIONS },
                                                        onResumeSession = handleResumeSession,
                                                        onDeleteSession = { sessionId ->
                                                            sessionsViewModel.deleteSessionWithCleanup(sessionId)
                                                        },
                                                        onStarSession = { sessionId, isStarred ->
                                                            sessionsViewModel.updateSessionStarred(sessionId, isStarred)
                                                        },
                                                        onStarProject = { projectId, isStarred ->
                                                            projectsViewModel.starProject(projectId, isStarred)
                                                        },
                                                        onRenameSession = { sessionId, _ ->
                                                            sessionsViewModel.showRenameDialog(sessionId)
                                                        },
                                                        onExportSession = { sessionId ->
                                                            sessionsViewModel.exportSession(sessionId)
                                                        },
                                                        onShowSessionSummary = { sessionId ->
                                                            sessionMemorySessionId = sessionId
                                                            isSessionMemoryDialogVisible = true
                                                        },
                                                        onMoveSessionToNewProject = {
                                                            isNewProjectDialogVisible = true
                                                        },
                                                        onEditProject = { projectId ->
                                                            editingProjectId = projectId
                                                            isEditProjectDialogVisible = true
                                                        },
                                                        onDeleteProject = { projectId ->
                                                            projectsViewModel.deleteProject(projectId)
                                                            if (selectedProjectId == projectId) {
                                                                currentView = View.SESSIONS
                                                            }
                                                        },
                                                        onEditUserProfile = {
                                                            isUserProfileDialogVisible = true
                                                        },
                                                        onNavigateToSettings = {
                                                            previousView = currentView
                                                            currentView = View.SETTINGS
                                                        },
                                                        onNavigateToAbout = {
                                                            isAboutDialogVisible = true
                                                        },
                                                        onNavigateToPlans = {
                                                            currentView = View.PLANS
                                                            Analytics.track(AnalyticsEvent.PLAN_VIEW_OPENED)
                                                        },
                                                        onNavigateToSkills = {
                                                            appShellNavigationState.collapseAgentSidebar()
                                                            currentView = View.AGENTS
                                                        },
                                                        onNavigateToResourceCollections = {
                                                            currentView = View.RESOURCE_COLLECTIONS
                                                        },
                                                    )
                                                } // End BoxWithConstraints

                                                // Draggable divider
                                                if (isEffectiveSidebarExpanded) {
                                                    Box(
                                                        modifier = Modifier
                                                            .width(8.dp)
                                                            .fillMaxHeight()
                                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                                            .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
                                                            .pointerInput(Unit) {
                                                                detectDragGestures { change, dragAmount ->
                                                                    change.consume()
                                                                    val shellWidth = shellWidthPx.toDp()
                                                                    if (shellWidth > 0.dp) {
                                                                        sidebarWidthFraction = navigationSidebarFractionAfterDrag(
                                                                            shellWidth = shellWidth,
                                                                            fraction = sidebarWidthFraction,
                                                                            delta = dragAmount.x.toDp(),
                                                                        )
                                                                        ThemePreferences.setMainSidebarWidthFraction(sidebarWidthFraction)
                                                                    }
                                                                }
                                                            },
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Column(
                                                            modifier = Modifier
                                                                .width(2.dp)
                                                                .fillMaxHeight(0.1f),
                                                            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                                                        ) {
                                                            repeat(3) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .size(2.dp)
                                                                        .background(
                                                                            AppColors.tertiaryIconColor(),
                                                                            shape = CircleShape,
                                                                        ),
                                                                )
                                                            }
                                                        }
                                                    }
                                                }

                                                // Main content - only show when chatViewModel exists
                                                if (chatViewModel != null) {
                                                    mainContent(
                                                        currentView = currentView,
                                                        chatViewModel = chatViewModel,
                                                        sessionsViewModel = sessionsViewModel,
                                                        projectsViewModel = projectsViewModel,
                                                        plansViewModel = plansViewModel,
                                                        appContext = appContext,
                                                        sessionManager = sessionManager,
                                                        deleteSessionCommand = deleteSessionCommand,
                                                        onResumeSession = handleResumeSession,
                                                        onNavigateToChat = {
                                                            currentView = View.CHAT
                                                        },
                                                        onNavigateToSessions = {
                                                            currentView = View.SESSIONS
                                                        },
                                                        onSelectProject = { projectId ->
                                                            selectedProjectId = projectId
                                                            currentView = View.PROJECT_DETAIL
                                                        },
                                                        onEditProject = { projectId ->
                                                            editingProjectId = projectId
                                                            isEditProjectDialogVisible = true
                                                        },
                                                        onNewProject = {
                                                            isNewProjectDialogVisible = true
                                                        },
                                                        onNavigateToProjects = {
                                                            currentView = View.PROJECTS
                                                        },
                                                        onNavigateToPlans = {
                                                            currentView = View.PLANS
                                                            Analytics.track(AnalyticsEvent.PLAN_VIEW_OPENED)
                                                        },
                                                        onNavigateToSkills = {
                                                            appShellNavigationState.collapseAgentSidebar()
                                                            currentView = View.AGENTS
                                                        },
                                                        onNewAgentTask = { workspacePath ->
                                                            appShellNavigationState.requestAgentOpen(workspacePath, newConversation = true)
                                                            appShellNavigationState.collapseAgentSidebar()
                                                            currentView = View.AGENTS
                                                        },
                                                        onOpenAgentConversation = { workspacePath, conversationId ->
                                                            appShellNavigationState.requestAgentOpen(workspacePath, conversationId = conversationId)
                                                            appShellNavigationState.collapseAgentSidebar()
                                                            currentView = View.AGENTS
                                                        },
                                                        onNavigateToDiscover = {
                                                            currentView = View.DISCOVER
                                                        },
                                                        externalAgentOpenRequest = appShellNavigationState.agentOpenRequest,
                                                        consumeExternalAgentOpenRequest = appShellNavigationState::consumeAgentOpenRequest,
                                                        externalNewConversationRequestKey =
                                                        appShellNavigationState.agentNewConversationRequestKey,
                                                        consumeExternalNewConversationRequest =
                                                        appShellNavigationState::consumeNewAgentConversationRequest,
                                                        externalAgentCommandRequest =
                                                        appShellNavigationState.agentCommandRequest,
                                                        consumeExternalAgentCommandRequest =
                                                        appShellNavigationState::consumeAgentCommandRequest,
                                                        onAgentEditorFindAvailabilityChange =
                                                        appShellNavigationState::updateAgentEditorFindAvailability,
                                                        onOpenTerminal = { directory ->
                                                            if (!terminalPanelState.isOpen) {
                                                                Analytics.track(AnalyticsEvent.TERMINAL_OPENED, mapOf("source" to "workspace"))
                                                            }
                                                            terminalDirectoryRequest = TerminalDirectoryRequest(directory)
                                                            terminalPanelState.open()
                                                        },
                                                        onRunInTerminal = { directory, command, title ->
                                                            if (!terminalPanelState.isOpen) {
                                                                Analytics.track(AnalyticsEvent.TERMINAL_OPENED, mapOf("source" to "git_blame"))
                                                            }
                                                            terminalDirectoryRequest = TerminalDirectoryRequest(
                                                                directory = directory,
                                                                initialCommand = command,
                                                                title = title,
                                                            )
                                                            terminalPanelState.open()
                                                        },
                                                        quickRunPanelState = quickRunPanelState,
                                                        onShowQuickRuns = terminalPanelState::showQuickRuns,
                                                        onNavigateToSkillsSettings = {
                                                            settingsSection = SettingsSection.SKILLS
                                                            previousView = currentView
                                                            currentView = View.SETTINGS
                                                        },
                                                        onNavigateToPlanDetail = {
                                                            currentView = View.PLAN_DETAIL
                                                        },
                                                        onNavigateToPlanEditor = {
                                                            currentView = View.PLAN_EDITOR
                                                        },
                                                        activeSessionId = activeSessionId,
                                                        onChatStateChange = { inputText, attachments, editingMessage ->
                                                            activeSessionId?.let { sessionId ->
                                                                sessionChatStates[sessionId] = ChatViewState(
                                                                    inputText = inputText,
                                                                    attachments = attachments,
                                                                    editingMessage = editingMessage,
                                                                )
                                                            }
                                                        },
                                                        selectedProjectId = selectedProjectId,
                                                        userAvatarPath = userProfile?.run { preferences["avatarPath"] },
                                                        userProfile = userProfile,
                                                        discoverViewModel = discoverViewModel,
                                                        bookmarksViewModel = bookmarksViewModel,
                                                        showTokenUsageCard = isTokenUsageCardVisible,
                                                        onToggleTokenUsageCard = { enabled ->
                                                            isTokenUsageCardVisible = enabled
                                                            ApplicationPreferences.setShowTokenUsageCard(enabled)
                                                        },
                                                        onOpenSystemDiagnostics = {
                                                            isSystemDiagnosticsDialogVisible = true
                                                        },
                                                        onNavigateToMcpSettings = {
                                                            settingsSection = SettingsSection.MCP_SERVERS
                                                            previousView = currentView
                                                            currentView = View.SETTINGS
                                                        },
                                                        onNavigateToAiProviderSettings = {
                                                            settingsSection = SettingsSection.AI_PROVIDER
                                                            previousView = currentView
                                                            currentView = View.SETTINGS
                                                        },
                                                        onSelectCollection = { collectionId ->
                                                            selectedCollectionId = collectionId
                                                            currentView = View.RESOURCE_COLLECTION_DETAIL
                                                        },
                                                        onNavigateBackFromCollection = {
                                                            currentView = View.RESOURCE_COLLECTIONS
                                                            selectedCollectionId = null
                                                            resourceCollectionsViewModel.refresh()
                                                        },
                                                        onNavigateToResourceCollections = {
                                                            currentView = View.RESOURCE_COLLECTIONS
                                                        },
                                                        selectedCollectionId = selectedCollectionId,
                                                        resourceCollectionsViewModel = resourceCollectionsViewModel,
                                                    )
                                                } else {
                                                    Box(
                                                        modifier = Modifier.fillMaxSize(),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Text(
                                                            text = stringResource("chat.no.active.session"),
                                                            style = AppTextStyles.bodySecondary,
                                                        )
                                                    }
                                                }
                                            } // End Row (sidebar + divider + content)
                                        }
                                    } // End of main content column (chat/sessions)
                                } // End of if-else (Settings OR Chat/Sessions)
                            } // End of Row (Stack body)

                            // Terminal Panel - above the footer
                            if (terminalPanelState.isOpen) {
                                bottomPanel(
                                    terminalState = terminalPanelState,
                                    onClose = {
                                        terminalPanelState.close()
                                        terminalDirectoryRequest = null
                                    },
                                    pendingCommand = pendingTerminalCommand,
                                    onPendingCommandConsumed = { requestId ->
                                        if (pendingTerminalCommand?.id == requestId) pendingTerminalCommand = null
                                    },
                                    openDirectoryRequest = terminalDirectoryRequest.takeIf { currentView == View.AGENTS },
                                    // Quick Runs belong to the Agent workspace, whose header hosts their dialog.
                                    quickRunPanelState = quickRunPanelState.takeIf { currentView == View.AGENTS },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            // Footer - Always visible at bottom
                            footerBar(
                                onShowUpdateDetails = {
                                    updateViewModel.showUpdateDialogForExistingRelease()
                                },
                                onAddProvider = {
                                    settingsViewModel.openAddProviderWizard()
                                },
                            )
                        } // End of main Column
                        toastHost()
                    } // End appBackground

                    // Invalidate cache confirmation dialog
                    if (isInvalidateCacheDialogVisible) {
                        alertDialog(
                            onDismissRequest = { isInvalidateCacheDialogVisible = false },
                            title = { Text(stringResource("menu.invalidate.caches.title")) },
                            text = { Text(stringResource("menu.invalidate.caches.message")) },
                            confirmButton = {
                                dangerButton(
                                    onClick = {
                                        isInvalidateCacheDialogVisible = false
                                        // Post the invalidate cache event
                                        EventBus.post(InvalidateCacheEvent())
                                        // Show success dialog
                                        isCacheDeletedDialogVisible = true
                                    },
                                ) {
                                    Text(stringResource("action.yes"))
                                }
                            },
                            dismissButton = {
                                secondaryButton(
                                    onClick = { isInvalidateCacheDialogVisible = false },
                                ) {
                                    Text(stringResource("action.cancel"))
                                }
                            },
                        )
                    }

                    // Cache deleted success dialog
                    if (isCacheDeletedDialogVisible) {
                        alertDialog(
                            onDismissRequest = { isCacheDeletedDialogVisible = false },
                            title = { Text(stringResource("menu.invalidate.caches.success.title")) },
                            text = { Text(stringResource("menu.invalidate.caches.success.message")) },
                            confirmButton = {
                                primaryButton(
                                    onClick = { isCacheDeletedDialogVisible = false },
                                ) {
                                    Text(stringResource("action.ok"))
                                }
                            },
                        )
                    }

                    // Clear preferences confirmation dialog
                    if (isClearPreferencesDialogVisible) {
                        alertDialog(
                            onDismissRequest = { isClearPreferencesDialogVisible = false },
                            title = { Text(stringResource("menu.clear.preferences.title")) },
                            text = { Text(stringResource("menu.clear.preferences.message")) },
                            confirmButton = {
                                dangerButton(
                                    onClick = {
                                        isClearPreferencesDialogVisible = false
                                        ApplicationPreferences.clearAll()
                                        isPreferencesClearedDialogVisible = true
                                    },
                                ) {
                                    Text(stringResource("action.yes"))
                                }
                            },
                            dismissButton = {
                                secondaryButton(
                                    onClick = { isClearPreferencesDialogVisible = false },
                                ) {
                                    Text(stringResource("action.cancel"))
                                }
                            },
                        )
                    }

                    // Preferences cleared success dialog
                    if (isPreferencesClearedDialogVisible) {
                        alertDialog(
                            onDismissRequest = { isPreferencesClearedDialogVisible = false },
                            title = { Text(stringResource("menu.clear.preferences.success.title")) },
                            text = { Text(stringResource("menu.clear.preferences.success.message")) },
                            confirmButton = {
                                primaryButton(
                                    onClick = { isPreferencesClearedDialogVisible = false },
                                ) {
                                    Text(stringResource("action.ok"))
                                }
                            },
                        )
                    }

                    // Import backup confirmation dialog
                    if (isImportBackupConfirmVisible) {
                        alertDialog(
                            onDismissRequest = {
                                isImportBackupConfirmVisible = false
                                pendingImportBackupPath = null
                            },
                            title = { Text(stringResource("backup.import.confirm.title")) },
                            text = { Text(stringResource("backup.import.confirm.message")) },
                            confirmButton = {
                                primaryButton(
                                    onClick = {
                                        isImportBackupConfirmVisible = false
                                        pendingImportBackupPath?.let { path ->
                                            scope.launch {
                                                try {
                                                    withContext(Dispatchers.IO) {
                                                        BackupManager.importBackup(path)
                                                    }

                                                    errorDialogState = ErrorDialogState(
                                                        isVisible = true,
                                                        title = LocalizationManager.getString("backup.import.success.title"),
                                                        message = LocalizationManager.getString("backup.import.success.message"),
                                                    )
                                                } catch (e: CancellationException) {
                                                    throw e
                                                } catch (e: Exception) {
                                                    errorDialogState = ErrorDialogState(
                                                        isVisible = true,
                                                        title = LocalizationManager.getString("backup.import.error.title"),
                                                        message = LocalizationManager.getString("backup.import.error.message", e.message ?: "Unknown error"),
                                                    )
                                                    log.error("Error importing backup.", e)
                                                } finally {
                                                    pendingImportBackupPath = null
                                                }
                                            }
                                        }
                                    },
                                ) {
                                    Text(stringResource("action.yes"))
                                }
                            },
                            dismissButton = {
                                secondaryButton(
                                    onClick = {
                                        isImportBackupConfirmVisible = false
                                        pendingImportBackupPath = null
                                    },
                                ) {
                                    Text(stringResource("action.cancel"))
                                }
                            },
                        )
                    }

                    // Provider setup required dialog
                    if (isProviderSetupDialogVisible) {
                        AppComponents.scaffoldDialog(
                            onDismissRequest = {
                                isProviderSetupDialogVisible = false
                                localAiCapabilityFailureMessage = null
                            },
                            width = 520.dp,
                            title = {
                                Text(
                                    text = stringResource("provider.setup.required.title"),
                                )
                            },
                        ) {
                            Text(
                                text = stringResource("provider.setup.required.message"),
                                style = AppTextStyles.body,
                            )
                            localAiCapabilityFailureMessage?.let { message ->
                                Text(
                                    text = message,
                                    style = AppTextStyles.caption,
                                    color = AppColors.warningColor(),
                                )
                            }

                            Spacer(Modifier.height(Spacing.large))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                            ) {
                                providerSetupOptionCard(
                                    icon = Icons.Default.Cloud,
                                    title = stringResource("provider.setup.required.button"),
                                    subtitle = stringResource("provider.setup.required.button.subtitle"),
                                    onClick = {
                                        isProviderSetupDialogVisible = false
                                        settingsViewModel.onChangeProvider()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                providerSetupOptionCard(
                                    icon = Icons.Default.Computer,
                                    title = stringResource("provider.setup.required.use_local_ai"),
                                    subtitle = stringResource("provider.setup.required.use_local_ai.subtitle"),
                                    onClick = {
                                        val isPlatformSupported = LlamaServerCatalog.detectCurrentPlatform() != null
                                        if (isPlatformSupported) {
                                            isProviderSetupDialogVisible = false
                                            localAiCapabilityFailureMessage = null
                                            isLocalLlmQuickSetupDialogVisible = true
                                        } else {
                                            // Only an unsupported OS/arch blocks this path; RAM is
                                            // advisory-only, shown per-model in the picker instead.
                                            localAiCapabilityFailureMessage =
                                                LocalizationManager.getString("settings.local_llm.binary.unsupported_platform")
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            Spacer(Modifier.height(Spacing.large))

                            // De-emphasized "do nothing for now" escape hatch, set apart from
                            // the two real setup paths above.
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                linkButton(
                                    onClick = {
                                        isProviderSetupDialogVisible = false
                                        localAiCapabilityFailureMessage = null
                                    },
                                ) {
                                    Text(stringResource("provider.setup.required.skip"))
                                }
                            }
                        }
                    }

                    if (isLocalLlmQuickSetupDialogVisible) {
                        localLlmQuickSetupDialog(
                            onDismiss = { isLocalLlmQuickSetupDialogVisible = false },
                            onOpenFullSettings = {
                                isLocalLlmQuickSetupDialogVisible = false
                                settingsSection = SettingsSection.LOCAL_LLM
                                previousView = currentView
                                currentView = View.SETTINGS
                            },
                        )
                    }

                    val wizard = settingsViewModel.wizardViewModel
                    if (wizard != null) {
                        providerWizardDialog(viewModel = wizard)
                    }

                    // About Dialog
                    if (isAboutDialogVisible) {
                        aboutDialog(onDismiss = { isAboutDialogVisible = false })
                    }

                    // System Diagnostics Dialog
                    if (isSystemDiagnosticsDialogVisible) {
                        systemResourcesDialog(
                            onDismiss = { isSystemDiagnosticsDialogVisible = false },
                            onExportTelemetry = {
                                scope.launch {
                                    val timestamp = withContext(Dispatchers.IO) {
                                        LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                                    }
                                    val targetFile = FileDialogUtils.pickSavePath(
                                        suggestedName = "telemetry_$timestamp",
                                        extension = "zip",
                                        title = LocalizationManager.getString("telemetry.export.dialog.title"),
                                    )

                                    if (targetFile != null) {
                                        val result = TelemetryExportService.export(appContext.telemetry, targetFile)
                                        if (result.isFailure) {
                                            errorDialogState = ErrorDialogState(
                                                isVisible = true,
                                                title = LocalizationManager.getString("telemetry.export.error.title"),
                                                message = LocalizationManager.getString(
                                                    "telemetry.export.error.message",
                                                    result.exceptionOrNull()?.message ?: "Unknown error",
                                                ),
                                            )
                                        }
                                    }
                                }
                            },
                            telemetryContent = { telemetryPanel(maxHeight = 480.dp) },
                        )
                    }

                    // Keyboard Shortcuts Dialog
                    if (isKeyboardShortcutsDialogVisible) {
                        keyboardShortcutsDialog(
                            onDismiss = { isKeyboardShortcutsDialogVisible = false },
                        )
                    }

                    // User Profile Dialog
                    if (isUserProfileDialogVisible) {
                        userProfile?.let { currentProfile ->
                            userProfileDialog(
                                profile = currentProfile,
                                onDismiss = { isUserProfileDialogVisible = false },
                                onSave = { updatedProfile ->
                                    scope.launch {
                                        val profileRepo = DatabaseManager.getInstance().getUserProfileRepository()
                                        withContext(Dispatchers.IO) {
                                            profileRepo.saveProfile(updatedProfile)
                                        }
                                        userProfile = updatedProfile

                                        // Update AppContext with new personalization directive
                                        val personalizationContext = withContext(Dispatchers.IO) {
                                            profileRepo.getPersonalizationContext()
                                        }
                                        AppContext.getInstance().setUserProfileDirective(personalizationContext)

                                        isUserProfileDialogVisible = false
                                    }
                                },
                            )
                        }
                    }

                    // Onboarding Wizard Dialog
                    if (isOnboardingWizardVisible) {
                        onboardingWizardDialog(
                            initialName = userProfile?.name.orEmpty(),
                            initialOccupation = userProfile?.occupation.orEmpty(),
                            onPersonaSelected = { plans, skills, projects ->
                                shouldShowPlansInSidebar = plans
                                shouldShowSkillsInSidebar = skills
                                shouldShowProjectsInSidebar = projects
                                NativeMenuBar.updatePlansMenuLabel(plans)
                                NativeMenuBar.updateSkillsMenuLabel(skills)
                                NativeMenuBar.updateProjectsMenuLabel(projects)
                            },
                            onComplete = { locale, analyticsAccepted, name, occupation ->
                                scope.launch {
                                    ThemePreferences.setLocale(locale)
                                    if (analyticsAccepted) Analytics.optIn() else Analytics.optOut()
                                    if (name.isNotBlank() || occupation.isNotBlank()) {
                                        val profileRepo = DatabaseManager.getInstance().getUserProfileRepository()
                                        val updated = (
                                            userProfile ?: UserProfile(
                                                id = UUID.randomUUID().toString(),
                                            )
                                            ).copy(
                                            name = name.takeIf { it.isNotBlank() },
                                            occupation = occupation.takeIf { it.isNotBlank() },
                                        )
                                        withContext(Dispatchers.IO) { profileRepo.saveProfile(updated) }
                                        userProfile = updated
                                        val ctx = withContext(Dispatchers.IO) { profileRepo.getPersonalizationContext() }
                                        AppContext.getInstance().setUserProfileDirective(ctx)
                                    }
                                    ApplicationPreferences.markOnboardingCompleted()
                                    isOnboardingWizardVisible = false
                                }
                            },
                        )
                    }

                    if (updateViewModel.isUpdateDialogVisible || updateViewModel.errorMessage != null) {
                        updateCheckDialog(
                            viewModel = updateViewModel,
                            onDismiss = {
                                updateViewModel.dismissUpdateDialog()
                            },
                        )
                    }

                    if (sessionsViewModel.isExportDialogVisible) {
                        exportSessionDialog(
                            sessionTitle = sessionsViewModel.exportSessionTitle,
                            selectedFormat = sessionsViewModel.exportFormat,
                            defaultFilename = sessionsViewModel.exportDefaultFilename,
                            onFormatChange = { format ->
                                sessionsViewModel.updateExportFormat(format)
                            },
                            onDismiss = { sessionsViewModel.dismissExportDialog() },
                            onExport = { fullPath ->
                                sessionsViewModel.executeExport(fullPath)
                            },
                        )
                    }

                    sessionsViewModel.successMessage?.let { message ->
                        AppComponents.alertDialog(
                            onDismissRequest = { sessionsViewModel.dismissSuccessMessage() },
                            modifier = Modifier.width(450.dp),
                            icon = { successIcon(size = 32.dp) },
                            title = {
                                Text(
                                    text = stringResource("session.export.success.title"),
                                )
                            },
                            text = {
                                Text(
                                    text = message,
                                    style = AppTextStyles.bodySecondary,
                                )
                            },
                            confirmButton = {
                                primaryButton(onClick = { sessionsViewModel.dismissSuccessMessage() }) {
                                    Text(stringResource("action.ok"))
                                }
                            },
                        )
                    }

                    // File Overwrite Confirmation Dialog
                    if (sessionsViewModel.isOverwriteConfirmationVisible) {
                        AppComponents.alertDialog(
                            onDismissRequest = { sessionsViewModel.cancelOverwrite() },
                            modifier = Modifier.width(450.dp),
                            icon = {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(32.dp),
                                )
                            },
                            title = {
                                Text(
                                    text = stringResource("file.overwrite.title"),
                                )
                            },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                                    Text(
                                        text = stringResource("file.overwrite.message"),
                                        style = AppTextStyles.bodySecondary,
                                    )
                                    sessionsViewModel.pendingExportPath?.let { path ->
                                        Text(
                                            text = path,
                                            style = AppTextStyles.caption,
                                        )
                                    }
                                }
                            },
                            dismissButton = {
                                secondaryButton(onClick = { sessionsViewModel.cancelOverwrite() }) {
                                    Text(stringResource("action.cancel"))
                                }
                            },
                            confirmButton = {
                                dangerButton(onClick = { sessionsViewModel.confirmOverwrite() }) {
                                    Text(stringResource("file.overwrite.confirm"))
                                }
                            },
                        )
                    }

                    // Rename Session Dialog
                    if (sessionsViewModel.isRenameDialogVisible) {
                        renameSessionDialog(
                            currentTitle = sessionsViewModel.renameCurrentTitle,
                            onDismiss = { sessionsViewModel.dismissRenameDialog() },
                            onRename = { newTitle ->
                                sessionsViewModel.executeRename(newTitle)
                                // Refresh the session title in ChatViewModel if currently viewing this session
                                chatViewModel?.refreshSessionTitle()
                            },
                        )
                    }

                    // Session Memory Dialog (Developer Mode)
                    if (isSessionMemoryDialogVisible) {
                        sessionMemoryDialog(
                            sessionId = sessionMemorySessionId,
                            onLoadMemory = { sid ->
                                withContext(Dispatchers.IO) {
                                    DatabaseManager.getInstance().getSessionMemoryRepository().getBySessionId(sid)
                                }
                            },
                            onDismiss = {
                                isSessionMemoryDialogVisible = false
                                sessionMemorySessionId = null
                            },
                        )
                    }

                    // Star Prompt Dialog (One-time after usage)
                    if (isStarPromptDialogVisible) {
                        starPromptDialog(
                            onDismiss = {
                                wasStarPromptOpenedFromMenu = false
                                isStarPromptDialogVisible = false
                            },
                            onMaybeLater = {
                                Analytics.track(AnalyticsEvent.STAR_PROMPT_DISMISSED)
                                if (!wasStarPromptOpenedFromMenu) {
                                    AccountPreferences.device().snoozeStarPrompt()
                                }
                            },
                            onStar = {
                                Analytics.track(AnalyticsEvent.STAR_PROMPT_ACCEPTED)
                                AccountPreferences.device().markStarredPositively()
                                AccountPreferences.device().dismissStarPromptPermanently()
                                runCatching {
                                    if (Desktop.isDesktopSupported()) {
                                        Desktop.getDesktop().browse(
                                            URI("https://github.com/askimo-ai/askimo"),
                                        )
                                    }
                                }.onFailure { log.error("Can not open the browser", it) }
                            },
                            onAlreadyStarred = {
                                Analytics.track(AnalyticsEvent.STAR_PROMPT_ACCEPTED)
                                AccountPreferences.device().markStarredPositively()
                                AccountPreferences.device().dismissStarPromptPermanently()
                                wasStarPromptOpenedFromMenu = false
                                isStarPromptDialogVisible = false
                            },
                            showReminderOnMaybeLater = !wasStarPromptOpenedFromMenu,
                        )
                    }

                    // Share Prompt Dialog (power-user milestone, separate from the star prompt)
                    if (isSharePromptDialogVisible) {
                        sharePromptDialog(
                            onDismiss = {
                                isSharePromptDialogVisible = false
                            },
                            onMaybeLater = {
                                Analytics.track(AnalyticsEvent.SHARE_PROMPT_DISMISSED)
                                AccountPreferences.device().snoozeSharePrompt()
                            },
                            onShared = {
                                Analytics.track(AnalyticsEvent.SHARE_PROMPT_ACCEPTED)
                                AccountPreferences.device().dismissSharePromptPermanently()
                            },
                            onClose = {
                                isSharePromptDialogVisible = false
                            },
                        )
                    }

                    // Happiness Gate Dialog — shown first; only happy users see the star prompt
                    if (isHappinessGateDialogVisible) {
                        happinessGateDialog(
                            onHappy = {
                                isHappinessGateDialogVisible = false
                                wasStarPromptOpenedFromMenu = false
                                isStarPromptDialogVisible = true
                                Analytics.track(AnalyticsEvent.STAR_PROMPT_SHOWN)
                            },
                            onNeutral = {
                                isHappinessGateDialogVisible = false
                                feedbackSentiment = "neutral"
                                isFeedbackPromptDialogVisible = true
                            },
                            onUnhappy = {
                                isHappinessGateDialogVisible = false
                                feedbackSentiment = "unhappy"
                                isFeedbackPromptDialogVisible = true
                            },
                        )
                    }

                    // Feedback prompt — shown after neutral/unhappy; user picks reasons and optionally adds a comment
                    if (isFeedbackPromptDialogVisible) {
                        feedbackPromptDialog(
                            onSubmit = { reasons, comment, email ->
                                val effectiveSentiment = if (
                                    feedbackSentiment in listOf("unhappy", "neutral") && comment.isBlank()
                                ) {
                                    "no_comment"
                                } else {
                                    feedbackSentiment
                                }
                                Analytics.sendFeedbackDirect(
                                    sentiment = effectiveSentiment,
                                    reasons = reasons.joinToString(",") { it.name.lowercase() },
                                    comment = comment,
                                    email = email.trim(),
                                )
                            },
                            onClose = {
                                if (!wasFeedbackOpenedFromMenu) {
                                    AccountPreferences.device().markFeedbackCompletedWithoutStarring()
                                }
                                AccountPreferences.device().dismissStarPromptPermanently()
                                wasFeedbackOpenedFromMenu = false
                                isFeedbackPromptDialogVisible = false
                            },
                            onSnooze = {
                                AccountPreferences.device().snoozeStarPrompt()
                                wasFeedbackOpenedFromMenu = false
                                isFeedbackPromptDialogVisible = false
                            },
                            showReminderOnSkip = !wasFeedbackOpenedFromMenu,
                            pathSentiment = if (wasFeedbackOpenedFromMenu) null else feedbackSentiment,
                        )
                    }

                    // VRR / G-Sync hint dialog (Windows, one-time, high-refresh displays)
                    if (isVrrHintDialogVisible) {
                        alertDialog(
                            onDismissRequest = {
                                AccountPreferences.device().dismissVrrHint()
                                isVrrHintDialogVisible = false
                            },
                            title = { Text(stringResource("settings.hardware.acceleration.vrr.hint.title")) },
                            text = { Text(stringResource("settings.hardware.acceleration.vrr.hint.message")) },
                            confirmButton = {
                                primaryButton(
                                    onClick = {
                                        AccountPreferences.device().setHardwareAccelerationEnabled(false)
                                        AccountPreferences.device().dismissVrrHint()
                                        isVrrHintDialogVisible = false
                                        errorDialogState = ErrorDialogState(
                                            isVisible = true,
                                            title = LocalizationManager.getString("settings.hardware.acceleration.restart.title"),
                                            message = LocalizationManager.getString("settings.hardware.acceleration.restart.message"),
                                        )
                                    },
                                ) {
                                    Text(stringResource("settings.hardware.acceleration.vrr.hint.disable"))
                                }
                            },
                            dismissButton = {
                                secondaryButton(
                                    onClick = {
                                        AccountPreferences.device().dismissVrrHint()
                                        isVrrHintDialogVisible = false
                                    },
                                ) {
                                    Text(stringResource("settings.hardware.acceleration.vrr.hint.keep"))
                                }
                            },
                        )
                    }

                    if (errorDialogState.isVisible) {
                        errorDialog(
                            title = errorDialogState.title,
                            message = errorDialogState.message,
                            linkText = errorDialogState.linkText,
                            linkUrl = errorDialogState.linkUrl,
                            details = errorDialogState.details,
                            actionLabel = errorDialogState.actionLabel,
                            action = errorDialogState.action,
                            onDismiss = {
                                errorDialogState = ErrorDialogState()
                            },
                        )
                    }

                    // File Viewer Dialog (fallback when system cannot open files)
                    if (isFileViewerDialogVisible) {
                        fileViewerDialog(
                            title = fileViewerTitle,
                            filePath = fileViewerPath,
                            content = fileViewerContent,
                            onDismiss = {
                                isFileViewerDialogVisible = false
                            },
                        )
                    }

                    // New Project Dialog
                    if (isNewProjectDialogVisible) {
                        newProjectDialog(
                            onDismiss = { isNewProjectDialogVisible = false },
                            onCreateProject = { _, _ ->
                                projectsViewModel.refresh()
                            },
                            onNavigateToProject = { projectId ->
                                isNewProjectDialogVisible = false
                                projectsViewModel.refresh()
                                selectedProjectId = projectId
                                currentView = View.PROJECT_DETAIL
                            },
                        )
                    }

                    // Edit Project Dialog
                    val currentEditingProjectId = editingProjectId
                    if (isEditProjectDialogVisible && currentEditingProjectId != null) {
                        editProjectDialog(
                            projectId = currentEditingProjectId,
                            onDismiss = {
                                isEditProjectDialogVisible = false
                                editingProjectId = null
                            },
                            onSave = { projectId, name, description, knowledgeSources ->
                                projectsViewModel.updateProject(projectId, name, description, knowledgeSources)
                                isEditProjectDialogVisible = false
                                editingProjectId = null
                            },
                            onSetDefaultDirective = { projectId, directiveId ->
                                projectsViewModel.setDefaultDirective(projectId, directiveId)
                            },
                        )
                    }

                    if (isGlobalSearchDialogVisible) {
                        globalSearchDialog(
                            onDismiss = { isGlobalSearchDialogVisible = false },
                            onNavigateToMessage = { sessionId, messageId ->
                                log.debug("Navigate to message: sessionId='$sessionId', messageId='$messageId'")

                                isGlobalSearchDialogVisible = false

                                if (currentView != View.CHAT) {
                                    log.debug("Switching from {} to CHAT view", currentView)
                                    currentView = View.CHAT
                                }

                                sessionManager.switchToSession(sessionId)

                                scope.launch {
                                    val chatViewModel = sessionManager.getOrCreateChatViewModel(sessionId)

                                    snapshotFlow { chatViewModel.messages }
                                        .first { messages ->
                                            messages.isNotEmpty() && messages.any { it.id == messageId }
                                        }

                                    val messageTimestamp = chatViewModel.messages.find { it.id == messageId }?.timestamp

                                    if (messageTimestamp != null) {
                                        log.debug(
                                            "Messages loaded, jumping to message with timestamp: {}",
                                            messageTimestamp,
                                        )
                                        chatViewModel.jumpToMessage(messageId, messageTimestamp)
                                    } else {
                                        log.warn("Message not found or has no timestamp after loading: messageId='$messageId'")
                                    }
                                }
                            },
                        )
                    }

                    if (isQuickSwitcherDialogVisible) {
                        quickSwitcherDialog(
                            sessions = sessionsViewModel.recentSessions,
                            onDismiss = { isQuickSwitcherDialogVisible = false },
                            onSelectSession = { sessionId ->
                                isQuickSwitcherDialogVisible = false
                                if (currentView != View.CHAT) {
                                    currentView = View.CHAT
                                }
                                handleResumeSession(sessionId)
                            },
                        )
                    }
                } // MaterialTheme
            } // CompositionLocalProvider
        } // ProvideLocalization
    }
}

@Composable
private fun providerSetupOptionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.clickableCard(cornerRadius = 12.dp, onClick = onClick),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = title,
                style = AppTextStyles.sectionTitle,
                textAlign = TextAlign.Center,
            )
            Text(
                text = subtitle,
                style = AppTextStyles.caption,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun mainContent(
    currentView: View,
    chatViewModel: ChatViewModel,
    sessionsViewModel: SessionsViewModel,
    projectsViewModel: ProjectsViewModel,
    plansViewModel: PlansViewModel,
    appContext: AppContext,
    sessionManager: SessionManager,
    deleteSessionCommand: DeleteSessionFromProjectCommand,
    onResumeSession: (String) -> Unit,
    onNavigateToChat: () -> Unit,
    onNavigateToSessions: () -> Unit,
    onSelectProject: (String) -> Unit,
    onEditProject: (String) -> Unit,
    onNewProject: () -> Unit = {},
    onNavigateToProjects: () -> Unit = {},
    onNavigateToPlans: () -> Unit = {},
    onNavigateToSkills: () -> Unit = {},
    onNewAgentTask: (workspacePath: String?) -> Unit = {},
    onOpenAgentConversation: (workspacePath: String, conversationId: String) -> Unit = { _, _ -> },
    onNavigateToDiscover: () -> Unit = {},
    externalAgentOpenRequest: AgentOpenRequest? = null,
    consumeExternalAgentOpenRequest: (AgentOpenRequest) -> Boolean = { true },
    externalNewConversationRequestKey: Int = 0,
    consumeExternalNewConversationRequest: (Int) -> Boolean = { it > 0 },
    externalAgentCommandRequest: AgentShellCommandRequest? = null,
    consumeExternalAgentCommandRequest: (AgentShellCommandRequest) -> Boolean = { true },
    onAgentEditorFindAvailabilityChange: (Boolean) -> Unit = {},
    onOpenTerminal: (File) -> Unit = {},
    onRunInTerminal: (directory: File, command: String, title: String) -> Unit = { _, _, _ -> },
    quickRunPanelState: QuickRunPanelState? = null,
    onShowQuickRuns: () -> Unit = {},
    onNavigateToSkillsSettings: () -> Unit = {},
    onNavigateToPlanDetail: () -> Unit = {},
    onNavigateToPlanEditor: () -> Unit = {},
    onNavigateToMcpSettings: () -> Unit = {},
    onNavigateToAiProviderSettings: () -> Unit = {},
    onSelectCollection: (String) -> Unit = {},
    onNavigateBackFromCollection: () -> Unit = {},
    onNavigateToResourceCollections: () -> Unit = {},
    activeSessionId: String?,
    onChatStateChange: (TextFieldValue, List<FileAttachmentDTO>, ChatMessageDTO?) -> Unit,
    selectedProjectId: String?,
    selectedCollectionId: String?,
    userAvatarPath: String? = null,
    userProfile: UserProfile? = null,
    discoverViewModel: DiscoverViewModel,
    showTokenUsageCard: Boolean = true,
    onToggleTokenUsageCard: (Boolean) -> Unit = {},
    onOpenSystemDiagnostics: () -> Unit = {},
    bookmarksViewModel: BookmarksViewModel? = null,
    resourceCollectionsViewModel: ResourceCollectionsViewModel? = null,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (LocalBackgroundActive.current) {
                    Transparent
                } else {
                    MaterialTheme.colorScheme.background
                },
            ),
    ) {
        when (currentView) {
            View.DISCOVER -> discoverView(
                userProfile = userProfile,
                recentSessions = sessionsViewModel.recentSessions.take(10),
                viewModel = discoverViewModel,
                onNewChat = onNavigateToChat,
                onResumeSession = onResumeSession,
                onNavigateToSessions = onNavigateToSessions,
                onNavigateToProjects = onNavigateToProjects,
                onNavigateToPlans = onNavigateToPlans,
                onNavigateToSkills = onNavigateToSkills,
                onNavigateToResourceCollections = onNavigateToResourceCollections,
                showTokenUsageCard = showTokenUsageCard,
                onToggleTokenUsageCard = onToggleTokenUsageCard,
                onOpenSystemDiagnostics = onOpenSystemDiagnostics,
                telemetry = appContext.telemetry,
                labelsBySessionId = sessionsViewModel.labelsBySessionId,
                onNewAgentTask = onNewAgentTask,
                onOpenAgentConversation = onOpenAgentConversation,
                onOpenPlan = { plan ->
                    plansViewModel.selectPlan(plan)
                    onNavigateToPlanDetail()
                },
                onOpenPlanRun = { plan, execution ->
                    plansViewModel.openExecution(plan, execution)
                    onNavigateToPlanDetail()
                },
                modifier = Modifier.fillMaxSize(),
            )

            View.CHAT, View.NEW_CHAT -> {
                val configInfo = appContext.getConfigInfo()
                chatView(
                    state = chatViewModel.state,
                    actions = chatViewModel,
                    provider = configInfo.provider.name,
                    model = configInfo.model,
                    onJumpToMessage = { messageId, timestamp ->
                        chatViewModel.jumpToMessage(messageId, timestamp)
                    },
                    onStateChange = onChatStateChange,
                    sessionId = activeSessionId,
                    onRenameSession = { sessionId ->
                        sessionsViewModel.showRenameDialog(sessionId)
                    },
                    onExportSession = { sessionId ->
                        sessionsViewModel.exportSession(sessionId)
                    },
                    onDeleteSession = { sessionId ->
                        sessionsViewModel.deleteSessionWithCleanup(sessionId)
                    },
                    onStarSession = { sessionId, isStarred ->
                        sessionsViewModel.updateSessionStarred(sessionId, isStarred)
                    },
                    onNavigateToProject = { projectId ->
                        onSelectProject(projectId)
                    },
                    onNavigateToMcpSettings = onNavigateToMcpSettings,
                    onNavigateToResourceCollections = onNavigateToResourceCollections,
                    onNavigateToPlans = onNavigateToPlans,
                    onNavigateToAgents = onNavigateToSkills,
                    onNavigateToDiscover = onNavigateToDiscover,
                    onMoveSessionToNewProject = { _ -> onNewProject() },
                    userAvatarPath = userAvatarPath,
                    projectSidePanelSlot = { proj, ragStatus, ragPct, indexedPaths, expanded, onExpandedChange, onAddToChat ->
                        communityProjectSidePanel(
                            project = proj,
                            ragIndexingStatus = ragStatus,
                            ragIndexingPercentage = ragPct,
                            indexedPaths = indexedPaths,
                            isExpanded = expanded,
                            onExpandedChange = onExpandedChange,
                            onAddToChat = onAddToChat,
                            modifier = Modifier.fillMaxHeight(),
                        )
                    },
                )
            }

            View.SESSIONS -> sessionsView(
                viewModel = sessionsViewModel,
                onResumeSession = onResumeSession,
                onNewChat = onNavigateToChat,
                modifier = Modifier.fillMaxSize(),
            )

            View.PROJECTS -> projectsView(
                viewModel = projectsViewModel,
                onSelectProject = onSelectProject,
                onEditProject = onEditProject,
                onNewProject = onNewProject,
                onNavigateToAiProviderSettings = onNavigateToAiProviderSettings,
                modifier = Modifier.fillMaxSize(),
            )

            View.PROJECT_DETAIL -> {
                if (selectedProjectId != null) {
                    val project = projectsViewModel.projects.find { it.id == selectedProjectId }
                    if (project != null) {
                        projectView(
                            project = project,
                            onBack = onNavigateToProjects,
                            onStartChat = { projId, mode, message, attachments, enabledServerIds, directiveId, useWebSearch ->
                                sessionManager.createProjectSessionAndSendMessage(
                                    project = project,
                                    projectId = projId,
                                    mode = mode,
                                    message = message,
                                    attachments = attachments,
                                    enabledServerIds = enabledServerIds,
                                    directiveId = directiveId,
                                    useWebSearch = useWebSearch,
                                    onComplete = { onNavigateToChat() },
                                )
                            },
                            onResumeSession = onResumeSession,
                            onDeleteSession = deleteSessionCommand::execute,
                            onRenameSession = { sessionId, _ ->
                                sessionsViewModel.showRenameDialog(sessionId)
                            },
                            onExportSession = { sessionId ->
                                sessionsViewModel.exportSession(sessionId)
                            },
                            onEditProject = onEditProject,
                            onDeleteProject = { projectId ->
                                projectsViewModel.deleteProject(projectId)
                                onNavigateToSessions()
                            },
                            onNavigateToMcpSettings = onNavigateToMcpSettings,
                            onNavigateToAiProviderSettings = onNavigateToAiProviderSettings,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource("project.not.found"),
                                style = AppTextStyles.body,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource("project.not.selected"),
                            style = AppTextStyles.bodySecondary,
                        )
                    }
                }
            }

            View.SETTINGS -> {
            }

            View.PLANS -> plansGalleryView(
                viewModel = plansViewModel,
                onSelectPlan = { plan ->
                    plansViewModel.selectPlan(plan)
                    onNavigateToPlanDetail()
                },
                onNewPlan = {
                    plansViewModel.startNewPlan()
                    onNavigateToPlanEditor()
                },
                onEditPlan = { planId ->
                    plansViewModel.startEditPlan(planId)
                    onNavigateToPlanEditor()
                },
                onDuplicatePlan = { planId ->
                    plansViewModel.startDuplicatePlan(planId)
                    onNavigateToPlanEditor()
                },
                modifier = Modifier.fillMaxSize(),
            )

            View.PLAN_DETAIL -> planDetailView(
                viewModel = plansViewModel,
                onBack = onNavigateToPlans,
                onEditPlan = {
                    plansViewModel.selectedPlan?.let { plan ->
                        plansViewModel.startEditPlan(plan.id)
                        onNavigateToPlanEditor()
                    }
                },
                onDuplicatePlan = {
                    plansViewModel.selectedPlan?.let { plan ->
                        plansViewModel.startDuplicatePlan(plan.id)
                        onNavigateToPlanEditor()
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            View.PLAN_EDITOR -> planEditorView(
                viewModel = plansViewModel,
                onBack = onNavigateToPlans,
                modifier = Modifier.fillMaxSize(),
            )

            View.AGENTS -> agentsView(
                onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                onOpenTerminal = onOpenTerminal,
                onRunInTerminal = onRunInTerminal,
                externalNewConversationRequestKey = externalNewConversationRequestKey,
                consumeExternalNewConversationRequest = consumeExternalNewConversationRequest,
                externalCommandRequest = externalAgentCommandRequest,
                consumeExternalCommandRequest = consumeExternalAgentCommandRequest,
                quickRunPanelState = quickRunPanelState,
                onShowQuickRuns = onShowQuickRuns,
                onEditorFindAvailabilityChange = onAgentEditorFindAvailabilityChange,
                externalOpenRequest = externalAgentOpenRequest,
                consumeExternalOpenRequest = consumeExternalAgentOpenRequest,
            )

            View.BOOKMARKS -> {
                val vm = bookmarksViewModel
                if (vm != null) {
                    LaunchedEffect(Unit) { vm.load() }
                    bookmarksView(
                        viewModel = vm,
                        onNavigateToSession = { sessionId ->
                            onResumeSession(sessionId)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            View.RESOURCE_COLLECTIONS -> {
                if (resourceCollectionsViewModel != null) {
                    resourceCollectionsView(
                        viewModel = resourceCollectionsViewModel,
                        onSelectCollection = onSelectCollection,
                        onNavigateToAiProviderSettings = onNavigateToAiProviderSettings,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Resource Collections ViewModel not initialized",
                            style = AppTextStyles.body,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            View.RESOURCE_COLLECTION_DETAIL -> {
                if (selectedCollectionId != null) {
                    resourceCollectionView(
                        collectionId = selectedCollectionId,
                        onBack = onNavigateBackFromCollection,
                        onNavigateToAiProviderSettings = onNavigateToAiProviderSettings,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource("resourcecollections.error.not.found"),
                            style = AppTextStyles.body,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
