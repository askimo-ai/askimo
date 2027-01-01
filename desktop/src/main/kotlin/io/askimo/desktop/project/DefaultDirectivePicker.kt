/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import io.askimo.core.chat.domain.ChatDirective
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.db.DatabaseManager
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A project's default directive: "None" or one of the saved directives. [onSelect] gets the chosen ID. */
@Composable
internal fun defaultDirectivePicker(selectedId: String?, onSelect: (String?) -> Unit) {
    val directiveService = remember { ChatDirectiveService(repository = DatabaseManager.getInstance().getChatDirectiveRepository()) }
    var directives by remember { mutableStateOf<List<ChatDirective>>(emptyList()) }
    var isMenuVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        directives = withContext(Dispatchers.IO) { directiveService.listAllDirectives() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(
            text = stringResource("project.dialog.defaultDirective.label"),
            style = AppTextStyles.body,
        )

        Box {
            val noneLabel = stringResource("project.dialog.defaultDirective.none")
            OutlinedButton(
                onClick = { isMenuVisible = true },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(directives.find { it.id == selectedId }?.name ?: noneLabel, overflow = TextOverflow.Ellipsis, maxLines = 1)
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }

            AppComponents.dropdownMenu(
                expanded = isMenuVisible,
                onDismissRequest = { isMenuVisible = false },
            ) {
                directiveMenuItem(noneLabel) {
                    isMenuVisible = false
                    onSelect(null)
                }
                directives.forEach { directive ->
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                    directiveMenuItem(directive.name) {
                        isMenuVisible = false
                        onSelect(directive.id)
                    }
                }
            }
        }
    }
}

@Composable
private fun directiveMenuItem(name: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
    ) {
        Text(name, style = AppTextStyles.body, overflow = TextOverflow.Ellipsis, maxLines = 1)
    }
}
