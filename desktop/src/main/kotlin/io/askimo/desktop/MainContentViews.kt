/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.askimo.desktop.project.ProjectsViewModel
import io.askimo.desktop.project.projectView
import io.askimo.desktop.resourcecollection.ResourceCollectionsViewModel
import io.askimo.desktop.resourcecollection.resourceCollectionView
import io.askimo.desktop.resourcecollection.resourceCollectionsView
import io.askimo.ui.bookmarks.BookmarksViewModel
import io.askimo.ui.bookmarks.bookmarksView
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.session.SessionManager
import io.askimo.ui.session.SessionsViewModel
import io.askimo.ui.session.command.DeleteSessionFromProjectCommand

/** A full-size centered message shown when a view has nothing to display. */
@Composable
internal fun centeredMessage(text: String, isError: Boolean = false) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        if (isError) {
            Text(
                text = text,
                style = AppTextStyles.body,
                color = MaterialTheme.colorScheme.error,
            )
        } else {
            Text(
                text = text,
                style = AppTextStyles.bodySecondary,
            )
        }
    }
}

@Composable
internal fun projectDetailContent(
    selectedProjectId: String?,
    projectsViewModel: ProjectsViewModel,
    sessionsViewModel: SessionsViewModel,
    sessionManager: SessionManager,
    deleteSessionCommand: DeleteSessionFromProjectCommand,
    onResumeSession: (String) -> Unit,
    onNavigateToChat: () -> Unit,
    onNavigateToSessions: () -> Unit,
    onNavigateToProjects: () -> Unit,
    onEditProject: (String) -> Unit,
    onNavigateToMcpSettings: () -> Unit,
    onNavigateToAiProviderSettings: () -> Unit,
) {
    if (selectedProjectId == null) {
        centeredMessage(stringResource("project.not.selected"))
        return
    }
    val project = projectsViewModel.projects.find { it.id == selectedProjectId }
    if (project == null) {
        centeredMessage(stringResource("project.not.found"), isError = true)
        return
    }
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
            sessionsViewModel.rename.showRenameDialog(sessionId)
        },
        onExportSession = { sessionId ->
            sessionsViewModel.export.exportSession(sessionId)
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
}

/** Shows nothing when no view model is available, matching the original BOOKMARKS branch. */
@Composable
internal fun bookmarksContent(bookmarksViewModel: BookmarksViewModel?, onResumeSession: (String) -> Unit) {
    val vm = bookmarksViewModel ?: return
    LaunchedEffect(Unit) { vm.load() }
    bookmarksView(
        viewModel = vm,
        onNavigateToSession = { sessionId ->
            onResumeSession(sessionId)
        },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
internal fun resourceCollectionsContent(
    resourceCollectionsViewModel: ResourceCollectionsViewModel?,
    onSelectCollection: (String) -> Unit,
    onNavigateToAiProviderSettings: () -> Unit,
) {
    if (resourceCollectionsViewModel == null) {
        centeredMessage("Resource Collections ViewModel not initialized", isError = true)
        return
    }
    resourceCollectionsView(
        viewModel = resourceCollectionsViewModel,
        onSelectCollection = onSelectCollection,
        onNavigateToAiProviderSettings = onNavigateToAiProviderSettings,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
internal fun resourceCollectionDetailContent(
    selectedCollectionId: String?,
    onNavigateBackFromCollection: () -> Unit,
    onNavigateToAiProviderSettings: () -> Unit,
) {
    if (selectedCollectionId == null) {
        centeredMessage(stringResource("resourcecollections.error.not.found"), isError = true)
        return
    }
    resourceCollectionView(
        collectionId = selectedCollectionId,
        onBack = onNavigateBackFromCollection,
        onNavigateToAiProviderSettings = onNavigateToAiProviderSettings,
        modifier = Modifier.fillMaxSize(),
    )
}
