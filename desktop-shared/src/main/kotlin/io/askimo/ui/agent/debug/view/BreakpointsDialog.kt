/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.view

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.askimo.core.debug.Breakpoint
import io.askimo.ui.agent.debug.model.BreakpointEntry
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.debug.state.rememberBreakpointLineTexts
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText
import io.askimo.ui.common.ui.themedTooltip
import java.nio.file.Path

internal const val BREAKPOINTS_REMOVE_ALL_TEST_TAG = "breakpoints-remove-all"

/** Tags the row of the file at [path] relative to the workspace, whose checkbox turns all its breakpoints on or off. */
internal fun breakpointFileTestTag(path: String) = "breakpoints-file-$path"

/** Tags the row of the breakpoint on [line] of the file at [path] relative to the workspace. */
internal fun breakpointRowTestTag(path: String, line: Int) = "breakpoints-row-$path:$line"

/**
 * The breakpoints of the workspace at [workspaceRoot], by file, from [store]. Each can be turned on or off, a whole file
 * at once, or removed, and the change applies at once, also to a running program; Remove All asks first. Clicking a
 * breakpoint's line calls [onOpen] to show it in the editor.
 */
@Composable
fun breakpointsDialog(
    store: BreakpointStore,
    workspaceRoot: Path,
    onOpen: (Breakpoint) -> Unit,
    onDismiss: () -> Unit,
) {
    val entries by store.entries.collectAsState()
    val breakpoints = remember(entries) { entries.map { it.breakpoint } }
    breakpointsDialog(
        entries = entries,
        workspaceRoot = workspaceRoot,
        lineTexts = rememberBreakpointLineTexts(breakpoints),
        onSetEnabled = store::setEnabled,
        onRemove = store::remove,
        onRemoveAll = store::removeAll,
        onOpen = onOpen,
        onDismiss = onDismiss,
    )
}

/** [breakpointsDialog] for [entries], showing each breakpoint's code from [lineTexts]. */
@Composable
internal fun breakpointsDialog(
    entries: List<BreakpointEntry>,
    workspaceRoot: Path,
    lineTexts: Map<Breakpoint, String>,
    onSetEnabled: (targets: List<Breakpoint>, isEnabled: Boolean) -> Unit,
    onRemove: (targets: List<Breakpoint>) -> Unit,
    onRemoveAll: () -> Unit,
    onOpen: (Breakpoint) -> Unit,
    onDismiss: () -> Unit,
) {
    var isConfirmingRemoveAll by remember { mutableStateOf(false) }
    val files = remember(entries, workspaceRoot) {
        val root = workspaceRoot.toAbsolutePath().normalize()
        entries.groupBy { it.breakpoint.path }.map { (path, inFile) -> root.relativize(path).joinToString("/") to inFile }
    }
    AppComponents.scaffoldDialogLazyColumn(
        onDismissRequest = onDismiss,
        width = 640.dp,
        modifier = Modifier.heightIn(min = 320.dp, max = 600.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        itemSpacing = 0.dp,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                Text(stringResource("debug.breakpoints.title"))
                Text(stringResource("debug.breakpoints.hint"), style = AppTextStyles.caption)
            }
        },
        content = {
            if (files.isEmpty()) {
                item {
                    Text(
                        text = stringResource("debug.breakpoints.empty"),
                        style = AppTextStyles.bodySecondary,
                        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.extraLarge),
                    )
                }
            }
            for ((path, inFile) in files) {
                item(key = "file:$path") {
                    breakpointFileRow(path, inFile) { isEnabled -> onSetEnabled(inFile.map { it.breakpoint }, isEnabled) }
                }
                items(inFile, key = { "line:$path:${it.breakpoint.line}" }) { entry ->
                    breakpointRow(
                        path = path,
                        entry = entry,
                        code = lineTexts[entry.breakpoint],
                        onSetEnabled = { isEnabled -> onSetEnabled(listOf(entry.breakpoint), isEnabled) },
                        onOpen = { onOpen(entry.breakpoint) },
                        onRemove = { onRemove(listOf(entry.breakpoint)) },
                    )
                }
            }
        },
        actions = {
            secondaryButton(
                onClick = { isConfirmingRemoveAll = true },
                enabled = entries.isNotEmpty(),
                modifier = Modifier.testTag(BREAKPOINTS_REMOVE_ALL_TEST_TAG),
            ) {
                Text(stringResource("debug.breakpoints.removeAll"))
            }
            Spacer(modifier = Modifier.weight(1f))
            primaryButton(onClick = onDismiss) {
                Text(stringResource("action.done"))
            }
        },
    )
    if (isConfirmingRemoveAll) {
        removeAllBreakpointsDialog(
            count = entries.size,
            onConfirm = {
                isConfirmingRemoveAll = false
                onRemoveAll()
            },
            onDismiss = { isConfirmingRemoveAll = false },
        )
    }
}

/** A file's relative [path], with a checkbox that is on when all its breakpoints are, and turns them all on or off. */
@Composable
private fun breakpointFileRow(path: String, entries: List<BreakpointEntry>, onSetEnabled: (Boolean) -> Unit) {
    val state = when {
        entries.all { it.isEnabled } -> ToggleableState.On
        entries.none { it.isEnabled } -> ToggleableState.Off
        else -> ToggleableState.Indeterminate
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.small)
            .triStateToggleable(state = state, role = Role.Checkbox, onClick = { onSetEnabled(state != ToggleableState.On) })
            .pointerHoverIcon(PointerIcon.Hand)
            .testTag(breakpointFileTestTag(path)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        TriStateCheckbox(state = state, onClick = null)
        overflowTooltipText(
            text = path,
            style = AppTextStyles.itemTitle,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** A breakpoint: its checkbox, its line and [code], which open it in the editor, and a button that removes it. */
@Composable
private fun breakpointRow(
    path: String,
    entry: BreakpointEntry,
    code: String?,
    onSetEnabled: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val line = entry.breakpoint.line
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.large)
            .testTag(breakpointRowTestTag(path, line)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Checkbox(
            checked = entry.isEnabled,
            onCheckedChange = onSetEnabled,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(MaterialTheme.shapes.small)
                .clickable(onClick = onOpen)
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            Text(stringResource("debug.breakpoints.line", line), style = AppTextStyles.body)
            if (!code.isNullOrEmpty()) {
                overflowTooltipText(text = code, style = AppTextStyles.codeSecondary, modifier = Modifier.weight(1f))
            }
        }
        val removeLabel = stringResource("debug.breakpoints.remove")
        themedTooltip(removeLabel) {
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = removeLabel,
                    tint = AppTextStyles.secondaryContent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun removeAllBreakpointsDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("debug.breakpoints.removeAll.title")) },
        text = { Text(stringResource("debug.breakpoints.removeAll.message", count), style = AppTextStyles.body) },
        dismissButton = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("action.cancel"))
            }
        },
        confirmButton = {
            dangerButton(onClick = onConfirm) {
                Text(stringResource("debug.breakpoints.removeAll"))
            }
        },
    )
}
