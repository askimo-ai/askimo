/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.ChatDirective
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.chat.service.ProjectService
import io.askimo.core.db.DatabaseManager
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import io.askimo.desktop.knowledgesource.KnowledgeSourceItem
import io.askimo.desktop.knowledgesource.buildKnowledgeSourceConfigs
import io.askimo.desktop.knowledgesource.knowledgeSourceRow
import io.askimo.desktop.knowledgesource.urlInputDialog
import io.askimo.desktop.knowledgesource.validateFile
import io.askimo.desktop.knowledgesource.validateFolder
import io.askimo.desktop.knowledgesource.validateUrl
import io.askimo.ui.common.components.inlineErrorMessage
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.rememberDialogState
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.util.FileDialogUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.util.UUID
import kotlin.collections.plus
import kotlin.time.Duration.Companion.milliseconds

private object NewProjectDialog
private val log = logger<NewProjectDialog>()

/** Number of seconds to wait before auto-dismissing the success screen. */
private const val SUCCESS_COUNTDOWN_SECONDS = 5

/**
 * Dialog for creating a new project with name, description, and optional knowledge sources.
 */
@Composable
fun newProjectDialog(
    onDismiss: () -> Unit,
    onCreateProject: (name: String, description: String?) -> Unit,
    onNavigateToProject: ((projectId: String) -> Unit)? = null,
    projectService: ProjectService = GlobalContext.get().get(),
) {
    var projectName by remember { mutableStateOf("") }
    var projectDescription by remember { mutableStateOf("") }
    var knowledgeSources by remember { mutableStateOf<List<KnowledgeSourceItem>>(emptyList()) }
    var isAddSourceMenuVisible by remember { mutableStateOf(false) }
    var isUrlInputDialogVisible by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var isSuccessVisible by remember { mutableStateOf(false) }
    var createdProjectName by remember { mutableStateOf("") }
    var countdown by remember { mutableStateOf(SUCCESS_COUNTDOWN_SECONDS) }

    val chatDirectiveService = remember { DatabaseManager.getInstance().let { ChatDirectiveService(repository = it.getChatDirectiveRepository()) } }
    val projectRepository = remember { DatabaseManager.getInstance().getProjectRepository() }
    var availableDirectives by remember { mutableStateOf<List<ChatDirective>>(emptyList()) }
    var selectedDefaultDirectiveId by remember { mutableStateOf<String?>(null) }
    var isDirectiveMenuVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        availableDirectives = withContext(Dispatchers.IO) {
            chatDirectiveService.listAllDirectives()
        }
    }

    val scope = rememberCoroutineScope()
    val dialogState = rememberDialogState()

    // Retrieve string resources in composable scope
    val errorEmptyName = stringResource("project.new.dialog.error.empty.name")
    val errorCreateFailed = stringResource("project.new.dialog.error.create.failed")
    val browseFolderTitle = stringResource("project.new.dialog.folder.browse")
    val browseFileTitle = stringResource("project.new.dialog.file.browse")

    // Countdown and auto-dismiss when success is shown
    LaunchedEffect(isSuccessVisible) {
        if (isSuccessVisible) {
            countdown = 5
            while (countdown > 0) {
                delay(1000.milliseconds)
                countdown--
            }
            onDismiss()
        }
    }

    // Browse for folder
    fun browseForFolder() {
        scope.launch {
            val folderPath = FileDialogUtils.pickFolderPath(browseFolderTitle)
            if (folderPath != null) {
                knowledgeSources = knowledgeSources + KnowledgeSourceItem.Folder(
                    id = UUID.randomUUID().toString(),
                    path = folderPath,
                    isValid = validateFolder(folderPath),
                )
            }
        }
    }

    // Browse for files
    fun browseForFiles() {
        scope.launch {
            val paths = FileDialogUtils.pickFilePaths(browseFileTitle)
            paths.forEach { path ->
                knowledgeSources = knowledgeSources + KnowledgeSourceItem.File(
                    id = UUID.randomUUID().toString(),
                    path = path,
                    isValid = validateFile(path),
                )
            }
        }
    }

    // Handle adding a source based on type
    fun handleAddSource(typeInfo: KnowledgeSourceItem.TypeInfo) {
        when (typeInfo) {
            KnowledgeSourceItem.TypeInfo.FOLDER -> browseForFolder()
            KnowledgeSourceItem.TypeInfo.FILE -> browseForFiles()
            KnowledgeSourceItem.TypeInfo.URL -> isUrlInputDialogVisible = true
        }
    }

    // Validate and create project
    fun handleCreate() {
        if (projectName.isBlank()) {
            nameError = errorEmptyName
            return
        }

        scope.launch {
            try {
                val knowledgeSourceConfigs = buildKnowledgeSourceConfigs(knowledgeSources)

                val createdProject = projectService.createProject(
                    name = projectName.trim(),
                    description = projectDescription.takeIf { it.isNotBlank() },
                    knowledgeSources = knowledgeSourceConfigs,
                )

                if (selectedDefaultDirectiveId != null) {
                    withContext(Dispatchers.IO) {
                        projectRepository.setDefaultDirective(createdProject.id, selectedDefaultDirectiveId)
                    }
                }

                createdProjectName = projectName.trim()
                isSuccessVisible = true

                onCreateProject(
                    createdProject.name,
                    createdProject.description,
                )

                if (onNavigateToProject != null) {
                    onDismiss()
                    onNavigateToProject(createdProject.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to create project", e)
                dialogState.setError(e, errorCreateFailed.format(LocalizationManager.getCurrentLocale(), e.message ?: "Unknown error"))
            }
        }
    }

    if (isSuccessVisible) {
        // ── Success screen ──────────────────────────────────────────────────────
        AppComponents.scaffoldDialog(
            onDismissRequest = onDismiss,
            width = 500.dp,
            actions = {
                primaryButton(onClick = onDismiss) {
                    Text(stringResource("project.new.dialog.success.close"))
                }
            },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.large),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.medium),
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(56.dp),
                )
                Text(
                    text = stringResource("project.new.dialog.success.title"),
                    style = AppTextStyles.dialogTitle,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource("project.new.dialog.success.message", createdProjectName),
                    style = AppTextStyles.bodySecondary,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(
                        "project.new.dialog.success.countdown",
                        countdown,
                        if (countdown != 1) "s" else "",
                    ),
                    style = AppTextStyles.caption,
                    textAlign = TextAlign.Center,
                )
            }
        }
    } else {
        // ── Create form ─────────────────────────────────────────────────────────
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
                    modifier = Modifier.fillMaxWidth(),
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
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { handleCreate() }),
                )
            },
            content = {
                // ── Knowledge sources ───────────────────────────────────────────
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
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

                    Box {
                        OutlinedButton(
                            onClick = { isAddSourceMenuVisible = true },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(Spacing.small))
                            Text(stringResource("project.new.dialog.sources.add"))
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                        }

                        AppComponents.dropdownMenu(
                            expanded = isAddSourceMenuVisible,
                            onDismissRequest = { isAddSourceMenuVisible = false },
                        ) {
                            KnowledgeSourceItem.availableTypes.forEachIndexed { index, typeInfo ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            isAddSourceMenuVisible = false
                                            handleAddSource(typeInfo)
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                ) {
                                    Icon(
                                        typeInfo.icon,
                                        contentDescription = null,
                                        tint = AppTextStyles.primaryContent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(typeInfo.typeLabelKey),
                                        style = AppTextStyles.body,
                                    )
                                }
                                if (index < KnowledgeSourceItem.availableTypes.lastIndex) {
                                    HorizontalDivider(
                                        color = AppColors.codeBlockBorderColor(),
                                    )
                                }
                            }
                        }
                    }
                }

                // ── Default directive ───────────────────────────────────────────
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(
                        text = stringResource("project.dialog.defaultDirective.label"),
                        style = AppTextStyles.body,
                    )

                    Box {
                        val selectedDirectiveName = availableDirectives
                            .find { it.id == selectedDefaultDirectiveId }
                            ?.name
                            ?: stringResource("project.dialog.defaultDirective.none")

                        OutlinedButton(
                            onClick = { isDirectiveMenuVisible = true },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Text(selectedDirectiveName)
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                        }

                        AppComponents.dropdownMenu(
                            expanded = isDirectiveMenuVisible,
                            onDismissRequest = { isDirectiveMenuVisible = false },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        isDirectiveMenuVisible = false
                                        selectedDefaultDirectiveId = null
                                    }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                            ) {
                                Text(stringResource("project.dialog.defaultDirective.none"), style = AppTextStyles.body)
                            }
                            availableDirectives.forEach { directive ->
                                HorizontalDivider(color = AppColors.codeBlockBorderColor())
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            isDirectiveMenuVisible = false
                                            selectedDefaultDirectiveId = directive.id
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                                ) {
                                    Text(directive.name, style = AppTextStyles.body)
                                }
                            }
                        }
                    }
                }

                dialogState.errorMessage?.let { message ->
                    inlineErrorMessage(errorMessage = message)
                }
            },
            actions = {
                secondaryButton(onClick = onDismiss) {
                    Text(stringResource("project.new.dialog.button.cancel"))
                }
                Spacer(modifier = Modifier.width(Spacing.small))
                primaryButton(onClick = { handleCreate() }) {
                    Text(stringResource("project.new.dialog.button.create"))
                }
            },
        )
    }

    // Show URL input dialog when requested
    if (isUrlInputDialogVisible) {
        urlInputDialog(
            onDismiss = { isUrlInputDialogVisible = false },
            onUrlAdded = { url ->
                knowledgeSources = knowledgeSources + KnowledgeSourceItem.Url(
                    id = UUID.randomUUID().toString(),
                    url = url,
                    isValid = validateUrl(url),
                )
            },
        )
    }
}
