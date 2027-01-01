/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.chat.domain.ChatDirective
import io.askimo.core.chat.domain.DirectiveScope
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedRichTooltip
import io.askimo.ui.session.manageDirectivesDialog
import io.askimo.ui.session.newDirectiveDialog
import org.koin.java.KoinJavaComponent

/** Directives offered by the directive chip, plus which of its popup and dialogs are open. */
internal class ChatInputDirectives(private val service: ChatDirectiveService) {
    var available by mutableStateOf<List<ChatDirective>>(emptyList())
        private set
    var defaultDirectiveId by mutableStateOf<String?>(null)
        private set
    var isPopupExpanded by mutableStateOf(false)
    var isNewDialogVisible by mutableStateOf(false)
    var isManageDialogVisible by mutableStateOf(false)

    fun load() {
        available = service.listAllDirectives()
        defaultDirectiveId = service.getGlobalDefaultDirectiveId()
    }

    /** Creates a directive and returns its id. */
    fun create(name: String, content: String): String {
        val id = service.createDirective(name, content).id
        available = service.listAllDirectives()
        return id
    }

    fun update(id: String, name: String, content: String) {
        service.updateDirective(id, name, content)
        available = service.listAllDirectives()
    }

    fun delete(id: String) {
        service.deleteDirective(id)
        available = service.listAllDirectives()
    }

    fun exportToJson(): String = service.exportToJson()

    fun importFromJson(json: String) = service.importFromJson(json).also { available = service.listAllDirectives() }

    fun setDefault(id: String?) {
        service.setGlobalDefaultDirectiveId(id)
        defaultDirectiveId = service.getGlobalDefaultDirectiveId()
    }
}

@Composable
internal fun rememberChatInputDirectives(): ChatInputDirectives = remember {
    ChatInputDirectives(KoinJavaComponent.get(ChatDirectiveService::class.java))
}

/**
 * Directive selector chip with an upward-opening popup.
 *
 * Shows the active directive name (or a generic label). The popup lists all directives
 * with toggle checkboxes, plus actions to create/manage them.
 */
@Composable
internal fun directiveChip(
    state: ChatInputDirectives,
    selectedDirective: String?,
    isLoading: Boolean,
    onToggleDirective: (String?) -> Unit,
) {
    val activeDirective = state.available.find { it.id == selectedDirective }
    val genericLabel = stringResource("chat.directive")

    Box {
        chipTooltip(
            details = activeDirective?.let { it.name to it.content },
            fallbackText = genericLabel,
            minWidth = 400.dp,
            maxWidth = 500.dp,
        ) {
            selectorChip(
                icon = Icons.Default.AutoAwesome,
                label = activeDirective?.name ?: genericLabel,
                contentDescription = genericLabel,
                isActive = selectedDirective != null,
                isLoading = isLoading,
                maxLabelWidth = 80.dp,
                onClick = { state.isPopupExpanded = true },
            )
        }

        if (state.isPopupExpanded) {
            directivePopup(state, selectedDirective, onToggleDirective)
        }
    }
}

@Composable
private fun directivePopup(state: ChatInputDirectives, selectedDirective: String?, onToggleDirective: (String?) -> Unit) {
    val uriHandler = LocalUriHandler.current
    val close = { state.isPopupExpanded = false }

    chipPopup(onDismissRequest = close, minWidth = 350.dp, maxWidth = 420.dp) {
        chipPopupHeader(title = stringResource("chat.directive")) {
            chipPopupHeaderAction(Icons.Default.Add, stringResource("chat.directive.new")) {
                state.isNewDialogVisible = true
                close()
            }
            chipPopupHeaderAction(Icons.Outlined.Settings, stringResource("chat.directive.manage")) {
                state.isManageDialogVisible = true
                close()
            }
            chipPopupHeaderAction(Icons.Outlined.Info, stringResource("chat.directive.learn.more")) {
                uriHandler.openUri("https://$DOMAIN/docs/desktop/directives/")
                close()
            }
        }

        chipPopupList(isEmpty = state.available.isEmpty(), emptyText = stringResource("chat.directive.empty")) {
            state.available.forEach { directive ->
                val isSelected = selectedDirective == directive.id
                directiveRow(directive, isSelected) { onToggleDirective(if (isSelected) null else directive.id) }
            }
        }
    }
}

@Composable
private fun directiveRow(directive: ChatDirective, isSelected: Boolean, onToggle: () -> Unit) {
    themedRichTooltip(
        placement = TooltipPlacement.RIGHT,
        tooltipContent = { namedContentTooltip(directive.name, directive.content, minWidth = 350.dp, maxWidth = 420.dp) },
    ) {
        checkboxListRow(label = directive.name, isSelected = isSelected, onToggle = onToggle) {
            if (directive.scope == DirectiveScope.TEAM) {
                Spacer(modifier = Modifier.width(Spacing.extraSmall))
                teamScopeBadge()
            }
        }
    }
}

@Composable
private fun teamScopeBadge() {
    Surface(shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.tertiaryContainer) {
        Text(
            text = stringResource("directive.scope.team"),
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
        )
    }
}

/** The new-directive and manage-directives dialogs, opened from the directive chip's popup. */
@Composable
internal fun directiveDialogs(state: ChatInputDirectives, selectedDirective: String?, onToggleDirective: (String?) -> Unit) {
    if (state.isNewDialogVisible) {
        newDirectiveDialog(
            onDismiss = { state.isNewDialogVisible = false },
            onConfirm = { name, content, applyToCurrent ->
                val id = state.create(name, content)
                if (applyToCurrent) onToggleDirective(id)
                state.isNewDialogVisible = false
            },
        )
    }

    if (state.isManageDialogVisible) {
        manageDirectivesDialog(
            directives = state.available,
            onDismiss = { state.isManageDialogVisible = false },
            onAdd = { name, content, applyToCurrent ->
                val id = state.create(name, content)
                if (applyToCurrent) onToggleDirective(id)
            },
            onUpdate = state::update,
            onDelete = { id ->
                state.delete(id)
                if (selectedDirective == id) onToggleDirective(null)
            },
            onExport = state::exportToJson,
            onImport = state::importFromJson,
            defaultDirectiveId = state.defaultDirectiveId,
            onSetDefault = state::setDefault,
        )
    }
}
