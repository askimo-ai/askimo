/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.service.ProjectService
import io.askimo.core.db.DatabaseManager
import io.askimo.desktop.knowledgesource.addKnowledgeSourceMenu
import io.askimo.desktop.knowledgesource.knowledgeSourceRow
import io.askimo.ui.common.components.inlineErrorMessage
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * Dialog for creating a new project with name, description, and optional knowledge sources.
 * Create saves the project, shows a toast, closes the dialog and then opens the project
 * through [onNavigateToProject] when it is given.
 */
@Composable
fun newProjectDialog(
    onDismiss: () -> Unit,
    onCreateProject: (name: String, description: String?) -> Unit,
    onNavigateToProject: ((projectId: String) -> Unit)? = null,
    projectService: ProjectService = GlobalContext.get().get(),
) {
    val state = remember(projectService) {
        NewProjectFormState(projectService, DatabaseManager.getInstance().getProjectRepository())
    }
    val scope = rememberCoroutineScope()

    fun create() {
        scope.launch {
            state.create()?.let { project ->
                onCreateProject(project.name, project.description)
                onDismiss()
                onNavigateToProject?.invoke(project.id)
            }
        }
    }

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        width = 800.dp,
        showSectionDividers = true,
        title = {
            Text(
                text = stringResource("project.new.dialog.title"),
            )
        },
        // Name + description are pinned above the scroll viewport so they're
        // always visible even when a long list of knowledge sources is added.
        stickyHeader = { newProjectNameAndDescription(state, onDone = ::create) },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(
                    text = stringResource("project.new.dialog.sources.label"),
                    style = AppTextStyles.body,
                )

                state.knowledgeSources.forEach { source ->
                    knowledgeSourceRow(
                        source = source,
                        onRemove = { state.removeSource(source) },
                    )
                }

                addKnowledgeSourceMenu(
                    label = stringResource("project.new.dialog.sources.add"),
                    onAdd = state::addSources,
                )
            }

            defaultDirectivePicker(
                selectedId = state.defaultDirectiveId,
                onSelect = { directiveId -> state.defaultDirectiveId = directiveId },
            )

            state.createFailure?.let { reason ->
                inlineErrorMessage(errorMessage = stringResource("project.new.dialog.error.create.failed", reason))
            }
        },
        actions = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("project.new.dialog.button.cancel"))
            }
            Spacer(modifier = Modifier.width(Spacing.small))
            primaryButton(onClick = ::create) {
                Text(stringResource("project.new.dialog.button.create"))
            }
        },
    )
}

@Composable
private fun newProjectNameAndDescription(
    state: NewProjectFormState,
    onDone: () -> Unit,
) {
    OutlinedTextField(
        value = state.name,
        onValueChange = state::updateName,
        label = { Text(stringResource("project.new.dialog.name.label")) },
        placeholder = { Text(stringResource("project.new.dialog.name.placeholder")) },
        isError = state.hasNameError,
        supportingText = if (state.hasNameError) {
            { Text(stringResource("project.new.dialog.error.empty.name"), color = MaterialTheme.colorScheme.error) }
        } else {
            null
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.outlinedTextFieldColors(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
    )

    OutlinedTextField(
        value = state.description,
        onValueChange = { state.description = it },
        label = { Text(stringResource("project.new.dialog.description.label")) },
        placeholder = { Text(stringResource("project.new.dialog.description.placeholder")) },
        minLines = 3,
        maxLines = 5,
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.outlinedTextFieldColors(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )
}
