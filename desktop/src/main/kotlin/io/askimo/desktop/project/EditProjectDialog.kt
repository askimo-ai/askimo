/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.db.DatabaseManager
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.desktop.knowledgesource.addKnowledgeSourceMenu
import io.askimo.desktop.knowledgesource.applyKnowledgeSourceDiff
import io.askimo.desktop.knowledgesource.buildKnowledgeSourceConfigs
import io.askimo.desktop.knowledgesource.knowledgeSourceRow
import io.askimo.desktop.knowledgesource.parseKnowledgeSourceConfigs
import io.askimo.ui.common.components.inlineErrorMessage
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.rememberDialogState
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Dialog for editing an existing project.
 */
@Composable
fun editProjectDialog(
    projectId: String,
    onDismiss: () -> Unit,
    onSave: (projectId: String, name: String, description: String?, knowledgeSources: List<KnowledgeSourceConfig>) -> Unit,
    onSetDefaultDirective: (projectId: String, directiveId: String?) -> Unit = { _, _ -> },
) {
    val projectRepository = remember { DatabaseManager.getInstance().getProjectRepository() }

    var project by remember { mutableStateOf<Project?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    val dialogState = rememberDialogState()

    // Load project from database
    LaunchedEffect(projectId) {
        isLoading = true
        dialogState.clearError()
        try {
            val loadedProject = withContext(Dispatchers.IO) {
                projectRepository.getProject(projectId)
            }
            if (loadedProject != null) {
                project = loadedProject
            } else {
                dialogState.setError("Project not found")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dialogState.setError(e, "Failed to load project")
        } finally {
            isLoading = false
        }
    }

    val currentProject = project
    when {
        isLoading -> {
            AppComponents.scaffoldDialog(
                onDismissRequest = onDismiss,
                onCloseRequest = onDismiss,
                width = 800.dp,
                title = {
                    Text(
                        text = stringResource("project.edit.dialog.title"),
                    )
                },
                content = {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        AppComponents.loadingSpinner()
                    }
                },
                actions = null,
            )
        }

        dialogState.errorMessage != null -> {
            AppComponents.alertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        Icons.Default.Error,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                title = { Text("Error") },
                text = { dialogState.errorMessage?.let { message -> inlineErrorMessage(errorMessage = message) } },
                confirmButton = {
                    primaryButton(onClick = onDismiss) {
                        Text(stringResource("dialog.close"))
                    }
                },
            )
        }

        currentProject != null -> {
            editProjectFormDialog(
                project = currentProject,
                onDismiss = onDismiss,
                onSave = onSave,
                onSetDefaultDirective = onSetDefaultDirective,
            )
        }
    }
}

/**
 * The actual form for editing a project (extracted to separate composable).
 */
@Composable
private fun editProjectFormDialog(
    project: Project,
    onDismiss: () -> Unit,
    onSave: (projectId: String, name: String, description: String?, knowledgeSources: List<KnowledgeSourceConfig>) -> Unit,
    onSetDefaultDirective: (projectId: String, directiveId: String?) -> Unit,
) {
    var projectName by remember { mutableStateOf(project.name) }
    var projectDescription by remember { mutableStateOf(project.description.orEmpty()) }
    var selectedDefaultDirectiveId by remember { mutableStateOf(project.defaultDirectiveId) }

    // Parse existing knowledge sources into UI items
    val initialSources = remember {
        parseKnowledgeSourceConfigs(project.knowledgeSources)
    }
    var knowledgeSources by remember { mutableStateOf(initialSources) }

    var nameError by remember { mutableStateOf<String?>(null) }
    val focusRequester = remember { FocusRequester() }

    val emptyNameError = stringResource("project.new.dialog.name.error.empty")

    // Extract save logic to reuse in button and Enter key handler
    fun performSave() {
        // Validate project name
        if (projectName.trim().isEmpty()) {
            nameError = emptyNameError
            return
        }

        // Build knowledge source configurations from UI items
        val knowledgeSourceConfigs = buildKnowledgeSourceConfigs(knowledgeSources)

        // Save the project
        onSave(
            project.id,
            projectName.trim(),
            projectDescription.trim().takeIf { it.isNotEmpty() },
            knowledgeSourceConfigs,
        )

        // Detect added/removed knowledge sources and trigger indexing/removal events
        applyKnowledgeSourceDiff(
            containerId = project.id,
            containerType = IndexingContainerType.PROJECT,
            oldSources = project.knowledgeSources,
            newSources = knowledgeSourceConfigs,
        )
    }

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        width = 800.dp,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        showSectionDividers = true,
        title = {
            Text(
                text = stringResource("project.edit.dialog.title"),
            )
        },
        stickyHeader = {
            OutlinedTextField(
                value = projectName,
                onValueChange = { newName ->
                    projectName = newName
                    nameError = null
                },
                label = { Text(stringResource("project.new.dialog.name.label")) },
                placeholder = { Text(stringResource("project.new.dialog.name.placeholder")) },
                isError = nameError != null,
                supportingText = nameError?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequesterAutoFocus(focusRequester),
                colors = AppColors.outlinedTextFieldColors(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )

            OutlinedTextField(
                value = projectDescription,
                onValueChange = { projectDescription = it },
                label = { Text(stringResource("project.new.dialog.description.label")) },
                placeholder = { Text(stringResource("project.new.dialog.description.placeholder")) },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
                colors = AppColors.outlinedTextFieldColors(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
        },
        content = {
            Column(
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Text(
                    text = stringResource("project.new.dialog.sources.label"),
                    style = AppTextStyles.body,
                )

                knowledgeSources.forEach { source ->
                    knowledgeSourceRow(
                        source = source,
                        onRemove = { knowledgeSources = knowledgeSources - source },
                    )
                }

                addKnowledgeSourceMenu(
                    label = stringResource("project.new.dialog.sources.add"),
                    onAdd = { newSources -> knowledgeSources = knowledgeSources + newSources },
                )

                Spacer(Modifier.width(Spacing.small))

                defaultDirectivePicker(
                    selectedId = selectedDefaultDirectiveId,
                    onSelect = { directiveId ->
                        selectedDefaultDirectiveId = directiveId
                        onSetDefaultDirective(project.id, directiveId)
                    },
                )
            }
        },
        actions = {
            secondaryButton(
                onClick = onDismiss,
            ) {
                Text(stringResource("action.cancel"))
            }

            Spacer(modifier = Modifier.width(Spacing.small))

            primaryButton(
                onClick = ::performSave,
                enabled = projectName.trim().isNotEmpty(),
            ) {
                Text(stringResource("action.save"))
            }
        },
    )
}
