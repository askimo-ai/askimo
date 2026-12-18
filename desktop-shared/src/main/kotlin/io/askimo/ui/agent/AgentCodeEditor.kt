/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalCodeFontFamily
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.CodeHighlighter
import io.askimo.ui.common.ui.filePreviewPane
import kotlinx.coroutines.launch
import java.io.File

private const val SYNTAX_HIGHLIGHT_MAX_CHARS = 128 * 1024
private const val UNDO_GROUPING_MILLIS = 700L
private const val UNDO_HISTORY_LIMIT = 50
private const val UNDO_HISTORY_MAX_CHARS = 1_000_000

@Composable
internal fun agentCodeEditor(
    path: String,
    displayName: String,
    session: AgentWorkspaceDocumentSession,
    modifier: Modifier = Modifier,
) {
    val document by session.state.collectAsState()

    when {
        !document.isLoaded -> Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }

        !document.isEditable -> filePreviewPane(
            path = path,
            displayName = displayName,
            onClose = null,
            modifier = modifier.fillMaxSize(),
        )

        else -> editableDocument(
            path = path,
            displayName = displayName,
            session = session,
            document = document,
            modifier = modifier,
        )
    }
}

private fun List<String>.appendSnapshot(snapshot: String): List<String> {
    val retained = mutableListOf<String>()
    var totalChars = 0
    for (entry in (this + snapshot).asReversed()) {
        if (retained.size == UNDO_HISTORY_LIMIT || totalChars + entry.length > UNDO_HISTORY_MAX_CHARS) break
        retained += entry
        totalChars += entry.length
    }
    return retained.asReversed()
}

@Composable
private fun editableDocument(
    path: String,
    displayName: String,
    session: AgentWorkspaceDocumentSession,
    document: AgentWorkspaceDocumentState,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    var editorValue by rememberSaveable(path, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(document.text))
    }
    var undoHistory by rememberSaveable(path) { mutableStateOf(emptyList<String>()) }
    var redoHistory by rememberSaveable(path) { mutableStateOf(emptyList<String>()) }
    var lastEditTime by remember(path) { mutableLongStateOf(0L) }

    LaunchedEffect(document.text, document.isLoaded) {
        if (document.isLoaded && editorValue.text != document.text) {
            editorValue = TextFieldValue(document.text, TextRange(document.text.length))
            undoHistory = emptyList()
            redoHistory = emptyList()
        }
    }

    fun applyHistory(text: String) {
        editorValue = TextFieldValue(text, TextRange(text.length))
        session.updateText(text)
        lastEditTime = 0L
    }

    fun undo() {
        if (undoHistory.isEmpty()) return
        val restored = undoHistory.last()
        undoHistory = undoHistory.dropLast(1)
        redoHistory = redoHistory.appendSnapshot(editorValue.text)
        applyHistory(restored)
    }

    fun redo() {
        if (redoHistory.isEmpty()) return
        val restored = redoHistory.last()
        redoHistory = redoHistory.dropLast(1)
        undoHistory = undoHistory.appendSnapshot(editorValue.text)
        applyHistory(restored)
    }

    val isDark = AppColors.isCodeBlockDark()
    val highlightTheme = if (isDark) CodeHighlighter.darkTheme() else CodeHighlighter.lightTheme()
    val codeFontFamily = LocalCodeFontFamily.current
    val language = File(path).extension.lowercase()
    val visualTransformation = remember(editorValue.text, language, highlightTheme, codeFontFamily) {
        val highlighted = if (editorValue.text.length <= SYNTAX_HIGHLIGHT_MAX_CHARS) {
            CodeHighlighter.highlight(editorValue.text, language, highlightTheme, codeFontFamily)
        } else {
            AnnotatedString(editorValue.text)
        }
        VisualTransformation { source ->
            val transformed = if (source.text == editorValue.text) highlighted else AnnotatedString(source.text)
            TransformedText(transformed, OffsetMapping.Identity)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = displayName,
                style = AppTextStyles.fieldLabel,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (document.isSaving) {
                Text(
                    text = stringResource("agents.editor.saving"),
                    style = AppTextStyles.hint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (document.hasExternalChanges) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AppColors.surfaceColor(AppColors.Elevation.EMPHASIS))
                    .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource("agents.editor.changed.on.disk"),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { scope.launch { session.reloadFromDisk() } }) {
                    Text(stringResource("agents.editor.reload"))
                }
                TextButton(onClick = { scope.launch { session.keepLocalChanges() } }) {
                    Text(stringResource("agents.editor.keep.mine"))
                }
            }
        }

        document.saveError?.let { error ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${stringResource("agents.editor.save.failed")} $error",
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { scope.launch { session.saveNow() } }) {
                    Text(stringResource("action.save"))
                }
            }
        }

        OutlinedTextField(
            value = editorValue,
            onValueChange = { value ->
                if (value.text != editorValue.text) {
                    val now = System.currentTimeMillis()
                    if (now - lastEditTime > UNDO_GROUPING_MILLIS) {
                        undoHistory = undoHistory.appendSnapshot(editorValue.text)
                    }
                    lastEditTime = now
                    redoHistory = emptyList()
                }
                editorValue = value
                session.updateText(value.text)
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(Spacing.small)
                .onPreviewKeyEvent { event ->
                    val hasShortcutModifier = event.isCtrlPressed || event.isMetaPressed
                    if (event.type != KeyEventType.KeyDown || !hasShortcutModifier) {
                        false
                    } else {
                        when {
                            event.key == Key.Z && event.isShiftPressed -> {
                                redo()
                                true
                            }

                            event.key == Key.Z -> {
                                undo()
                                true
                            }

                            event.key == Key.Y -> {
                                redo()
                                true
                            }

                            else -> false
                        }
                    }
                },
            textStyle = AppTextStyles.body.copy(
                fontFamily = codeFontFamily,
                color = AppColors.codeBlockContentColor(),
            ),
            visualTransformation = visualTransformation,
            maxLines = Int.MAX_VALUE,
            colors = AppColors.outlinedTextFieldColors(
                focusedBorderColor = AppColors.codeBlockBorderColor(),
                unfocusedBorderColor = AppColors.codeBlockBorderColor(),
                focusedTextColor = AppColors.codeBlockContentColor(),
                unfocusedTextColor = AppColors.codeBlockContentColor(),
                cursorColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}
