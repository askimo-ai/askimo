/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import kotlin.time.Duration.Companion.milliseconds

/**
 * Dialog for viewing text file contents.
 * Used as a fallback when system cannot open files with default applications.
 */
@Composable
fun fileViewerDialog(
    title: String = stringResource("file.viewer.title"),
    filePath: String,
    content: String,
    onDismiss: () -> Unit,
) {
    var isCopied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        AppComponents.scaffoldDialog(
            onDismissRequest = onDismiss,
            width = minOf(maxWidth * 0.95f, 1400.dp),
            maxHeightFraction = 0.9f,
            title = {
                Column {
                    Text(title)
                    Text(
                        text = filePath,
                        style = AppTextStyles.caption,
                        modifier = Modifier.padding(top = Spacing.extraSmall),
                    )
                }
            },
            actions = {
                secondaryButton(
                    onClick = {
                        scope.launch {
                            try {
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(content), null)
                                isCopied = true
                                delay(2000.milliseconds)
                                isCopied = false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // Ignore clipboard errors
                            }
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(Spacing.small))
                    Text(
                        if (isCopied) {
                            stringResource("file.viewer.copied")
                        } else {
                            stringResource("file.viewer.copy.clipboard")
                        },
                    )
                }
                Spacer(Modifier.weight(1f))
                primaryButton(onClick = onDismiss) {
                    Text(stringResource("file.viewer.dialog.close"))
                }
            },
        ) {
            SelectionContainer {
                Text(
                    text = content,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium)
                        .padding(Spacing.large),
                    style = AppTextStyles.editor,
                )
            }
        }
    }
}
