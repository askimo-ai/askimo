/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsCloneBlock
import io.askimo.core.vcs.VcsCloneTransport
import io.askimo.core.vcs.VcsCloneUrl
import io.askimo.ui.agent.git.action.GitCloneCoordinator
import io.askimo.ui.agent.git.action.GitCloneFailure
import io.askimo.ui.agent.git.action.GitCloneRun
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.components.warningIcon
import io.askimo.ui.common.dialog.chooseWorkspaceDirectory
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import java.io.File

internal const val GIT_CLONE_DIALOG_TEST_TAG = "gitCloneDialog"
internal const val GIT_CLONE_URL_TEST_TAG = "gitCloneUrl"

/** The tag of a transport chip ends with `-<VcsCloneTransport name>`, as in `gitCloneTransport-SSH`. */
internal const val GIT_CLONE_TRANSPORT_TEST_TAG = "gitCloneTransport"
internal const val GIT_CLONE_PARENT_TEST_TAG = "gitCloneParent"
internal const val GIT_CLONE_NAME_TEST_TAG = "gitCloneName"
internal const val GIT_CLONE_CONFIRM_TEST_TAG = "gitCloneConfirm"
internal const val GIT_CLONE_FAILURE_TEST_TAG = "gitCloneFailure"

private val CLONE_DIALOG_WIDTH = 560.dp

/**
 * **Clone Git repository**: how to connect (HTTPS or SSH chips), the address of a repository, the folder that will hold
 * its folder ([startFolder] at first, with Browse), and the new folder's name, which follows the address until it is
 * typed over. The chips set the example in the field and rewrite an address already typed to the other form
 * (`https://host/owner/repo.git` and `git@host:owner/repo.git`); a typed or pasted address moves the chips to its own
 * form. Clone runs [clone] and shows
 * git's progress while it runs, or why it failed; Enter in the address or the name clones too. [onCloned] gets the new
 * folder, which is the repository's root. Cancel, and closing the dialog, stop a clone that is running, and its
 * unfinished folder is removed.
 */
@Composable
internal fun agentGitCloneDialog(
    startFolder: String,
    clone: GitCloneRun,
    onCloned: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val currentOnCloned by rememberUpdatedState(onCloned)
    val coordinator = remember { GitCloneCoordinator(clone, scope) { currentOnCloned(it.toFile()) } }
    var transport by remember { mutableStateOf(VcsCloneTransport.HTTPS) }
    var url by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf(startFolder) }
    var typedName by remember { mutableStateOf<String?>(null) }
    val address = url.trim()
    val name = typedName ?: VcsCloneUrl.folderNameFor(address)
    val isUrlValid = VcsCloneUrl.isValid(address)
    val isNameValid = VcsCloneUrl.isValidFolderName(name)
    val parentPath = parent.trim()
    val canClone = isUrlValid && isNameValid && parentPath.isNotEmpty() && !coordinator.isRunning
    val startClone: () -> Unit = {
        if (canClone) coordinator.start(address, File(parentPath).toPath(), name)
    }
    val cancel = {
        coordinator.cancel()
        onDismiss()
    }
    val focusRequester = remember { FocusRequester() }
    val chooseFolderTitle = stringResource("agents.view.workspace.clone.parent")
    val urlExample = stringResource(gitCloneUrlExampleKey(transport))

    AppComponents.alertDialog(
        onDismissRequest = cancel,
        modifier = Modifier.width(CLONE_DIALOG_WIDTH).testTag(GIT_CLONE_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.view.workspace.clone.title")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                gitCloneAddressFields(
                    url = url,
                    transport = transport,
                    isUrlValid = isUrlValid,
                    urlExample = urlExample,
                    isRunning = coordinator.isRunning,
                    focusRequester = focusRequester,
                    onTransportChange = { option ->
                        transport = option
                        VcsCloneUrl.convert(url, option)?.let { url = it }
                    },
                    onUrlChange = { typed ->
                        url = typed
                        // A pasted address says how it connects, so the chips follow it.
                        VcsCloneUrl.transportOf(typed)?.let { transport = it }
                    },
                    onSubmit = startClone,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    OutlinedTextField(
                        value = parent,
                        onValueChange = { parent = it },
                        label = { Text(stringResource("agents.view.workspace.clone.parent")) },
                        enabled = !coordinator.isRunning,
                        singleLine = true,
                        colors = AppColors.outlinedTextFieldColors(),
                        modifier = Modifier.weight(1f).submitOnEnter(startClone).testTag(GIT_CLONE_PARENT_TEST_TAG),
                    )
                    secondaryButton(
                        onClick = { chooseWorkspaceDirectory(parentPath, chooseFolderTitle)?.let { parent = it.path } },
                        enabled = !coordinator.isRunning,
                    ) { Text(stringResource("agents.view.workspace.clone.browse")) }
                }
                gitCloneNameField(
                    name = name,
                    isValid = isNameValid,
                    isRunning = coordinator.isRunning,
                    onNameChange = { typedName = it },
                    onSubmit = startClone,
                )
                if (isUrlValid && isNameValid && parentPath.isNotEmpty()) {
                    Text(
                        text = stringResource("agents.view.workspace.clone.target", File(parentPath, name).path),
                        style = AppTextStyles.hint,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                if (coordinator.isRunning && coordinator.output.isNotEmpty()) gitWriteOutput(coordinator.output)
                coordinator.failure?.let { gitCloneFailurePanel(it, name, urlExample) }
            }
        },
        confirmButton = {
            primaryButton(onClick = startClone, enabled = canClone, modifier = Modifier.testTag(GIT_CLONE_CONFIRM_TEST_TAG)) {
                Text(stringResource(if (coordinator.isRunning) "agents.view.workspace.clone.cloning" else "agents.view.workspace.clone.action"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = cancel) { Text(stringResource("action.cancel")) }
        },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

@Composable
private fun gitCloneAddressFields(
    url: String,
    transport: VcsCloneTransport,
    isUrlValid: Boolean,
    urlExample: String,
    isRunning: Boolean,
    focusRequester: FocusRequester,
    onTransportChange: (VcsCloneTransport) -> Unit,
    onUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        VcsCloneTransport.entries.forEach { option ->
            AppComponents.filterChip(
                label = stringResource(gitCloneTransportKey(option)),
                selected = transport == option,
                onClick = { onTransportChange(option) },
                enabled = !isRunning,
                modifier = Modifier.testTag("$GIT_CLONE_TRANSPORT_TEST_TAG-${option.name}"),
            )
        }
    }
    val isError = url.trim().isNotEmpty() && !isUrlValid
    OutlinedTextField(
        value = url,
        onValueChange = onUrlChange,
        label = { Text(stringResource("agents.view.workspace.clone.url")) },
        placeholder = { Text(urlExample) },
        supportingText = if (isError) {
            { Text(stringResource("agents.view.workspace.clone.url.invalid", urlExample)) }
        } else {
            null
        },
        isError = isError,
        enabled = !isRunning,
        singleLine = true,
        colors = AppColors.outlinedTextFieldColors(),
        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).submitOnEnter(onSubmit).testTag(GIT_CLONE_URL_TEST_TAG),
    )
}

@Composable
private fun gitCloneNameField(
    name: String,
    isValid: Boolean,
    isRunning: Boolean,
    onNameChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val isError = name.isNotEmpty() && !isValid
    OutlinedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text(stringResource("agents.view.workspace.clone.name")) },
        supportingText = if (isError) {
            { Text(stringResource("agents.view.workspace.clone.name.invalid")) }
        } else {
            null
        },
        isError = isError,
        enabled = !isRunning,
        singleLine = true,
        colors = AppColors.outlinedTextFieldColors(),
        modifier = Modifier.fillMaxWidth().submitOnEnter(onSubmit).testTag(GIT_CLONE_NAME_TEST_TAG),
    )
}

/** The string keys of [transport]'s chip, and of an example address that connects that way. */
private fun gitCloneTransportKey(transport: VcsCloneTransport): String = when (transport) {
    VcsCloneTransport.HTTPS -> "agents.view.workspace.clone.transport.https"
    VcsCloneTransport.SSH -> "agents.view.workspace.clone.transport.ssh"
}

private fun gitCloneUrlExampleKey(transport: VcsCloneTransport): String = when (transport) {
    VcsCloneTransport.HTTPS -> "agents.view.workspace.clone.url.placeholder.https"
    VcsCloneTransport.SSH -> "agents.view.workspace.clone.url.placeholder.ssh"
}

/** Runs [submit] on Enter and consumes the key; a field that does not submit lets the key through. */
private fun Modifier.submitOnEnter(submit: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val isEnter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
    if (isEnter) submit()
    isEnter
}

/** Why the clone gave no repository: git's message, which scrolls and can be copied, or why git did not run. */
@Composable
private fun gitCloneFailurePanel(failure: GitCloneFailure, folderName: String, urlExample: String) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(GIT_CLONE_FAILURE_TEST_TAG),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(modifier = Modifier.padding(start = Spacing.medium, top = Spacing.small, end = Spacing.small, bottom = Spacing.small)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                warningIcon(size = 18.dp)
                Text(text = stringResource("agents.view.workspace.clone.failed"), style = AppTextStyles.body)
            }
            when (failure) {
                is GitCloneFailure.Git -> gitWriteOutputText(failure.message, modifier = Modifier.padding(top = Spacing.small))

                is GitCloneFailure.Blocked -> Text(
                    text = gitCloneBlockText(failure.reason, folderName, urlExample),
                    style = AppTextStyles.body,
                    modifier = Modifier.padding(top = Spacing.small),
                )
            }
        }
    }
}

@Composable
private fun gitCloneBlockText(reason: VcsCloneBlock, folderName: String, urlExample: String): String = when (reason) {
    VcsCloneBlock.UNAVAILABLE -> stringResource("agents.view.workspace.clone.unavailable")
    VcsCloneBlock.INVALID_URL -> stringResource("agents.view.workspace.clone.url.invalid", urlExample)
    VcsCloneBlock.INVALID_FOLDER_NAME -> stringResource("agents.view.workspace.clone.name.invalid")
    VcsCloneBlock.FOLDER_EXISTS -> stringResource("agents.view.workspace.clone.exists", folderName)
}
