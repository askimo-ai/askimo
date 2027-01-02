/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.dialog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.linkifyUrls

private const val MESSAGE_COLLAPSED_MAX_LINES = 4

@Composable
fun errorDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    linkText: String? = null,
    linkUrl: String? = null,
    details: String? = null,
    actionLabel: String? = null,
    action: (() -> Unit)? = null,
) {
    val linkColor = MaterialTheme.colorScheme.onSurface
    var isDetailsVisible by remember { mutableStateOf(false) }
    var isMessageExpanded by remember { mutableStateOf(false) }

    // Collapse long messages at 4 lines; user can expand to see the full text
    val isMessageLong = message.lines().size > MESSAGE_COLLAPSED_MAX_LINES ||
        message.length > 300

    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.width(800.dp),
        title = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "Error",
                    tint = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = title,
                )
            }
        },
        text = {
            errorDialogContent(
                message = message,
                linkText = linkText,
                linkUrl = linkUrl,
                linkColor = linkColor,
                details = details,
                isMessageLong = isMessageLong,
                isMessageExpanded = isMessageExpanded,
                isDetailsVisible = isDetailsVisible,
                onToggleMessage = { isMessageExpanded = !isMessageExpanded },
                onToggleDetails = { isDetailsVisible = !isDetailsVisible },
            )
        },
        confirmButton = {
            errorDialogActions(actionLabel, action, onDismiss)
        },
    )
}

@Composable
private fun errorDialogContent(
    message: String,
    linkText: String?,
    linkUrl: String?,
    linkColor: Color,
    details: String?,
    isMessageLong: Boolean,
    isMessageExpanded: Boolean,
    isDetailsVisible: Boolean,
    onToggleMessage: () -> Unit,
    onToggleDetails: () -> Unit,
) {
    SelectionContainer {
        Column(
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
            modifier = Modifier.padding(vertical = Spacing.small),
        ) {
            errorDialogMessage(message, linkText, linkUrl, linkColor, isMessageLong, isMessageExpanded, onToggleMessage)
            if (details != null) {
                errorDialogDetails(details, isDetailsVisible, onToggleDetails)
            }
        }
    }
}

@Composable
private fun errorDialogMessage(
    message: String,
    linkText: String?,
    linkUrl: String?,
    linkColor: Color,
    isMessageLong: Boolean,
    isMessageExpanded: Boolean,
    onToggle: () -> Unit,
) {
    if (linkText != null && linkUrl != null) {
        errorMessageText(explicitLinkMessage(message, linkText, linkUrl, linkColor), isMessageLong, isMessageExpanded)
    } else {
        errorMessageText(linkifyUrls(message, linkColor), isMessageLong, isMessageExpanded)
    }
    if (isMessageLong) {
        DisableSelection {
            Text(
                text = if (isMessageExpanded) stringResource("action.show.less") else stringResource("action.show.more"),
                style = AppTextStyles.fieldLabel,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable(onClick = onToggle)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(top = Spacing.extraSmall),
            )
        }
    }
}

private fun explicitLinkMessage(message: String, linkText: String, linkUrl: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    append(message)
    append("\n\n")
    withLink(
        LinkAnnotation.Url(
            url = linkUrl,
            styles = TextLinkStyles(
                style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
            ),
        ),
    ) {
        append(linkText)
    }
}

@Composable
private fun errorMessageText(message: AnnotatedString, isMessageLong: Boolean, isMessageExpanded: Boolean) {
    Text(
        text = message,
        style = AppTextStyles.body,
        maxLines = if (isMessageExpanded || !isMessageLong) Int.MAX_VALUE else MESSAGE_COLLAPSED_MAX_LINES,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isMessageExpanded) {
                    Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())
                } else {
                    Modifier
                },
            )
            .pointerHoverIcon(PointerIcon.Hand),
    )
}

@Composable
private fun errorDialogDetails(details: String, isDetailsVisible: Boolean, onToggle: () -> Unit) {
    DisableSelection {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(top = Spacing.extraSmall),
        ) {
            Icon(
                imageVector = if (isDetailsVisible) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = AppTextStyles.secondaryContent,
            )
            Text(
                text = if (isDetailsVisible) "Hide details" else "Show details",
                style = AppTextStyles.fieldLabel,
            )
        }
    }
    if (isDetailsVisible) {
        Text(
            text = details,
            style = AppTextStyles.codeSecondary,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp)
                .verticalScroll(rememberScrollState())
                .padding(Spacing.small),
        )
    }
}

@Composable
private fun errorDialogActions(actionLabel: String?, action: (() -> Unit)?, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small, Alignment.End),
    ) {
        if (actionLabel != null && action != null) {
            secondaryButton(onClick = {
                onDismiss()
                action()
            }) {
                Text(actionLabel)
            }
        }
        primaryButton(onClick = onDismiss) {
            Text(stringResource("action.ok"))
        }
    }
}
