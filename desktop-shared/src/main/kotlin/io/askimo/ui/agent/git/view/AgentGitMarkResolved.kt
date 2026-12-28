/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.git.action.GitWriteAction
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The tags of the Conflicts rows' ✓ buttons end with the path, as in `gitMarkResolved-src/a.txt`. */
internal const val GIT_MARK_RESOLVED_TEST_TAG = "gitMarkResolved"
internal const val GIT_MARK_RESOLVED_CONFIRM_TEST_TAG = "gitMarkResolvedConfirm"

/**
 * **Mark Resolved** on a Conflicts row (R18): saves the open documents, looks for conflict markers, and runs it, or
 * first asks while the file still has some ([confirming]). [block] disables it with the reason, as for the other writes.
 */
@Stable
internal class GitMarkResolvedFlow(
    private val writes: GitWriteCoordinator,
    private val scope: CoroutineScope,
    private val blockOf: () -> GitWriteBlock?,
) {
    val block: GitWriteBlock? get() = blockOf()

    /** The repository-relative path that still has conflict markers, waiting for Mark Resolved Anyway. */
    var confirming by mutableStateOf<String?>(null)
        private set

    private var checking: Job? = null

    fun request(path: String) {
        if (block != null || checking?.isActive == true) return
        checking = scope.launch {
            if (writes.hasConflictMarkers(path)) confirming = path else writes.markResolved(path)
        }
    }

    fun confirm() {
        val path = confirming ?: return
        confirming = null
        writes.markResolved(path)
    }

    fun dismiss() {
        confirming = null
    }
}

/** The ✓ button of a Conflicts row at [path], shown on hover and on the selected row. */
@Composable
internal fun gitMarkResolvedButton(flow: GitMarkResolvedFlow, path: String) {
    val block = flow.block
    val isEnabled = block == null
    val label = stringResource(GitWriteAction.MARK_RESOLVED.labelKey)
    themedTooltip(text = block?.let { stringResource(it.messageKey) } ?: label, placement = TooltipPlacement.RIGHT) {
        IconButton(
            onClick = { flow.request(path) },
            enabled = isEnabled,
            modifier = Modifier
                .size(24.dp)
                .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
                .testTag("$GIT_MARK_RESOLVED_TEST_TAG-$path"),
        ) {
            Icon(
                Icons.Default.Check,
                contentDescription = label,
                tint = if (isEnabled) AppColors.categoricalColors(AppColors.CategoricalHue.GREEN).fill else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** The right-click menu of a Conflicts row at [path]: Mark Resolved, disabled with the reason while [GitMarkResolvedFlow.block] applies. */
@Composable
internal fun gitMarkResolvedMenuEntries(flow: GitMarkResolvedFlow, path: String): List<AppContextMenuItem> {
    val block = flow.block
    return listOf(
        AppContextMenuItem(
            label = stringResource(GitWriteAction.MARK_RESOLVED.labelKey),
            icon = Icons.Default.Check,
            enabled = block == null,
            description = block?.let { stringResource(it.messageKey) },
            onClick = { flow.request(path) },
        ),
    )
}

/** Asks before marking a file resolved that still has conflict markers: git would record them in it. */
@Composable
internal fun gitMarkResolvedConfirmation(flow: GitMarkResolvedFlow) {
    val path = flow.confirming ?: return
    val isEnabled = flow.block == null
    AppComponents.alertDialog(
        onDismissRequest = flow::dismiss,
        title = { Text(stringResource("agents.workspace.gitRepo.markResolved.markers", path)) },
        text = { Text(text = stringResource("agents.workspace.gitRepo.markResolved.markers.text"), style = AppTextStyles.body) },
        confirmButton = {
            primaryButton(
                onClick = flow::confirm,
                enabled = isEnabled,
                modifier = Modifier
                    .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
                    .testTag(GIT_MARK_RESOLVED_CONFIRM_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.markResolved.anyway")) }
        },
        dismissButton = {
            secondaryButton(onClick = flow::dismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}
