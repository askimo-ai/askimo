/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Workspaces
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.user.domain.UserProfile
import io.askimo.desktop.View
import io.askimo.desktop.project.ProjectsViewModel
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalFontScale
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.AboveAnchorPopupPositionProvider
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.session.SessionsViewModel
import io.askimo.ui.shell.SidebarNavItem
import io.askimo.ui.shell.rememberAvatarImage
import io.askimo.ui.shell.sidebarUserAvatar
import io.askimo.ui.shell.navigationSidebar as sharedNavigationSidebar

@Composable
fun navigationSidebar(
    isExpanded: Boolean,
    width: Dp,
    widthAnimationKey: Any? = null,
    currentView: View,
    isSessionsExpanded: Boolean,
    projectsViewModel: ProjectsViewModel,
    sessionsViewModel: SessionsViewModel,
    currentSessionId: String?,
    currentProjectId: String?,
    userProfile: UserProfile?,
    showPlansInSidebar: Boolean = true,
    showSkillsInSidebar: Boolean = true,
    showProjectsInSidebar: Boolean = true,
    showResourceCollectionsInSidebar: Boolean = true,
    onToggleExpand: () -> Unit,
    onNewChat: () -> Unit,
    onToggleProjects: () -> Unit,
    onNewProject: () -> Unit,
    onSelectProject: (String) -> Unit,
    onToggleSessions: () -> Unit,
    onNavigateToSessions: () -> Unit,
    onResumeSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onStarSession: (String, Boolean) -> Unit,
    onStarProject: (String, Boolean) -> Unit = { _, _ -> },
    onRenameSession: (String, String) -> Unit,
    onExportSession: (String) -> Unit,
    onShowSessionSummary: (String) -> Unit = {},
    onMoveSessionToNewProject: (sessionId: String) -> Unit = {},
    onEditProject: (String) -> Unit = {},
    onDeleteProject: (String) -> Unit = {},
    onEditUserProfile: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToAbout: () -> Unit,
    onNavigateToPlans: () -> Unit = {},
    onNavigateToSkills: () -> Unit = {},
    onNavigateToResourceCollections: () -> Unit = {},
) {
    val isProjectsSelected = currentView == View.PROJECTS
    val navItems = listOf(
        SidebarNavItem(
            id = "projects",
            labelRes = "project.title",
            icon = Icons.Default.Workspaces,
            isSelected = isProjectsSelected,
            isVisible = showProjectsInSidebar,
            selectionHue = AppColors.CategoricalHue.BLUE,
            onClick = onToggleProjects,
            badge = { isHovered ->
                val bfs = LocalFontScale.current
                Box(modifier = Modifier.size((24 * bfs).dp)) {
                    if (isHovered) {
                        themedTooltip(text = stringResource("project.new.dialog.title")) {
                            IconButton(
                                onClick = onNewProject,
                                modifier = Modifier.size((24 * bfs).dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = stringResource("project.new.dialog.title"),
                                    tint = if (isProjectsSelected) AppColors.Selection.content() else AppTextStyles.secondaryContent,
                                    modifier = Modifier.size((18 * bfs).dp),
                                )
                            }
                        }
                    }
                }
            },
        ),
        SidebarNavItem(
            id = "resourcecollections",
            labelRes = "resourcecollections.title",
            icon = Icons.AutoMirrored.Filled.LibraryBooks,
            isSelected = currentView == View.RESOURCE_COLLECTIONS,
            isVisible = showResourceCollectionsInSidebar,
            selectionHue = AppColors.CategoricalHue.AMBER,
            onClick = onNavigateToResourceCollections,
        ),
        SidebarNavItem(
            id = "plans",
            labelRes = "plans.nav.title",
            icon = Icons.Default.PlayCircle,
            isSelected = currentView == View.PLANS || currentView == View.PLAN_DETAIL,
            isVisible = showPlansInSidebar,
            selectionHue = AppColors.CategoricalHue.VIOLET,
            onClick = onNavigateToPlans,
        ),
        SidebarNavItem(
            id = "agents",
            labelRes = "agents.nav.title",
            icon = Icons.Default.Extension,
            isSelected = currentView == View.AGENTS,
            isVisible = showSkillsInSidebar,
            selectionHue = AppColors.CategoricalHue.GREEN,
            onClick = onNavigateToSkills,
        ),
    )
    sharedNavigationSidebar(
        isExpanded = isExpanded,
        width = width,
        widthAnimationKey = widthAnimationKey,
        navItems = navItems,
        isSessionsExpanded = isSessionsExpanded,
        isSessionsSelected = currentView == View.SESSIONS,
        projectsState = projectsViewModel,
        pinnedState = sessionsViewModel,
        sessionsViewModel = sessionsViewModel,
        currentSessionId = currentSessionId,
        currentProjectId = currentProjectId,
        onToggleExpand = onToggleExpand,
        onNewChat = onNewChat,
        onToggleSessions = onToggleSessions,
        onNavigateToSessions = onNavigateToSessions,
        onSelectProject = onSelectProject,
        onResumeSession = onResumeSession,
        onDeleteSession = onDeleteSession,
        onStarSession = onStarSession,
        onStarProject = onStarProject,
        onRenameSession = onRenameSession,
        onExportSession = onExportSession,
        onShowSessionSummary = onShowSessionSummary,
        onMoveSessionToNewProject = onMoveSessionToNewProject,
        onEditProject = onEditProject,
        onDeleteProject = onDeleteProject,
        userProfileContent = {
            communityUserProfileSection(
                profile = userProfile,
                isExpanded = isExpanded,
                onEditUserProfile = onEditUserProfile,
                onNavigateToSettings = onNavigateToSettings,
                onNavigateToAbout = onNavigateToAbout,
            )
        },
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Community-specific user profile footer (no logout, local avatar only)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun communityUserProfileSection(
    profile: UserProfile?,
    isExpanded: Boolean,
    onEditUserProfile: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToAbout: () -> Unit,
) {
    val fontScale = LocalFontScale.current
    val avatarImage = rememberAvatarImage(profile)
    var isMenuVisible by remember { mutableStateOf(false) }

    if (isExpanded) {
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { isMenuVisible = true }
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(Spacing.small),
                horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size((40 * fontScale).dp)
                        .clip(CircleShape)
                        .background(AppColors.Selection.background(), shape = CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    sidebarUserAvatar(profile = profile, avatarImage = avatarImage)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(Spacing.micro),
                ) {
                    Text(
                        text = profile?.name ?: stringResource("user.profile.default_name"),
                        style = AppTextStyles.body,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                    profile?.occupation?.let { occupation ->
                        Text(
                            text = occupation,
                            style = AppTextStyles.caption,
                            maxLines = 1,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = stringResource("user.menu.settings"),
                    modifier = Modifier.size((16 * fontScale).dp),
                    tint = AppColors.tertiaryIconColor(),
                )
            }
            Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                communityProfileMenu(
                    showMenu = isMenuVisible,
                    onDismiss = { isMenuVisible = false },
                    onEditUserProfile = onEditUserProfile,
                    onNavigateToSettings = onNavigateToSettings,
                    onNavigateToAbout = onNavigateToAbout,
                )
            }
        }
    } else {
        Box {
            themedTooltip(text = stringResource("user.profile.menu")) {
                NavigationRailItem(
                    icon = {
                        Box(
                            modifier = Modifier
                                .size((32 * fontScale).dp)
                                .clip(CircleShape)
                                .background(AppColors.Selection.background(), shape = CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            sidebarUserAvatar(
                                profile = profile,
                                avatarImage = avatarImage,
                                textStyle = AppTextStyles.hint,
                            )
                        }
                    },
                    label = null,
                    selected = false,
                    onClick = { isMenuVisible = true },
                    modifier = Modifier
                        .padding(vertical = Spacing.small)
                        .pointerHoverIcon(PointerIcon.Hand),
                    colors = AppColors.navigationRailItemColors(),
                )
            }
            communityProfileMenu(
                showMenu = isMenuVisible,
                onDismiss = { isMenuVisible = false },
                onEditUserProfile = onEditUserProfile,
                onNavigateToSettings = onNavigateToSettings,
                onNavigateToAbout = onNavigateToAbout,
            )
        }
    }
}

@Composable
private fun communityProfileMenu(
    showMenu: Boolean,
    onDismiss: () -> Unit,
    onEditUserProfile: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToAbout: () -> Unit,
) {
    if (showMenu) {
        val gapPx = with(LocalDensity.current) { Spacing.extraSmall.roundToPx() }
        AppComponents.anchoredPopup(
            positionProvider = remember(gapPx) { AboveAnchorPopupPositionProvider(gapPx) },
            onDismissRequest = onDismiss,
        ) {
            Column(modifier = Modifier.width(IntrinsicSize.Max)) {
                DropdownMenuItem(
                    text = { Text(stringResource("user.menu.edit_profile")) },
                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                    onClick = {
                        onDismiss()
                        onEditUserProfile()
                    },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
                DropdownMenuItem(
                    text = { Text(stringResource("user.menu.settings")) },
                    leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    onClick = {
                        onDismiss()
                        onNavigateToSettings()
                    },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
                DropdownMenuItem(
                    text = { Text(stringResource("user.menu.about")) },
                    leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                    onClick = {
                        onDismiss()
                        onNavigateToAbout()
                    },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
        }
    }
}
