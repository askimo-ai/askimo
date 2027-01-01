/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Project
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.SessionsRefreshEvent
import io.askimo.core.util.TimeUtil
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.clickableCard
import io.askimo.ui.session.SessionActionMenu.projectViewMenu
import io.askimo.ui.session.sessionTooltip

/** The project's chats: a title and one card per chat, or a note that there are none yet. */
@Composable
internal fun projectSessionsSection(
    project: Project,
    sessions: List<ChatSession>,
    allProjects: List<Project>,
    viewModel: ProjectViewModel,
    onResumeSession: (String) -> Unit,
    onDeleteSession: (sessionId: String, projectId: String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onExportSession: (String) -> Unit,
) {
    if (sessions.isEmpty()) {
        Text(
            text = stringResource("project.no.chats"),
            style = AppTextStyles.bodySecondary,
            modifier = Modifier.padding(vertical = Spacing.large),
        )
    } else {
        Text(
            text = stringResource("project.recent.chats"),
            style = AppTextStyles.sectionTitle,
            modifier = Modifier.padding(bottom = Spacing.medium),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            sessions.forEach { session ->
                sessionCard(
                    session = session,
                    onClick = { onResumeSession(session.id) },
                    onDeleteSession = { sessionId -> onDeleteSession(sessionId, project.id) },
                    onRenameSession = onRenameSession,
                    onExportSession = onExportSession,
                    currentProject = project,
                    allProjects = allProjects,
                    viewModel = viewModel,
                )
            }
        }
    }
}

@Composable
private fun sessionCard(
    session: ChatSession,
    onClick: () -> Unit,
    onDeleteSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onExportSession: (String) -> Unit,
    currentProject: Project,
    allProjects: List<Project>,
    viewModel: ProjectViewModel,
) {
    var isMenuVisible by remember { mutableStateOf(false) }
    var isNewProjectDialogVisible by remember { mutableStateOf(false) }
    var sessionIdToMove by remember { mutableStateOf<String?>(null) }
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .hoverable(interactionSource)
            .clickableCard(cornerRadius = 8.dp, onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            width = 1.dp,
            color = AppColors.codeBlockBorderColor(),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.medium),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Chat,
                contentDescription = null,
                tint = AppTextStyles.secondaryContent,
            )

            Column(
                modifier = Modifier.weight(1f).padding(horizontal = Spacing.medium),
            ) {
                sessionTooltip(session = session) {
                    Text(
                        text = session.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = TimeUtil.formatDisplay(session.updatedAt),
                    style = AppTextStyles.caption,
                )
            }

            if (isHovered || isMenuVisible) {
                Box {
                    IconButton(
                        onClick = { isMenuVisible = true },
                        modifier = Modifier
                            .size(24.dp)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "More options",
                            tint = AppTextStyles.secondaryContent,
                            modifier = Modifier.size(18.dp),
                        )
                    }

                    dropdownMenu(
                        expanded = isMenuVisible,
                        onDismissRequest = { isMenuVisible = false },
                    ) {
                        projectViewMenu(
                            currentProjectId = currentProject.id,
                            currentProjectName = currentProject.name,
                            availableProjects = allProjects,
                            onExport = { onExportSession(session.id) },
                            onRename = { onRenameSession(session.id, session.title) },
                            onDelete = { onDeleteSession(session.id) },
                            onMoveToNewProject = {
                                sessionIdToMove = session.id
                                isNewProjectDialogVisible = true
                            },
                            onMoveToExistingProject = { selectedProject ->
                                viewModel.moveSessionToProject(session.id, selectedProject.id)
                            },
                            onRemoveFromProject = {
                                viewModel.removeSessionFromProject(session.id)
                                // Refresh global sessions list (session now appears in "All Sessions")
                                EventBus.post(
                                    SessionsRefreshEvent(
                                        reason = "Session ${session.id} removed from project",
                                    ),
                                )
                            },
                            onDismiss = { isMenuVisible = false },
                        )
                    }
                } // end Box
            } // end if (isHovered || showMenu)
        }
    }

    // New Project Dialog
    if (isNewProjectDialogVisible && sessionIdToMove != null) {
        val projectRepository = remember { DatabaseManager.getInstance().getProjectRepository() }
        newProjectDialog(
            onDismiss = {
                isNewProjectDialogVisible = false
                sessionIdToMove = null
            },
            onCreateProject = { name, description ->
                // Project is already created in the dialog with all knowledge sources
                val createdProject = projectRepository.findProjectByName(name)

                val sessionId = sessionIdToMove
                if (createdProject != null && sessionId != null) {
                    viewModel.moveSessionToProject(sessionId, createdProject.id)
                }

                isNewProjectDialogVisible = false
                sessionIdToMove = null
            },
        )
    }
}
