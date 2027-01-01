/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.common.model.QuickOpenFileResult
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.ui.overflowTooltipText
import java.io.File

/** Quick Open: picking a file opens it in the editor and closes the dialog (the caller decides). */
@Composable
internal fun agentQuickFileOpenDialog(
    workDir: File,
    recentPaths: List<String>,
    onDismiss: () -> Unit,
    onOpenFile: (File) -> Unit,
    modifier: Modifier = Modifier,
) {
    agentFilePickerDialog(
        workDir = workDir,
        recentPaths = recentPaths,
        title = "${stringResource("agents.quick.open.title")} · ${KeyMapManager.AppShortcut.OPEN_AGENT_FILE.getDisplayString()}",
        onDismiss = onDismiss,
        onPickFile = onOpenFile,
        modifier = modifier,
    )
}

/**
 * Fuzzy workspace file finder shared by Quick Open and file attachment.
 *
 * With [checkedPaths] == null every pick is a one-shot action. With a non-null set the dialog is a
 * multi-select: rows whose normalized absolute path is in [checkedPaths] show a check mark, and
 * [onPickFile] toggles a file while the dialog stays open.
 */
@Composable
internal fun agentFilePickerDialog(
    workDir: File,
    recentPaths: List<String>,
    title: String,
    onDismiss: () -> Unit,
    onPickFile: (File) -> Unit,
    modifier: Modifier = Modifier,
    checkedPaths: Set<String>? = null,
) {
    val state = remember(workDir) { AgentFilePickerState(workDir) }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    LaunchedEffect(workDir) { state.scan() }
    LaunchedEffect(state.files, state.query, recentPaths, workDir) { state.rank(recentPaths) }
    val messages = AgentFilePickerMessages(
        scanning = stringResource("agents.quick.open.scanning"),
        scanFailed = stringResource("agents.quick.open.error"),
        noResults = stringResource("agents.quick.open.noResults"),
    )
    LaunchedEffect(state.query, state.files) { state.resetSelection() }
    LaunchedEffect(state.selectedIndex, state.results.size) {
        state.scrollTarget?.let { listState.animateScrollToItem(it) }
    }

    AppComponents.scaffoldDialogLazyColumn(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        width = 620.dp,
        maxHeightFraction = 0.7f,
        listState = listState,
        itemSpacing = 0.dp,
        title = { Text(text = title) },
        modifier = modifier,
        stickyHeader = { agentFilePickerSearchField(state, focusRequester, onPickFile, onDismiss) },
        content = { agentFilePickerContent(state, messages, checkedPaths, onPickFile) },
    )
}

private class AgentFilePickerMessages(
    val scanning: String,
    val scanFailed: String,
    val noResults: String,
)

@Composable
private fun agentFilePickerSearchField(
    state: AgentFilePickerState,
    focusRequester: FocusRequester,
    onPickFile: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    OutlinedTextField(
        value = state.queryValue,
        onValueChange = state::updateQuery,
        placeholder = { Text(stringResource("agents.quick.open.placeholder")) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        singleLine = true,
        colors = AppColors.outlinedTextFieldColors(),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequesterAutoFocus(focusRequester)
            // Before the text field, which would otherwise consume the arrow keys to move its cursor.
            .onImeAwarePreviewKeyEvent(state.queryValue.composition) { event ->
                event.type == KeyEventType.KeyDown && state.onKeyDown(event.key, onPickFile, onDismiss)
            },
    )
}

private fun LazyListScope.agentFilePickerContent(
    state: AgentFilePickerState,
    messages: AgentFilePickerMessages,
    checkedPaths: Set<String>?,
    onPickFile: (File) -> Unit,
) {
    when (state.content) {
        AgentFilePickerContent.LOADING -> quickOpenMessage(messages.scanning)

        AgentFilePickerContent.FAILED -> quickOpenMessage(messages.scanFailed)

        AgentFilePickerContent.EMPTY -> quickOpenMessage(messages.noResults)

        AgentFilePickerContent.RESULTS -> items(state.results.size) { index ->
            val result = state.results[index]
            agentFilePickerRow(
                result = result,
                query = state.query,
                isSelected = index == state.selectedIndex,
                isChecked = isFilePickerChecked(checkedPaths, result.file),
                onClick = { onPickFile(result.file) },
            )
        }
    }
}

@Composable
private fun agentFilePickerRow(
    result: QuickOpenFileResult,
    query: String,
    isSelected: Boolean,
    isChecked: Boolean,
    onClick: () -> Unit,
) {
    val background = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(background)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            fileTypeIcon(fileName = result.file.name, size = 16.dp)
            agentFilePickerRowLabels(
                name = result.file.name,
                folder = filePickerFolder(result.relativePath),
                query = query,
                isSelected = isSelected,
                modifier = Modifier.weight(1f),
            )
            if (isChecked) agentFilePickerCheckMark()
        }
    }
}

@Composable
private fun agentFilePickerRowLabels(
    name: String,
    folder: String,
    query: String,
    isSelected: Boolean,
    modifier: Modifier,
) {
    val fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
    Column(modifier = modifier) {
        Text(
            text = highlightFuzzyMatches(name, query),
            style = AppTextStyles.body,
            fontWeight = fontWeight,
        )
        if (folder.isNotEmpty()) {
            overflowTooltipText(
                text = highlightFuzzyMatches(folder, query),
                style = AppTextStyles.caption,
                color = AppTextStyles.secondaryContent,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun agentFilePickerCheckMark() {
    Icon(
        imageVector = Icons.Default.Check,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
        tint = MaterialTheme.colorScheme.primary,
    )
}

private fun LazyListScope.quickOpenMessage(message: String) {
    item {
        Box(
            modifier = Modifier.fillMaxWidth().height(100.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = message, style = AppTextStyles.bodySecondary)
        }
    }
}

@Composable
private fun highlightFuzzyMatches(text: String, query: String): AnnotatedString {
    val matches = fuzzyMatchIndices(text, query)
    return buildAnnotatedString {
        append(text)
        matches.forEach { index ->
            addStyle(
                SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold),
                index,
                index + 1,
            )
        }
    }
}
