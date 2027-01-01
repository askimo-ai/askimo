/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.chat.domain.ResourceCollection
import io.askimo.core.chat.service.ResourceCollectionService
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexStatus
import io.askimo.ui.common.components.indexStatusIcon
import io.askimo.ui.common.components.indexStatusLabel
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.java.KoinJavaComponent

/** Resource collections offered by the collections chip, and whether its popup is open. */
internal class ChatInputResourceCollections {
    var available by mutableStateOf<List<ResourceCollection>>(emptyList())
    var isPopupExpanded by mutableStateOf(false)
}

/**
 * Loads the collections once, and again each time the popup opens so collections created or
 * edited elsewhere (e.g. the sidebar) show up without a full reload.
 */
@Composable
internal fun rememberChatInputResourceCollections(): ChatInputResourceCollections {
    val state = remember { ChatInputResourceCollections() }
    val service = remember { KoinJavaComponent.get<ResourceCollectionService>(ResourceCollectionService::class.java) }
    LaunchedEffect(Unit) {
        state.available = withContext(Dispatchers.IO) { service.getAllCollections() }
    }
    LaunchedEffect(state.isPopupExpanded) {
        if (state.isPopupExpanded) {
            state.available = withContext(Dispatchers.IO) { service.getAllCollections() }
        }
    }
    return state
}

/**
 * Resource Collections selector chip with an upward-opening popup (same UX as [directiveChip]).
 *
 * Only one collection can be active at a time; selecting a new one replaces the previous
 * selection. Feeds the RAG retriever like a project's knowledge sources when the session has
 * no project (see `ChatSessionService.createRetrieverForContainer` and
 * [ChatActions.setActiveResourceCollections]).
 */
@Composable
internal fun resourceCollectionsChip(
    state: ChatInputResourceCollections,
    activeCollectionIds: List<String>,
    isLoading: Boolean,
    onToggleCollection: (String) -> Unit,
    onNavigateToResourceCollections: (() -> Unit)? = null,
) {
    val activeCollection = state.available.find { it.id == activeCollectionIds.firstOrNull() }
    val activeDescription = activeCollection?.description?.takeIf { it.isNotBlank() }
    val genericLabel = stringResource("chat.resourceCollections")

    Box {
        chipTooltip(
            details = activeDescription?.let { activeCollection.name to it },
            fallbackText = activeCollection?.name ?: genericLabel,
            minWidth = 250.dp,
            maxWidth = 420.dp,
        ) {
            selectorChip(
                icon = Icons.AutoMirrored.Filled.LibraryBooks,
                label = activeCollection?.name ?: genericLabel,
                contentDescription = genericLabel,
                isActive = activeCollection != null,
                isLoading = isLoading,
                maxLabelWidth = 100.dp,
                onClick = { state.isPopupExpanded = true },
            ) {
                // Hint that the collection isn't ready for retrieval yet; indexing must be
                // triggered manually (see the popup's index action).
                if (activeCollection != null && !activeCollection.indexStatus.isReadyForRetrieval()) {
                    indexStatusIcon(status = activeCollection.indexStatus, size = 12.dp)
                }
            }
        }

        if (state.isPopupExpanded) {
            resourceCollectionsPopup(state, activeCollectionIds, onToggleCollection, onNavigateToResourceCollections)
        }
    }
}

private fun IndexStatus.isReadyForRetrieval() = this == IndexStatus.READY || this == IndexStatus.WATCHING

@Composable
private fun resourceCollectionsPopup(
    state: ChatInputResourceCollections,
    activeCollectionIds: List<String>,
    onToggleCollection: (String) -> Unit,
    onNavigateToResourceCollections: (() -> Unit)?,
) {
    val uriHandler = LocalUriHandler.current
    val close = { state.isPopupExpanded = false }

    chipPopup(onDismissRequest = close, minWidth = 350.dp, maxWidth = 420.dp) {
        chipPopupHeader(title = stringResource("chat.resourceCollections")) {
            if (onNavigateToResourceCollections != null) {
                chipPopupHeaderAction(Icons.Outlined.Settings, stringResource("chat.resourceCollections.manage")) {
                    onNavigateToResourceCollections()
                    close()
                }
            }
            chipPopupHeaderAction(Icons.Outlined.Info, stringResource("chat.resourceCollections.learn.more")) {
                uriHandler.openUri("https://$DOMAIN/docs/desktop/rag/")
                close()
            }
        }

        chipPopupList(isEmpty = state.available.isEmpty(), emptyText = stringResource("chat.resourceCollections.empty")) {
            state.available.forEach { collection ->
                resourceCollectionRow(collection, isSelected = collection.id in activeCollectionIds) { onToggleCollection(collection.id) }
            }
        }
    }
}

@Composable
private fun resourceCollectionRow(collection: ResourceCollection, isSelected: Boolean, onToggle: () -> Unit) {
    themedTooltip(text = collection.description?.takeIf { it.isNotBlank() }.orEmpty(), placement = TooltipPlacement.RIGHT) {
        checkboxListRow(label = collection.name, isSelected = isSelected, onToggle = onToggle) {
            themedTooltip(text = indexStatusLabel(collection.indexStatus)) {
                indexStatusIcon(status = collection.indexStatus, modifier = Modifier.padding(end = Spacing.extraSmall))
            }
            if (collection.indexStatus == IndexStatus.NOT_STARTED || collection.indexStatus == IndexStatus.FAILED) {
                reindexButton(collection.id)
            }
        }
    }
}

@Composable
private fun reindexButton(collectionId: String) {
    val label = stringResource("resourcecollection.reindex")
    themedTooltip(text = label) {
        IconButton(
            onClick = {
                EventBus.post(
                    ReIndexEvent(
                        containerId = collectionId,
                        containerType = IndexingContainerType.RESOURCE_COLLECTION,
                        reason = "Manual index requested from chat resource collections chip",
                    ),
                )
            },
            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(Icons.Default.Refresh, contentDescription = label, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
