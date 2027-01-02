/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.service.ChatSessionService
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
import io.askimo.desktop.project.projectsView
import io.askimo.desktop.resourcecollection.ResourceCollectionsViewModel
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
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.debug.state.DebugPanelState
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.agent.model.AgentOpenRequest
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.agent.model.AgentShellCommandRequest
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.view.AgentPanelLayout
import io.askimo.ui.agent.view.agentCloneRepositoryDialog
import io.askimo.ui.agent.view.agentsView
import io.askimo.ui.agent.view.rememberAgentPanelLayout
import io.askimo.ui.bookmarks.BookmarksViewModel
import io.askimo.ui.chat.ChatViewModel
import io.askimo.ui.chat.chatView
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.dialog.errorDialog
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.installDevThemeToggleShortcut
import io.askimo.ui.common.preferences.AccountPreferences
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.BackgroundImage
import io.askimo.ui.common.theme.LocalBackgroundActive
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.appBackground
import io.askimo.ui.common.theme.applyAccentToColorScheme
import io.askimo.ui.common.theme.generateAppColorScheme
import io.askimo.ui.common.theme.parseAccentColor
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.ui.util.CustomUriHandler
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAgentWindowLauncher
import io.askimo.ui.common.workspace.ActiveWorkspace
import io.askimo.ui.discover.DiscoverViewModel
import io.askimo.ui.discover.discoverView
import io.askimo.ui.onboarding.onboardingWizardDialog
import io.askimo.ui.plan.PlansViewModel
import io.askimo.ui.plan.planDetailView
import io.askimo.ui.plan.plansGalleryView
import io.askimo.ui.session.SessionManager
import io.askimo.ui.session.SessionsViewModel
import io.askimo.ui.session.command.DeleteSessionFromProjectCommand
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
import io.askimo.ui.shell.menu.AgentMenuActions
import io.askimo.ui.shell.menu.quickRunMenuActions
import io.askimo.ui.shell.navigationSidebarWidth
import io.askimo.ui.shell.notification.toastHost
import io.askimo.ui.shell.quickSwitcherDialog
import io.askimo.ui.shell.rememberAppShellNavigationState
import io.askimo.ui.shell.rememberPersistedWindowState
import io.askimo.ui.shell.rememberThemeState
import io.askimo.ui.shell.sharePromptDialog
import io.askimo.ui.shell.splashScreen
import io.askimo.ui.shell.starPromptDialog
import io.askimo.ui.shell.state.AgentWindowController
import io.askimo.ui.shell.state.LocalAgentWindowController
import io.askimo.ui.shell.state.MainWindowCommand
import io.askimo.ui.shell.state.rememberAgentHostState
import io.askimo.ui.shell.systemResourcesDialog
import io.askimo.ui.shell.view.agentWindowDialogs
import io.askimo.ui.shell.view.askimoWindowContent
import io.askimo.ui.shell.view.bottomPanel
import io.askimo.ui.shell.view.updateCheckDialog
import io.askimo.ui.util.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext.get
import org.koin.core.context.startKoin
import org.koin.core.parameter.parametersOf
import java.awt.Toolkit
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.io.File
import java.nio.file.Path
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

private val log = currentFileLogger()

fun main(args: Array<String>) {
    AskimoHome.register(PersonalAskimoHome)
    LoggingService.initialize()
    configureUiScale()

    // Force AWT to initialize NOW so it picks up the uiScale properties we just set.
    // On Wayland/XWayland, AWT initializes lazily — if Skiko starts first it reads scale
    // from the Wayland compositor and ignores our JVM properties.
    val _ = runCatching { Toolkit.getDefaultToolkit() }

    applyRenderingPreference()

    AppContext.initialize(ExecutionMode.STATEFUL_TOOLS_MODE)

    startKoin {
        modules(allDesktopModules)
    }

    startPhraseHabitRefresh()

    installDevThemeToggleShortcut()

    application {
        val savedLocale = ThemePreferences.locale.value
        LocalizationManager.setLocale(savedLocale)

        val icon = loadAppIcon()

        // Load saved window state or use defaults (persisted automatically via rememberPersistedWindowState)
        val windowState = rememberPersistedWindowState()
        val exitScope = rememberCoroutineScope()

        val performExit: () -> Unit = { performAppExit(exitScope) { exitApplication() } }

        val agentWindowController = remember { AgentWindowController(onQuit = performExit) }
        // Asks first while agents are running in any window, then runs performExit.
        val requestQuit: () -> Unit = if (FeatureFlags.areAgentsEnabled) agentWindowController::requestQuit else performExit

        Window(
            icon = icon,
            onCloseRequest = requestQuit,
            title = "Askimo",
            state = windowState,
            undecorated = isScreenshotMode,
        ) {
            CompositionLocalProvider(
                LocalAgentWindowController provides agentWindowController.takeIf { FeatureFlags.areAgentsEnabled },
                LocalAgentWindowLauncher provides agentWindowController.takeIf { FeatureFlags.areAgentsEnabled },
            ) {
                app(frameWindowScope = this@Window, windowState = windowState, onQuit = requestQuit)
            }
        }

        if (FeatureFlags.areAgentsEnabled) {
            agentWindows(agentWindowController, icon)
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

    val agentWindowController = LocalAgentWindowController.current
    DisposableEffect(frameWindowScope, agentWindowController) {
        val window = frameWindowScope?.window
        if (window == null || agentWindowController == null) {
            onDispose {}
        } else {
            agentWindowController.registerWindow(AskimoWindowId.Main, window)
            onDispose { agentWindowController.unregisterWindow(AskimoWindowId.Main, window) }
        }
    }
    LaunchedEffect(isWindowFocused) {
        if (isWindowFocused) agentWindowController?.onWindowFocused(AskimoWindowId.Main)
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
            val _ = runCatching { rootFocusRequester.requestFocus() }
        }
    }

    var currentView by remember { mutableStateOf(View.DISCOVER) }
    val appMode = if (currentView == View.AGENTS) AppMode.AGENT else AppMode.CHAT
    var previousView by remember { mutableStateOf(View.CHAT) }
    val appShellNavigationState = rememberAppShellNavigationState()
    val agentPanelLayoutState = rememberAgentPanelLayout()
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
    // App-level so the terminal and Quick Runs keep running while the user is outside the Agent view.
    val agentHost = rememberAgentHostState(
        workspaceViewActive = currentView == View.AGENTS,
        shell = appShellNavigationState.agent,
    )
    val terminalPanelState = agentHost.terminal
    val quickRunPanelState = agentHost.quickRuns
    LaunchedEffect(agentHost, agentWindowController) {
        agentWindowController?.let { controller ->
            agentHost.activeWorkspace.workspace.collect { controller.updateWorkspace(AskimoWindowId.Main, it) }
        }
    }

    LaunchedEffect(currentView) {
        if (currentView != View.AGENTS) agentHost.clearTerminalDirectoryRequest()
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
            val isForMain = agentWindowController?.presents(AskimoWindowId.Main, event) ?: AskimoWindowId.Main.owns(event.windowId)
            if (isForMain) {
                if (!terminalPanelState.isOpen) Analytics.track(AnalyticsEvent.TERMINAL_OPENED, mapOf("source" to "run_code"))
                agentHost.runCode(code = event.code, canExecute = event.canExecute, terminalTitle = event.terminalTitle)
            }
        }
    }

    LaunchedEffect(Unit) {
        EventBus.internalEvents.filterIsInstance<OpenFileInEditorEvent>().collect { event ->
            // Agent windows open their own file links; only the main window's links may go to the OS here.
            if (AskimoWindowId.Main.owns(event.windowId) && currentView != View.AGENTS) {
                Platform.openWithDefaultApp(File(event.filePath))
            }
        }
    }

    val scope = rememberCoroutineScope()

    // Backup and restore helper functions
    fun exportBackup() {
        exportAppBackup(scope) { errorDialogState = it }
    }

    fun importBackup() {
        pickAppBackupToImport(
            scope = scope,
            onPicked = { path ->
                pendingImportBackupPath = path
                isImportBackupConfirmVisible = true
            },
            onError = { errorDialogState = it },
        )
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
            .collect {
                agentWindowController?.focusMain()
                settingsViewModel.onChangeProvider()
            }
    }

    // Fire an OS-level notification when a chat response finishes, so users who've switched
    // away from Askimo (e.g. during a long agent run) know to come back — see
    // NotificationsConfig for the opt-in settings gating this.
    LaunchedEffect(Unit) {
        EventBus.internalEvents
            .filterIsInstance<ChatCompletedEvent>()
            .collect { event ->
                chatCompletionNotificationMessage(event, AppConfig.notifications, isWindowFocused)
                    ?.let { message -> AppNotifier.notify("Askimo", message) }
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
        val shouldShowHint = shouldShowVrrHint(
            isWindows = Platform.isWindows,
            isHardwareAccelerationEnabled = { AccountPreferences.device().getHardwareAccelerationEnabled() },
            isHintDismissed = { AccountPreferences.device().isVrrHintDismissed() },
        )
        if (shouldShowHint) {
            isVrrHintDialogVisible = true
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
        appContext.setLanguageDirective(parseResponseLocale(preferredResponseAILocale))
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
    // Agent mode means the Agents view is shown, so the Agent menu items and their state come from it.
    val onAgentMenuCommand: (AgentShellCommand) -> Unit = { command ->
        if (currentView == View.AGENTS) appShellNavigationState.requestAgentCommand(command)
    }
    val latestOnAgentMenuCommand by rememberUpdatedState(onAgentMenuCommand)
    val agentMenuActions = remember(appShellNavigationState, quickRunPanelState) {
        AgentMenuActions(
            onCommand = { command -> latestOnAgentMenuCommand(command) },
            onOpenWorkspace = { path -> appShellNavigationState.requestAgentOpen(path) },
            quickRuns = quickRunPanelState?.let(::quickRunMenuActions),
        )
    }
    val agentMenuState = appShellNavigationState.agentMenuState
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
            agentHost.closeTerminal()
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

    val onNewAgentWindowMenuAction: (() -> Unit)? = agentWindowController?.let { controller -> { controller.openInNewWindow(null) } }
    fun showSettings(section: SettingsSection? = null) {
        section?.let { settingsSection = it }
        if (currentView != View.SETTINGS) previousView = currentView
        currentView = View.SETTINGS
    }

    // Main-window actions requested from an Agent window, which has already brought this window to front.
    LaunchedEffect(agentWindowController) {
        agentWindowController?.run {
            mainCommands.collect { command ->
                when (command) {
                    MainWindowCommand.SHOW_ABOUT -> onShowAboutMenuAction()
                    MainWindowCommand.SHOW_SETTINGS -> showSettings()
                    MainWindowCommand.SHOW_SKILLS_SETTINGS -> showSettings(SettingsSection.SKILLS)
                    MainWindowCommand.SHOW_PROVIDER_SETTINGS -> showSettings(SettingsSection.AI_PROVIDER)
                    MainWindowCommand.ADD_PROVIDER -> settingsViewModel.openAddProviderWizard()
                    MainWindowCommand.SHOW_UPDATE_DETAILS -> updateViewModel.showUpdateDialogForExistingRelease()
                    MainWindowCommand.CHECK_FOR_UPDATES -> onCheckForUpdatesMenuAction()
                    MainWindowCommand.NEW_PROJECT -> onNewProjectMenuAction()
                    MainWindowCommand.SEARCH_IN_SESSIONS -> onSearchInSessionsMenuAction()
                    MainWindowCommand.NAVIGATE_TO_DISCOVER -> onNavigateToDiscoverMenuAction()
                    MainWindowCommand.NAVIGATE_TO_BOOKMARKS -> onNavigateToBookmarksMenuAction()
                    MainWindowCommand.INVALIDATE_CACHES -> onInvalidateCachesMenuAction()
                    MainWindowCommand.EXPORT_BACKUP -> onExportBackupMenuAction()
                    MainWindowCommand.IMPORT_BACKUP -> onImportBackupMenuAction()
                    MainWindowCommand.SHOW_GETTING_STARTED -> onShowGettingStartedMenuAction()
                    MainWindowCommand.CLEAR_PREFERENCES -> onClearPreferencesMenuAction()
                    MainWindowCommand.SHOW_SYSTEM_DIAGNOSTICS -> onShowSystemDiagnosticsMenuAction()
                    MainWindowCommand.SUPPORT_ASKIMO -> onSupportAskimoMenuAction()
                    MainWindowCommand.SHARE_FEEDBACK -> onShareFeedbackMenuAction()
                    MainWindowCommand.SHOW_KEYBOARD_SHORTCUTS -> onShowKeyboardShortcutsMenuAction()
                }
            }
        }
    }

    LaunchedEffect(isEffectiveSidebarExpanded) {
        NativeMenuBar.updateSidebarMenuLabel(isEffectiveSidebarExpanded)
    }

    LaunchedEffect(agentMenuState) {
        NativeMenuBar.updateAgentMenu(agentMenuState)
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
                agent = agentMenuActions.takeIf { appMode == AppMode.AGENT },
                onNewAgentWindow = onNewAgentWindowMenuAction,
                onQuitRequest = onQuit,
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

    val shortcutActions = AppShortcutActions(
        onNewChat = onNewChatMenuAction,
        onCreateProject = onNewProjectMenuAction,
        onSearchInChat = { enableChatSearch(isChatView = currentView == View.CHAT, chatViewModel = chatViewModel) },
        onGlobalSearch = onSearchInSessionsMenuAction,
        onAgentCommand = onAgentMenuCommand,
        onQuickOpenSession = { isQuickSwitcherDialogVisible = true },
        onToggleChatHistory = { isSessionsExpanded = !isSessionsExpanded },
        onOpenSettings = onShowSettingsMenuAction,
        onStopAiResponse = { stopChatResponse(chatViewModel) },
        onQuit = onQuit,
        onToggleFullScreen = onToggleFullScreenMenuAction,
        onNavigateToSessions = { currentView = View.SESSIONS },
        onNavigateToChat = { currentView = View.CHAT },
        onNavigateToAgents = {
            appShellNavigationState.collapseAgentSidebar()
            currentView = View.AGENTS
        },
        onNavigateToProjects = {
            currentView = View.PROJECTS
            Analytics.track(AnalyticsEvent.RAG_PANEL_OPENED)
        },
        onShowKeyboardShortcuts = onShowKeyboardShortcutsMenuAction,
    )

    askimoWindowContent(
        windowId = AskimoWindowId.Main,
        locale = locale,
        colorScheme = colorScheme,
        fontSettings = fontSettings,
        layoutDensity = layoutDensity,
        uriHandler = CustomUriHandler(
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
                            agent = agentMenuActions.takeIf { appMode == AppMode.AGENT },
                            agentMenuState = agentMenuState,
                            onNewAgentWindow = onNewAgentWindowMenuAction,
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
                                handleAppShortcut(
                                    shortcut = KeyMapManager.handleKeyEvent(keyEvent, appMode),
                                    actions = shortcutActions,
                                    areAgentsEnabled = FeatureFlags.areAgentsEnabled,
                                )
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
                                                    sessionsViewModel.rename.showRenameDialog(sessionId)
                                                },
                                                onExportSession = { sessionId ->
                                                    sessionsViewModel.export.exportSession(sessionId)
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
                                            sidebarResizeDivider(
                                                shellWidthPx = { shellWidthPx },
                                                widthFraction = { sidebarWidthFraction },
                                                onWidthFractionChange = { fraction ->
                                                    sidebarWidthFraction = fraction
                                                    ThemePreferences.setMainSidebarWidthFraction(fraction)
                                                },
                                            )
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
                                                onAgentMenuStateChange = appShellNavigationState::updateAgentMenuState,
                                                onOpenTerminal = { directory ->
                                                    if (!terminalPanelState.isOpen) {
                                                        Analytics.track(AnalyticsEvent.TERMINAL_OPENED, mapOf("source" to "workspace"))
                                                    }
                                                    agentHost.openTerminal(directory)
                                                },
                                                onRunInTerminal = { directory, command, title ->
                                                    if (!terminalPanelState.isOpen) {
                                                        Analytics.track(AnalyticsEvent.TERMINAL_OPENED, mapOf("source" to "git_blame"))
                                                    }
                                                    agentHost.runInTerminal(directory, command, title)
                                                },
                                                agentWorkspace = agentHost.activeWorkspace,
                                                agentPanelLayoutState = agentPanelLayoutState,
                                                quickRunPanelState = quickRunPanelState,
                                                breakpointStore = agentHost.breakpoints,
                                                debugPanelState = agentHost.debug,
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
                            onClose = agentHost::closeTerminal,
                            pendingCommand = agentHost.pendingTerminalCommand,
                            onPendingCommandConsumed = agentHost::consumePendingTerminalCommand,
                            openDirectoryRequest = agentHost.terminalDirectoryRequest.takeIf { currentView == View.AGENTS },
                            // Quick Runs belong to the Agent workspace, whose header hosts their dialog.
                            quickRunPanelState = quickRunPanelState?.takeIf { currentView == View.AGENTS },
                            debugPanelState = agentHost.debug,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    // Footer - Always visible at bottom
                    footerBar(
                        mode = appMode,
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

            invalidateCacheDialogs(
                isConfirmVisible = isInvalidateCacheDialogVisible,
                isDoneVisible = isCacheDeletedDialogVisible,
                onConfirmVisibleChange = { isInvalidateCacheDialogVisible = it },
                onDoneVisibleChange = { isCacheDeletedDialogVisible = it },
                onInvalidate = { EventBus.post(InvalidateCacheEvent()) },
            )

            clearPreferencesDialogs(
                isConfirmVisible = isClearPreferencesDialogVisible,
                isDoneVisible = isPreferencesClearedDialogVisible,
                onConfirmVisibleChange = { isClearPreferencesDialogVisible = it },
                onDoneVisibleChange = { isPreferencesClearedDialogVisible = it },
                onClear = { ApplicationPreferences.clearAll() },
            )

            importBackupConfirmDialog(
                isVisible = isImportBackupConfirmVisible,
                onConfirm = {
                    isImportBackupConfirmVisible = false
                    pendingImportBackupPath?.let { path ->
                        scope.launch {
                            importAppBackup(
                                path = path,
                                onResult = { errorDialogState = it },
                                onFinished = { pendingImportBackupPath = null },
                            )
                        }
                    }
                },
                onCancel = {
                    isImportBackupConfirmVisible = false
                    pendingImportBackupPath = null
                },
            )

            providerSetupDialog(
                isVisible = isProviderSetupDialogVisible,
                localAiFailureMessage = localAiCapabilityFailureMessage,
                onDismiss = {
                    isProviderSetupDialogVisible = false
                    localAiCapabilityFailureMessage = null
                },
                onUseCloudProvider = {
                    isProviderSetupDialogVisible = false
                    settingsViewModel.onChangeProvider()
                },
                onUseLocalAi = {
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
            )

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
                        exportTelemetry(scope, appContext.telemetry) { errorDialogState = it }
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

            sessionDialogs(
                sessionsViewModel = sessionsViewModel,
                onSessionRenamed = { chatViewModel?.refreshSessionTitle() },
            )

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
                        openAskimoRepository()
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
                        val effectiveSentiment = effectiveFeedbackSentiment(feedbackSentiment, comment)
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
            vrrHintDialog(
                isVisible = isVrrHintDialogVisible,
                onDisableHardwareAcceleration = {
                    AccountPreferences.device().setHardwareAccelerationEnabled(false)
                    AccountPreferences.device().dismissVrrHint()
                    isVrrHintDialogVisible = false
                    errorDialogState = ErrorDialogState(
                        isVisible = true,
                        title = LocalizationManager.getString("settings.hardware.acceleration.restart.title"),
                        message = LocalizationManager.getString("settings.hardware.acceleration.restart.message"),
                    )
                },
                onKeep = {
                    AccountPreferences.device().dismissVrrHint()
                    isVrrHintDialogVisible = false
                },
            )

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

            agentWindowController?.let { agentWindowDialogs(it, AskimoWindowId.Main) }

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
                            jumpToMessageWhenLoaded(sessionManager, sessionId, messageId)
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
        }
    } // askimoWindowContent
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
    onAgentMenuStateChange: (AgentMenuState) -> Unit = {},
    onOpenTerminal: (File) -> Unit = {},
    onRunInTerminal: (directory: File, command: String, title: String) -> Unit = { _, _, _ -> },
    agentWorkspace: ActiveWorkspace,
    quickRunPanelState: QuickRunPanelState? = null,
    breakpointStore: BreakpointStore? = null,
    debugPanelState: DebugPanelState? = null,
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
    agentPanelLayoutState: AgentPanelLayout,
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
                cloneRepositoryDialog = { workspacePath, onCloned, onDismiss ->
                    agentCloneRepositoryDialog(workspacePath, onCloned, onDismiss)
                },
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
                        sessionsViewModel.rename.showRenameDialog(sessionId)
                    },
                    onExportSession = { sessionId ->
                        sessionsViewModel.export.exportSession(sessionId)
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

            View.PROJECT_DETAIL -> projectDetailContent(
                selectedProjectId = selectedProjectId,
                projectsViewModel = projectsViewModel,
                sessionsViewModel = sessionsViewModel,
                sessionManager = sessionManager,
                deleteSessionCommand = deleteSessionCommand,
                onResumeSession = onResumeSession,
                onNavigateToChat = onNavigateToChat,
                onNavigateToSessions = onNavigateToSessions,
                onNavigateToProjects = onNavigateToProjects,
                onEditProject = onEditProject,
                onNavigateToMcpSettings = onNavigateToMcpSettings,
                onNavigateToAiProviderSettings = onNavigateToAiProviderSettings,
            )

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
                activeWorkspace = agentWorkspace,
                onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                onOpenTerminal = onOpenTerminal,
                onRunInTerminal = onRunInTerminal,
                externalNewConversationRequestKey = externalNewConversationRequestKey,
                consumeExternalNewConversationRequest = consumeExternalNewConversationRequest,
                externalCommandRequest = externalAgentCommandRequest,
                consumeExternalCommandRequest = consumeExternalAgentCommandRequest,
                quickRunPanelState = quickRunPanelState,
                breakpointStore = breakpointStore,
                debugPanelState = debugPanelState,
                onShowQuickRuns = onShowQuickRuns,
                onMenuStateChange = onAgentMenuStateChange,
                externalOpenRequest = externalAgentOpenRequest,
                consumeExternalOpenRequest = consumeExternalAgentOpenRequest,
                panelLayoutState = agentPanelLayoutState,
            )

            View.BOOKMARKS -> bookmarksContent(bookmarksViewModel, onResumeSession)

            View.RESOURCE_COLLECTIONS -> resourceCollectionsContent(
                resourceCollectionsViewModel = resourceCollectionsViewModel,
                onSelectCollection = onSelectCollection,
                onNavigateToAiProviderSettings = onNavigateToAiProviderSettings,
            )

            View.RESOURCE_COLLECTION_DETAIL -> resourceCollectionDetailContent(
                selectedCollectionId = selectedCollectionId,
                onNavigateBackFromCollection = onNavigateBackFromCollection,
                onNavigateToAiProviderSettings = onNavigateToAiProviderSettings,
            )
        }
    }
}
