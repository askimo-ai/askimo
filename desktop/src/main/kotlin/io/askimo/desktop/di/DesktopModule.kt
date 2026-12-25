/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.di
import io.askimo.core.agent.service.WorkspaceService
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.chat.service.ChatSessionExporterService
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.chat.service.CompositeSuggestionService
import io.askimo.core.chat.service.HistoryBackedSuggestionService
import io.askimo.core.chat.service.PersistedPhraseSuggestionService
import io.askimo.core.chat.service.PhraseHabitRefreshService
import io.askimo.core.chat.service.ProjectService
import io.askimo.core.chat.service.ResourceCollectionService
import io.askimo.core.chat.service.SuggestionService
import io.askimo.core.context.AppContext
import io.askimo.core.db.DatabaseManager
import io.askimo.core.mcp.McpClientFactory
import io.askimo.core.mcp.McpInstanceService
import io.askimo.core.plan.PlanService
import io.askimo.core.plan.repository.PlanDefRepository
import io.askimo.core.providers.ProviderInstanceService
import io.askimo.core.telemetry.TelemetryCollector
import io.askimo.core.tools.ToolProviderImpl
import io.askimo.desktop.project.ProjectViewModel
import io.askimo.desktop.project.ProjectsViewModel
import io.askimo.desktop.resourcecollection.ResourceCollectionDetailViewModel
import io.askimo.desktop.resourcecollection.ResourceCollectionsViewModel
import io.askimo.desktop.settings.AIProviderViewModel
import io.askimo.ui.chat.ProjectIndexStateManager
import io.askimo.ui.common.monitoring.SystemResourceMonitor
import io.askimo.ui.discover.DiscoverViewModel
import io.askimo.ui.plan.PlansViewModel
import io.askimo.ui.service.AvatarService
import io.askimo.ui.service.UpdateService
import io.askimo.ui.session.SessionManager
import io.askimo.ui.session.SessionsViewModel
import io.askimo.ui.session.command.DeleteSessionFromProjectCommand
import io.askimo.ui.shell.UpdateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.dsl.module

/**
 * Koin module for desktop application dependencies.
 */
val desktopModule = module {

    single<AppContext> { AppContext.getInstance() }

    single { ProviderInstanceService(get()) }

    single { DatabaseManager.getInstance() }

    single { get<DatabaseManager>().getChatSessionRepository() }
    single { get<DatabaseManager>().getChatMessageRepository() }
    single { get<DatabaseManager>().getChatDirectiveRepository() }
    single { get<DatabaseManager>().getProjectRepository() }
    single { get<DatabaseManager>().getResourceCollectionRepository() }
    single { get<DatabaseManager>().getUserProfileRepository() }
    single { get<DatabaseManager>().getPlanExecutionRepository() }
    single { get<DatabaseManager>().getLlmUsageRepository() }
    single { get<DatabaseManager>().getWorkspaceRepository() }

    single { TelemetryCollector(usageRepository = get()) }

    single { ProjectService(projectRepository = get()) }

    single { WorkspaceService(workspaceRepository = get()) }

    // Plan repositories & service
    single { PlanDefRepository() }
    single {
        PlanService(
            planDefRepository = get(),
            planExecutionRepository = get(),
            appContext = get(),
        )
    }

    single {
        ChatSessionService(
            sessionRepository = get(),
            messageRepository = get(),
            appContext = get(),
        )
    }
    single {
        ChatSessionExporterService(
            sessionRepository = get(),
            messageRepository = get(),
        )
    }
    single { ChatDirectiveService(repository = get(), userProfileRepository = get(), projectRepository = get()) }

    single { ResourceCollectionService(ragIndexer = get()) }

    single { get<DatabaseManager>().getUserPhraseSuggestionRepository() }

    single { HistoryBackedSuggestionService(messageRepository = get()) }

    single {
        PersistedPhraseSuggestionService(
            phraseRepository = get(),
            profileIdProvider = { runCatching { get<DatabaseManager>().getUserProfileRepository().getProfile().id }.getOrNull() },
        )
    }

    single<SuggestionService> {
        CompositeSuggestionService(
            get<HistoryBackedSuggestionService>(),
            get<PersistedPhraseSuggestionService>(),
        )
    }

    single {
        PhraseHabitRefreshService(
            messageRepository = get(),
            phraseRepository = get(),
            suggestionCache = get(),
            appContext = get(),
        )
    }

    single { McpClientFactory() }
    single { McpInstanceService(mcpClientFactory = get()) }

    single { ToolProviderImpl(mcpInstanceService = get()) }

    single { SystemResourceMonitor() }

    single { ProjectIndexStateManager() }

    single {
        SessionManager(
            chatSessionService = get(),
            scope = CoroutineScope(Dispatchers.Default + SupervisorJob()),
            mcpInstanceService = get(),
            chatDirectiveService = get(),
        )
    }

    factory { (scope: CoroutineScope, sessionManager: SessionManager, onCreateNewSession: () -> String, onRenameComplete: () -> Unit) ->
        SessionsViewModel(
            scope = scope,
            sessionService = get(),
            sessionManager = sessionManager,
            onCreateNewSession = onCreateNewSession,
            onRenameComplete = onRenameComplete,
        )
    }

    factory { (scope: CoroutineScope) ->
        ProjectsViewModel(scope = scope)
    }

    factory { (scope: CoroutineScope) ->
        PlansViewModel(scope = scope, planService = get())
    }

    factory { (scope: CoroutineScope) ->
        val mcpInstanceService: McpInstanceService = get()
        DiscoverViewModel(
            scope = scope,
            chatSessionRepository = get(),
            projectRepository = get(),
            planDefRepository = get(),
            countMcpInstances = { mcpInstanceService.getInstances().size },
        )
    }

    factory { (scope: CoroutineScope, projectId: String) ->
        ProjectViewModel(scope = scope, projectId = projectId, ragIndexer = getOrNull())
    }

    factory { (scope: CoroutineScope) ->
        AIProviderViewModel(scope = scope, appContext = get<AppContext>(), providerInstanceService = get<ProviderInstanceService>())
    }

    factory { (scope: CoroutineScope) ->
        ResourceCollectionsViewModel(scope = scope, resourceCollectionService = get())
    }

    factory { (scope: CoroutineScope, collectionId: String) ->
        ResourceCollectionDetailViewModel(scope = scope, collectionId = collectionId, resourceCollectionService = get())
    }

    // Commands
    factory { (scope: CoroutineScope) ->
        DeleteSessionFromProjectCommand(
            chatSessionRepository = get(),
            scope = scope,
        )
    }

    single { UpdateService() }
    single { AvatarService() }
    factory { (scope: CoroutineScope) ->
        UpdateViewModel(
            scope = scope,
            updateService = get(),
        )
    }
}

/**
 * All modules for the desktop application.
 */
val allDesktopModules = listOf(
    desktopRagModule,
    desktopModule,
)
