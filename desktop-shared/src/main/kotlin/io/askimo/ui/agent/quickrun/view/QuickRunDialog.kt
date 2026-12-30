/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.quickrun.model.EnvVar
import io.askimo.ui.agent.quickrun.model.QUICK_RUN_MAX_ENV_COUNT
import io.askimo.ui.agent.quickrun.model.QUICK_RUN_MAX_NAME_LENGTH
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.model.QuickRunState
import io.askimo.ui.agent.quickrun.model.QuickRunValidationError
import io.askimo.ui.agent.quickrun.model.formatQuickRunEnv
import io.askimo.ui.agent.quickrun.model.newQuickRunId
import io.askimo.ui.agent.quickrun.model.parseQuickRunEnv
import io.askimo.ui.agent.quickrun.model.resolveQuickRunWorkingDirectory
import io.askimo.ui.agent.quickrun.model.validateQuickRunEnv
import io.askimo.ui.agent.quickrun.model.validateQuickRunState
import io.askimo.ui.agent.quickrun.state.QuickRunDialogRequest
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import javax.swing.JFileChooser
import java.awt.Color as AwtColor

@Composable
internal fun quickRunDialog(
    state: QuickRunPanelState,
    request: QuickRunDialogRequest,
    onShowQuickRuns: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val quickRuns by state.quickRuns.collectAsState()
    val root = state.workspaceRoot ?: return
    val existing = when (request) {
        QuickRunDialogRequest.Add, is QuickRunDialogRequest.AddFrom -> null
        is QuickRunDialogRequest.Edit -> quickRuns.items.firstOrNull { it.id == request.quickRunId }
        is QuickRunDialogRequest.Delete -> quickRuns.items.firstOrNull { it.id == request.quickRunId }
    } ?: if (request is QuickRunDialogRequest.Edit || request is QuickRunDialogRequest.Delete) {
        state.dismissQuickRunDialog()
        return
    } else {
        null
    }
    val isDeleteOnly = request is QuickRunDialogRequest.Delete
    // Add from a temporary run starts with its values; saved unchanged, the run's tab becomes the new Quick Run's tab.
    val template = (request as? QuickRunDialogRequest.AddFrom)?.quickRun
    val prefill = existing ?: template?.let { it.copy(name = it.name.take(QUICK_RUN_MAX_NAME_LENGTH)) }

    val scope = rememberCoroutineScope()
    val id = existing?.id ?: remember { newQuickRunId() }
    var name by remember(id) { mutableStateOf(prefill?.name.orEmpty()) }
    var command by remember(id) { mutableStateOf(prefill?.command.orEmpty()) }
    var workingDirectory by remember(id, root) {
        mutableStateOf(
            prefill?.let { quickRun ->
                runCatching { resolveQuickRunWorkingDirectory(quickRun.workingDirectory, root).absolutePath }
                    .getOrElse { quickRun.workingDirectory }
            }
                ?: root.absolutePath,
        )
    }
    var useShellEnvironment by remember(id) { mutableStateOf(prefill?.useShellEnvironment != false) }
    var env by remember(id) { mutableStateOf(prefill?.env.orEmpty()) }
    var envText by remember(id) { mutableStateOf(formatQuickRunEnv(prefill?.env.orEmpty())) }
    var isEditingEnv by remember(id) { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var isConfirmingDelete by remember(request) { mutableStateOf(isDeleteOnly) }
    val background = MaterialTheme.colorScheme.surface.toAwtColor()
    val foreground = MaterialTheme.colorScheme.onSurface.toAwtColor()
    val saveFailedText = stringResource("quickRun.error.saveFailed")
    val browseTitle = stringResource("quickRun.action.browse")

    val candidate = QuickRun(
        id = id,
        name = name,
        command = command,
        workingDirectory = workingDirectory,
        useShellEnvironment = useShellEnvironment,
        env = env,
    )
    val proposedItems = if (existing == null) {
        quickRuns.items + candidate
    } else {
        quickRuns.items.map { if (it.id == id) candidate else it }
    }
    val validation = validateQuickRunState(QuickRunState(proposedItems), root)
    val errors = validation.errors.filter { it.quickRunId == id }
    val canSave = validation.isValid && !isSaving
    val actionCursor = if (isSaving) PointerIcon.Default else PointerIcon.Hand
    val saveCursor = if (canSave) PointerIcon.Hand else PointerIcon.Default
    fun error(field: String): String? = errors.firstOrNull { it.field == field }?.message

    fun save(runAfterSave: Boolean) {
        saveError = null
        isSaving = true
        scope.launch {
            try {
                state.saveQuickRun(candidate, replacingSessionId = (request as? QuickRunDialogRequest.AddFrom)?.sessionId)
                if (runAfterSave) {
                    state.startAndJoin(id, background, foreground)
                    onShowQuickRuns()
                }
                state.dismissQuickRunDialog()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                saveError = failure.message ?: saveFailedText
            } finally {
                isSaving = false
            }
        }
    }

    fun delete() {
        saveError = null
        isSaving = true
        scope.launch {
            try {
                state.deleteQuickRun(id)
                state.dismissQuickRunDialog()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                saveError = failure.message ?: saveFailedText
                if (!isDeleteOnly) isConfirmingDelete = false
            } finally {
                isSaving = false
            }
        }
    }

    AppComponents.alertDialog(
        onDismissRequest = {
            if (!isSaving) {
                if (isConfirmingDelete && !isDeleteOnly) isConfirmingDelete = false else state.dismissQuickRunDialog()
            }
        },
        // Unlike Escape, which steps back from the delete confirmation, the close button always leaves the dialog.
        onCloseRequest = { if (!isSaving) state.dismissQuickRunDialog() },
        // An exact width: Material3 clamps AlertDialog max width to 560.dp, so widthIn(max) cannot widen it.
        modifier = modifier.width(800.dp),
        title = {
            Text(
                stringResource(
                    if (isConfirmingDelete) {
                        "quickRun.dialog.deleteTitle"
                    } else if (existing == null) {
                        "quickRun.dialog.addTitle"
                    } else {
                        "quickRun.dialog.editTitle"
                    },
                ),
            )
        },
        text = {
            if (isConfirmingDelete) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(stringResource("quickRun.dialog.deleteConfirm", existing?.name.orEmpty()))
                    saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 720.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource("quickRun.field.name")) },
                        singleLine = true,
                        isError = error("name") != null,
                        supportingText = error("name")?.let { message -> { Text(message) } },
                        modifier = Modifier.fillMaxWidth().testTag("quick-run-name"),
                    )
                    OutlinedTextField(
                        value = command,
                        onValueChange = { command = it },
                        label = { Text(stringResource("quickRun.field.command")) },
                        minLines = 3,
                        maxLines = 6,
                        textStyle = AppTextStyles.editor,
                        isError = error("command") != null,
                        supportingText = error("command")?.let { message -> { Text(message) } },
                        modifier = Modifier.fillMaxWidth().testTag("quick-run-command"),
                    )

                    Text(stringResource("quickRun.field.workingDirectory"), style = AppTextStyles.body)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    ) {
                        OutlinedTextField(
                            value = workingDirectory,
                            onValueChange = { workingDirectory = it },
                            singleLine = true,
                            isError = error("workingDirectory") != null,
                            supportingText = error("workingDirectory")?.let { message -> { Text(message) } },
                            modifier = Modifier.weight(1f).testTag("quick-run-working-directory"),
                        )

                        Row(
                            modifier = Modifier.height(OutlinedTextFieldDefaults.MinHeight),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                        ) {
                            TextButton(
                                onClick = {
                                    chooseQuickRunDirectory(workingDirectory, root, browseTitle)?.let {
                                        workingDirectory = it.absolutePath
                                    }
                                },
                                enabled = !isSaving,
                                modifier = Modifier.pointerHoverIcon(actionCursor).testTag("quick-run-browse"),
                            ) {
                                Text(stringResource("quickRun.action.browse"))
                            }
                            TextButton(
                                onClick = { workingDirectory = root.absolutePath },
                                enabled = !isSaving,
                                modifier = Modifier.pointerHoverIcon(actionCursor).testTag("quick-run-reset-directory"),
                            ) {
                                Text(stringResource("quickRun.action.reset"))
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = useShellEnvironment,
                            onCheckedChange = { useShellEnvironment = it },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("quick-run-shell-environment"),
                        )
                        Column {
                            Text(stringResource("quickRun.environment.useShell"))
                            Text(
                                stringResource("quickRun.environment.useShellHint"),
                                style = AppTextStyles.caption,
                            )
                        }
                    }

                    val envError = errors.firstOrNull { it.field == "env" || it.field.startsWith("env.") }
                        ?.let { envErrorText(it) }
                    val editEnvLabel = stringResource("quickRun.environment.edit")
                    OutlinedTextField(
                        value = envText,
                        onValueChange = { text ->
                            val parsed = parseQuickRunEnv(text)
                            env = parsed
                            // Pasted lines are joined so the single-line field shows every variable.
                            envText = if (text.any { it == '\n' || it == '\r' }) formatQuickRunEnv(parsed) else text
                        },
                        label = { Text(stringResource("quickRun.environment.title")) },
                        placeholder = { Text(stringResource("quickRun.environment.placeholder")) },
                        singleLine = true,
                        textStyle = AppTextStyles.editor,
                        isError = envError != null,
                        supportingText = { Text(envError ?: stringResource("quickRun.environment.hint")) },
                        trailingIcon = {
                            themedTooltip(text = editEnvLabel) {
                                IconButton(
                                    onClick = { isEditingEnv = true },
                                    enabled = !isSaving,
                                    modifier = Modifier.pointerHoverIcon(actionCursor).testTag("quick-run-edit-env"),
                                ) {
                                    Icon(
                                        Icons.Default.OpenInFull,
                                        contentDescription = editEnvLabel,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("quick-run-env"),
                    )
                    Text(
                        stringResource("quickRun.environment.secretsWarning"),
                        style = AppTextStyles.caption,
                        color = MaterialTheme.colorScheme.error,
                    )
                    saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            if (isConfirmingDelete) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                    secondaryButton(
                        onClick = {
                            if (isDeleteOnly) state.dismissQuickRunDialog() else isConfirmingDelete = false
                        },
                        enabled = !isSaving,
                        modifier = Modifier.pointerHoverIcon(actionCursor).testTag("quick-run-cancel-delete"),
                    ) {
                        Text(stringResource("action.cancel"))
                    }
                    dangerButton(
                        onClick = ::delete,
                        enabled = !isSaving,
                        modifier = Modifier.pointerHoverIcon(actionCursor).testTag("quick-run-confirm-delete"),
                    ) {
                        Text(stringResource("quickRun.action.delete"))
                    }
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (existing != null) {
                        // Low emphasis: it only opens the confirmation, whose Delete is the danger button.
                        secondaryButton(
                            onClick = { isConfirmingDelete = true },
                            enabled = !isSaving,
                            modifier = Modifier.pointerHoverIcon(actionCursor).testTag("quick-run-delete"),
                        ) {
                            Text(stringResource("quickRun.action.delete"), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    secondaryButton(
                        onClick = { state.dismissQuickRunDialog() },
                        enabled = !isSaving,
                        modifier = Modifier.pointerHoverIcon(actionCursor).testTag("quick-run-cancel"),
                    ) {
                        Text(stringResource("action.cancel"))
                    }
                    primaryButton(
                        onClick = { save(true) },
                        enabled = canSave,
                        modifier = Modifier.pointerHoverIcon(saveCursor).testTag("quick-run-save-and-run"),
                    ) {
                        Text(stringResource("quickRun.action.saveAndRun"))
                    }
                    primaryButton(
                        onClick = { save(false) },
                        enabled = canSave,
                        modifier = Modifier.pointerHoverIcon(saveCursor).testTag("quick-run-save"),
                    ) {
                        Text(stringResource("action.save"))
                    }
                }
            }
        },
    )

    if (isEditingEnv && !isConfirmingDelete) {
        quickRunEnvironmentDialog(
            initial = env,
            onApply = { variables ->
                env = variables
                envText = formatQuickRunEnv(variables)
                isEditingEnv = false
            },
            onDismissRequest = { isEditingEnv = false },
        )
    }
}

/** Edits variables one per row; blank rows are dropped when applied. */
@Composable
private fun quickRunEnvironmentDialog(
    initial: List<EnvVar>,
    onApply: (List<EnvVar>) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val rows = remember {
        mutableStateListOf<EnvVar>().apply {
            addAll(initial)
            if (isEmpty()) add(EnvVar("", ""))
        }
    }
    val entered = rows
        .filterNot { it.name.isBlank() && it.value.isBlank() }
        .map { it.copy(name = it.name.trim()) }
    val errors = validateQuickRunEnv("", entered)
    val canApply = errors.isEmpty()
    val canAdd = rows.size < QUICK_RUN_MAX_ENV_COUNT

    AppComponents.alertDialog(
        onDismissRequest = onDismissRequest,
        modifier = Modifier.width(640.dp),
        title = { Text(stringResource("quickRun.environment.title")) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                rows.forEachIndexed { index, variable ->
                    val variableError = errors.firstOrNull { error ->
                        error.field == "env.${variable.name.trim()}" &&
                            (variable.name.isNotBlank() || variable.value.isNotBlank())
                    }?.message
                    quickRunEnvRow(
                        index = index,
                        variable = variable,
                        error = variableError,
                        onChange = { rows[index] = it },
                        onRemove = { rows.removeAt(index) },
                    )
                }
                errors.firstOrNull { it.field == "env" }?.let { Text(it.message, color = MaterialTheme.colorScheme.error) }
                TextButton(
                    onClick = { if (rows.size < QUICK_RUN_MAX_ENV_COUNT) rows += EnvVar("", "") },
                    enabled = canAdd,
                    modifier = Modifier
                        .pointerHoverIcon(if (canAdd) PointerIcon.Hand else PointerIcon.Default)
                        .testTag("quick-run-add-env"),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.extraSmall))
                    Text(stringResource("quickRun.environment.addVariable"))
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                secondaryButton(
                    onClick = onDismissRequest,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("quick-run-env-cancel"),
                ) {
                    Text(stringResource("action.cancel"))
                }
                primaryButton(
                    onClick = { onApply(entered) },
                    enabled = canApply,
                    modifier = Modifier
                        .pointerHoverIcon(if (canApply) PointerIcon.Hand else PointerIcon.Default)
                        .testTag("quick-run-env-apply"),
                ) {
                    Text(stringResource("action.ok"))
                }
            }
        },
    )
}

@Composable
private fun quickRunEnvRow(
    index: Int,
    variable: EnvVar,
    error: String?,
    onChange: (EnvVar) -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        OutlinedTextField(
            value = variable.name,
            onValueChange = { onChange(variable.copy(name = it)) },
            label = { Text(stringResource("quickRun.environment.name")) },
            singleLine = true,
            isError = error != null,
            supportingText = error?.let { message -> { Text(message) } },
            modifier = Modifier.weight(0.42f).testTag("quick-run-env-name-$index"),
        )
        OutlinedTextField(
            value = variable.value,
            onValueChange = { onChange(variable.copy(value = it)) },
            label = { Text(stringResource("quickRun.environment.value")) },
            singleLine = true,
            isError = error != null,
            modifier = Modifier.weight(0.5f).testTag("quick-run-env-value-$index"),
        )
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .size(40.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .testTag("quick-run-remove-env-$index"),
        ) {
            Icon(Icons.Default.Close, contentDescription = stringResource("quickRun.environment.removeVariable"))
        }
    }
}

private fun envErrorText(error: QuickRunValidationError): String {
    val name = error.field.removePrefix("env").removePrefix(".")
    return if (name.isEmpty()) error.message else "$name: ${error.message}"
}

private fun chooseQuickRunDirectory(path: String, root: File, dialogTitle: String): File? {
    val initialDirectory = File(path.ifBlank { root.absolutePath }).takeIf(File::isDirectory) ?: root
    val chooser = JFileChooser(initialDirectory).apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        this.dialogTitle = dialogTitle
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun androidx.compose.ui.graphics.Color.toAwtColor(): AwtColor = AwtColor(toArgb(), true)
