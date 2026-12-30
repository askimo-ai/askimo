/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.askimo.core.chat.domain.ChatDirective
import io.askimo.core.chat.domain.DirectiveScope
import io.askimo.core.chat.service.DirectiveImportResult
import io.askimo.core.util.TimeUtil
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.FileDialogUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun manageDirectivesDialog(
    directives: List<ChatDirective>,
    onDismiss: () -> Unit,
    onAdd: (name: String, content: String, applyToCurrent: Boolean) -> Unit,
    onUpdate: (id: String, newName: String, newContent: String) -> Unit,
    onDelete: (id: String) -> Unit,
    onExport: () -> String,
    onImport: (json: String) -> DirectiveImportResult,
    defaultDirectiveId: String? = null,
    onSetDefault: (id: String?) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var isNewDirectiveDialogVisible by remember { mutableStateOf(false) }
    var editingDirective by remember { mutableStateOf<ChatDirective?>(null) }
    var expandedDirectives by remember { mutableStateOf<Set<String>>(emptySet()) }
    var importResult by remember { mutableStateOf<DirectiveImportResult?>(null) }
    var hasImportError by remember { mutableStateOf(false) }

    val exportFilename = stringResource("directive.export.filename")
    val importErrorText = stringResource("directive.import.error")
    val importDialogTitle = stringResource("directive.import")

    if (isNewDirectiveDialogVisible) {
        newDirectiveDialog(
            onDismiss = { isNewDirectiveDialogVisible = false },
            onConfirm = { name, content, applyToCurrent ->
                onAdd(name, content, applyToCurrent)
                isNewDirectiveDialogVisible = false
            },
        )
    }

    editingDirective?.let { directive ->
        editDirectiveDialog(
            initialName = directive.name,
            initialContent = directive.content,
            onDismiss = { editingDirective = null },
            onConfirm = { newName, newContent ->
                onUpdate(directive.id, newName, newContent)
                editingDirective = null
            },
        )
    }

    AppComponents.scaffoldDialogLazyColumn(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        width = 900.dp,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = {
            Text(
                text = stringResource("directive.manage.title"),
            )
        },
        content = {
            // Directives list
            if (directives.isEmpty()) {
                item {
                    Text(
                        text = stringResource("directive.manage.empty"),
                        style = AppTextStyles.bodySecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                    )
                }
            } else {
                items(directives, key = { it.id }) { directive ->
                    val isExpanded = directive.id in expandedDirectives
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = AppColors.sidebarCardColors(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(Spacing.large),
                            verticalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            Icons.Outlined.Description,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(Spacing.small),
                                        )
                                    }
                                    Text(
                                        text = directive.name,
                                        style = AppTextStyles.sectionTitle,
                                    )
                                    if (directive.scope == DirectiveScope.TEAM) {
                                        AssistChip(
                                            onClick = {},
                                            label = {
                                                Text(
                                                    text = stringResource("directive.scope.team"),
                                                    style = AppTextStyles.hint,
                                                )
                                            },
                                            modifier = Modifier.height(24.dp),
                                            colors = AssistChipDefaults.assistChipColors(
                                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                                labelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                            ),
                                            border = AssistChipDefaults.assistChipBorder(
                                                enabled = true,
                                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                                            ),
                                        )
                                    }
                                }

                                if (directive.scope != DirectiveScope.TEAM) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                                        val isDefault = directive.id == defaultDirectiveId
                                        themedTooltip(
                                            text = if (isDefault) {
                                                stringResource("directive.default.unset")
                                            } else {
                                                stringResource("directive.default.set")
                                            },
                                        ) {
                                            IconButton(
                                                onClick = { onSetDefault(if (isDefault) null else directive.id) },
                                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                            ) {
                                                Icon(
                                                    if (isDefault) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                                    contentDescription = stringResource("directive.default.set"),
                                                    tint = if (isDefault) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        AppTextStyles.primaryContent
                                                    },
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { editingDirective = directive },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = stringResource("action.edit"), tint = AppTextStyles.primaryContent)
                                        }
                                        IconButton(
                                            onClick = { onDelete(directive.id) },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = stringResource("action.delete"), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                                Text(
                                    text = directive.content,
                                    style = AppTextStyles.bodySecondary,
                                    maxLines = if (isExpanded) Int.MAX_VALUE else 3,
                                    overflow = if (isExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                                )
                                if (directive.content.length > 120 || directive.content.lines().size > 3) {
                                    Text(
                                        text = if (isExpanded) stringResource("action.show.less") else stringResource("action.show.more"),
                                        style = AppTextStyles.hint,
                                        modifier = Modifier
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable {
                                                expandedDirectives = if (isExpanded) {
                                                    expandedDirectives - directive.id
                                                } else {
                                                    expandedDirectives + directive.id
                                                }
                                            },
                                    )
                                }
                                AssistChip(
                                    onClick = {},
                                    label = {
                                        Text(
                                            text = stringResource("directive.created", TimeUtil.formatDisplay(directive.createdAt)),
                                            style = AppTextStyles.hint,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(14.dp))
                                    },
                                    modifier = Modifier.height(28.dp),
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        leadingIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                    border = AssistChipDefaults.assistChipBorder(
                                        enabled = true,
                                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            // Import result / error banner
            val result = importResult
            if (result != null || hasImportError) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = if (hasImportError) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                        ),
                    ) {
                        Text(
                            text = if (hasImportError || result == null) {
                                importErrorText
                            } else {
                                stringResource(
                                    "directive.import.result",
                                    result.imported,
                                    result.renamed,
                                    result.skipped,
                                )
                            },
                            style = AppTextStyles.caption,
                            color = if (hasImportError) MaterialTheme.colorScheme.onErrorContainer else Color.Unspecified,
                            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
                        )
                    }
                }
            }
        },
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                primaryButton(onClick = { isNewDirectiveDialogVisible = true }) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource("directive.new.title"))
                }

                themedTooltip(text = stringResource("directive.import.tooltip")) {
                    secondaryButton(
                        onClick = {
                            importResult = null
                            hasImportError = false
                            scope.launch {
                                val path = FileDialogUtils.pickFilePath(
                                    title = importDialogTitle,
                                    extensions = listOf("json"),
                                )
                                if (path != null) {
                                    try {
                                        val json = withContext(Dispatchers.IO) {
                                            File(path).readText()
                                        }
                                        val result = withContext(Dispatchers.IO) { onImport(json) }
                                        importResult = result
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        hasImportError = true
                                    }
                                }
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(stringResource("directive.import"))
                    }
                }

                themedTooltip(text = stringResource("directive.export.tooltip")) {
                    secondaryButton(
                        onClick = {
                            scope.launch {
                                val targetFile = FileDialogUtils.pickSavePath(
                                    suggestedName = exportFilename,
                                    extension = "json",
                                )
                                if (targetFile != null) {
                                    withContext(Dispatchers.IO) {
                                        targetFile.writeText(onExport())
                                    }
                                }
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(stringResource("directive.export"))
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                secondaryButton(onClick = onDismiss) {
                    Text(stringResource("action.close"))
                }
            }
        },
    )
}
