/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.format.model.FormatFailure
import io.askimo.ui.agent.format.model.FormatProblemKind
import io.askimo.ui.agent.format.model.FormatResult
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

private val CLOSE_BUTTON_SIZE = 28.dp
private val CLOSE_ICON_SIZE = 18.dp

/** Why Format Document left the text unchanged, with Go to Line for a problem at a known place. */
@Composable
internal fun formatProblemBar(
    failure: FormatFailure,
    onGoToLine: (FormatResult.Problem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("agent-editor-format-problem")
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatFailureMessage(failure),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        if (failure is FormatResult.Problem) {
            TextButton(
                onClick = { onGoToLine(failure) },
                modifier = Modifier.testTag("agent-editor-format-go-to-line"),
            ) {
                Text(stringResource("agents.editor.format.go.to.line"))
            }
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(CLOSE_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource("action.close"),
                modifier = Modifier.size(CLOSE_ICON_SIZE),
            )
        }
    }
}

@Composable
private fun formatFailureMessage(failure: FormatFailure): String = when (failure) {
    // Line and column go in as text so MessageFormat doesn't group digits (1,234).
    is FormatResult.Problem -> stringResource(
        "agents.editor.format.failed",
        failure.line.toString(),
        failure.column.toString(),
        formatProblemDescription(failure.kind, failure.detail.orEmpty()),
    )

    FormatResult.Unsafe -> stringResource("agents.editor.format.unsafe")
}

@Composable
private fun formatProblemDescription(kind: FormatProblemKind, detail: String): String = when (kind) {
    FormatProblemKind.UNEXPECTED -> stringResource("agents.editor.format.error.unexpected", detail)
    FormatProblemKind.UNEXPECTED_END -> stringResource("agents.editor.format.error.unexpected.end")
    FormatProblemKind.UNCLOSED_STRING -> stringResource("agents.editor.format.error.unclosed.string")
    FormatProblemKind.UNCLOSED_COMMENT -> stringResource("agents.editor.format.error.unclosed.comment")
    FormatProblemKind.INVALID_NUMBER -> stringResource("agents.editor.format.error.invalid.number", detail)
    FormatProblemKind.INVALID_ESCAPE -> stringResource("agents.editor.format.error.invalid.escape", detail)
    FormatProblemKind.UNCLOSED_BRACKET -> stringResource("agents.editor.format.error.unclosed.bracket", detail)
}
