/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.Project
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.session.SessionActionMenu

/** The way back to the project list: an arrow and the "Projects" link. */
@Composable
internal fun projectBreadcrumb(onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(bottom = Spacing.small),
    ) {
        val breadcrumbColor = AppTextStyles.secondaryContent
        IconButton(
            onClick = onBack,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource("action.back"),
                tint = breadcrumbColor,
                modifier = Modifier.size(20.dp),
            )
        }
        TextButton(
            onClick = onBack,
            colors = ButtonDefaults.textButtonColors(contentColor = breadcrumbColor),
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Text(text = stringResource("projects.title"))
        }
    }
}

/** The project's avatar, name and description, with the Edit / Delete / Re-index menu. */
@Composable
internal fun projectHeroCard(
    project: Project,
    onEditProject: () -> Unit,
    onDeleteProject: () -> Unit,
    onReIndexProject: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.large),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
        shape = MaterialTheme.shapes.large,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
            horizontalArrangement = Arrangement.spacedBy(Spacing.large),
            verticalAlignment = Alignment.Top,
        ) {
            projectAvatar(project.name)

            // Title + description — full content, no truncation
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Column {
                    Text(
                        text = project.name,
                        style = AppTextStyles.pageTitle,
                    )
                    project.description?.takeIf { it.isNotBlank() }?.let { desc ->
                        Text(
                            text = desc,
                            style = AppTextStyles.bodySecondary,
                            modifier = Modifier.padding(top = Spacing.extraSmall),
                        )
                    }
                }
            }

            projectMenuButton(
                onEditProject = onEditProject,
                onDeleteProject = onDeleteProject,
                onReIndexProject = onReIndexProject,
            )
        }
    }
}

/** A colored circle with the first letter of the project name. */
@Composable
private fun projectAvatar(projectName: String) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .background(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = projectName.firstOrNull()?.run { uppercaseChar().toString() } ?: "P",
            style = AppTextStyles.pageTitle,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun projectMenuButton(
    onEditProject: () -> Unit,
    onDeleteProject: () -> Unit,
    onReIndexProject: () -> Unit,
) {
    var isMenuVisible by remember { mutableStateOf(false) }

    Box {
        themedTooltip(text = stringResource("project.menu.tooltip")) {
            IconButton(
                onClick = { isMenuVisible = true },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource("project.menu.tooltip"),
                    tint = AppTextStyles.primaryContent,
                )
            }
        }
        dropdownMenu(
            expanded = isMenuVisible,
            onDismissRequest = { isMenuVisible = false },
        ) {
            SessionActionMenu.projectActionMenu(
                onEditProject = {
                    onEditProject()
                    isMenuVisible = false
                },
                onDeleteProject = {
                    onDeleteProject()
                    isMenuVisible = false
                },
                onReindexProject = {
                    isMenuVisible = false
                    onReIndexProject()
                },
                onDismiss = { isMenuVisible = false },
            )
        }
    }
}
