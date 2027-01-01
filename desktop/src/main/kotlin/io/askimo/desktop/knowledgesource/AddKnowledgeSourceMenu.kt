/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * The [label]ed button that adds knowledge sources: its menu picks folders or files with the system picker, or opens
 * the URL dialog, and [onAdd] gets the new sources.
 */
@Composable
fun addKnowledgeSourceMenu(label: String, onAdd: (List<KnowledgeSourceItem>) -> Unit) {
    var isMenuVisible by remember { mutableStateOf(false) }
    var isUrlInputDialogVisible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val browseFolderTitle = stringResource("project.new.dialog.folder.browse")
    val browseFileTitle = stringResource("project.new.dialog.file.browse")
    val sourceBrowser = remember(browseFolderTitle, browseFileTitle) {
        KnowledgeSourceBrowser(browseFolderTitle = browseFolderTitle, browseFileTitle = browseFileTitle)
    }

    Box {
        OutlinedButton(
            onClick = { isMenuVisible = true },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.small))
            Text(label)
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }

        AppComponents.dropdownMenu(
            expanded = isMenuVisible,
            onDismissRequest = { isMenuVisible = false },
        ) {
            KnowledgeSourceItem.availableTypes.forEachIndexed { index, typeInfo ->
                knowledgeSourceTypeItem(typeInfo) {
                    isMenuVisible = false
                    scope.launch {
                        val newSources = sourceBrowser.handleAddSource(typeInfo) { isUrlInputDialogVisible = true }
                        if (newSources.isNotEmpty()) onAdd(newSources)
                    }
                }
                if (index < KnowledgeSourceItem.availableTypes.lastIndex) {
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                }
            }
        }
    }

    if (isUrlInputDialogVisible) {
        urlInputDialog(
            onDismiss = { isUrlInputDialogVisible = false },
            onUrlAdded = { url ->
                onAdd(listOf(KnowledgeSourceItem.Url(id = UUID.randomUUID().toString(), url = url, isValid = validateUrl(url))))
            },
        )
    }
}

@Composable
private fun knowledgeSourceTypeItem(typeInfo: KnowledgeSourceItem.TypeInfo, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Icon(
            typeInfo.icon,
            contentDescription = null,
            tint = AppTextStyles.primaryContent,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = stringResource(typeInfo.typeLabelKey),
            style = AppTextStyles.body,
        )
    }
}
