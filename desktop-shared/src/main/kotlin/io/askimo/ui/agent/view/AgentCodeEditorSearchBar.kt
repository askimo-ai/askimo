/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.model.EditorSearchResults
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

private val SEARCH_BAR_BUTTON_SIZE = 28.dp
private val SEARCH_BAR_ICON_SIZE = 18.dp

/** The editor's find bar, with an optional replace row, shown above the text. */
@Composable
internal fun editorSearchBar(editor: AgentEditorController) {
    val state = editor.state
    val view = state.view
    // Both fields share one weighted column, so they always have the same width.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(AppColors.surfaceColor(AppColors.Elevation.RAISED))
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        replaceToggleButton(isReplaceVisible = state.isReplaceVisible, onClick = editor::toggleReplace)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            editorSearchField(
                state = state.searchQueryState,
                placeholder = stringResource("agents.editor.search.placeholder"),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(view.searchFocusRequester)
                    .onFocusChanged { view.isSearchFieldFocused = it.isFocused }
                    .testTag("agent-editor-search-query"),
            )
            if (state.isReplaceVisible) {
                editorSearchField(
                    state = state.replaceTextState,
                    placeholder = stringResource("agents.editor.replace.placeholder"),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(view.replaceFocusRequester)
                        .onFocusChanged { view.isReplaceFieldFocused = it.isFocused }
                        .testTag("agent-editor-replace-query"),
                )
            }
        }
        // Each control row takes the height of the field beside it.
        Column(
            modifier = Modifier.fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            searchControlsRow(editor)
            if (state.isReplaceVisible) replaceButtonsRow(editor)
        }
    }
}

@Composable
private fun replaceToggleButton(isReplaceVisible: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand).testTag("agent-editor-replace-toggle"),
    ) {
        Icon(
            if (isReplaceVisible) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = stringResource(
                if (isReplaceVisible) "agents.editor.replace.hide" else "agents.editor.replace.show",
            ),
            modifier = Modifier.size(SEARCH_BAR_ICON_SIZE),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColumnScope.searchControlsRow(editor: AgentEditorController) {
    val state = editor.state
    val hasMatches = editor.searchResults.matches.isNotEmpty()
    Row(
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = searchResultCountText(state.searchQuery, editor.searchResults, editor.activeSearchMatchIndex),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        caseSensitiveButton(isSelected = state.isSearchCaseSensitive, onClick = editor::toggleCaseSensitive)
        searchBarIconButton(
            icon = Icons.Default.KeyboardArrowUp,
            description = stringResource("shortcut.previous.search.result"),
            isEnabled = hasMatches,
        ) { editor.navigateSearch(-1) }
        searchBarIconButton(
            icon = Icons.Default.KeyboardArrowDown,
            description = stringResource("shortcut.next.search.result"),
            isEnabled = hasMatches,
        ) { editor.navigateSearch(1) }
        searchBarIconButton(
            icon = Icons.Default.Close,
            description = stringResource("shortcut.close.search"),
            onClick = editor::closeSearch,
        )
    }
}

@Composable
private fun searchResultCountText(query: String, results: EditorSearchResults, activeIndex: Int): String = when {
    query.isEmpty() -> ""

    results.matches.isEmpty() -> stringResource("agents.editor.search.no.results")

    else -> stringResource(
        "agents.editor.search.result.count",
        activeIndex + 1,
        "${results.matches.size}${if (results.isCapped) "+" else ""}",
    )
}

@Composable
private fun caseSensitiveButton(isSelected: Boolean, onClick: () -> Unit) {
    val caseSensitiveLabel = stringResource("agents.editor.search.case.sensitive")
    val background = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand).background(
            background,
            MaterialTheme.shapes.small,
        ).semantics {
            contentDescription = caseSensitiveLabel
            selected = isSelected
        },
    ) {
        Text(
            text = "Aa",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = AppTextStyles.caption,
        )
    }
}

@Composable
private fun searchBarIconButton(
    icon: ImageVector,
    description: String,
    isEnabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = isEnabled,
        modifier = Modifier.size(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(SEARCH_BAR_ICON_SIZE))
    }
}

@Composable
private fun ColumnScope.replaceButtonsRow(editor: AgentEditorController) {
    val hasMatches = editor.searchResults.matches.isNotEmpty()
    Row(
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        replaceButton("agents.editor.replace.one", "agent-editor-replace-one", hasMatches, editor::replaceCurrentMatch)
        replaceButton("agents.editor.replace.all", "agent-editor-replace-all", hasMatches, editor::replaceAllMatches)
    }
}

@Composable
private fun replaceButton(labelKey: String, testTag: String, isEnabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = isEnabled,
        modifier = Modifier.height(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand).testTag(testTag),
        contentPadding = PaddingValues(horizontal = Spacing.small),
    ) {
        Text(stringResource(labelKey))
    }
}

/** A single-line outlined field, shorter than Material's 56dp OutlinedTextField, for the search bar. */
@Composable
private fun editorSearchField(
    state: TextFieldState,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val colors = AppColors.outlinedTextFieldColors()
    BasicTextField(
        state = state,
        modifier = modifier,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = AppTextStyles.body.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(colors.cursorColor),
        interactionSource = interactionSource,
        decorator = OutlinedTextFieldDefaults.decorator(
            state = state,
            enabled = true,
            lineLimits = TextFieldLineLimits.SingleLine,
            outputTransformation = null,
            interactionSource = interactionSource,
            placeholder = { Text(placeholder, style = AppTextStyles.body) },
            colors = colors,
            contentPadding = PaddingValues(horizontal = Spacing.small, vertical = 6.dp),
            container = {
                OutlinedTextFieldDefaults.Container(
                    enabled = true,
                    isError = false,
                    interactionSource = interactionSource,
                    colors = colors,
                )
            },
        ),
    )
}
