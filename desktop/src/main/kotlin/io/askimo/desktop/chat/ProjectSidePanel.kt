/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.chat

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.Project
import io.askimo.desktop.knowledgesource.addReferenceMaterialDialog
import io.askimo.desktop.project.reIndexConfirmDialog
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.awt.Cursor

/**
 * Tab types for the community project side panel.
 */
private enum class PanelTab(
    val icon: ImageVector,
    val labelKey: String,
) {
    RAG_SOURCES(Icons.Default.AutoAwesome, "panel.tab.rag.sources"),
}

/** What the panel remembers while it is shown: the selected tab, its expanded width and which dialog is open. */
@Stable
private class SidePanelState(initialWidth: Dp) {
    var selectedTab by mutableStateOf(PanelTab.RAG_SOURCES)
    var panelWidth by mutableStateOf(initialWidth)
    var isAddMaterialDialogVisible by mutableStateOf(false)
    var isReIndexConfirmDialogVisible by mutableStateOf(false)

    fun dragWidthBy(dragX: Dp) {
        panelWidth = panelWidthAfterDrag(panelWidth, dragX)
    }

    fun saveWidth() {
        ApplicationPreferences.setProjectSidePanelWidth(panelWidth.value.toInt())
    }

    fun selectTab(tab: PanelTab, isExpanded: Boolean, onExpandedChange: (Boolean) -> Unit) {
        selectedTab = tab
        if (!isExpanded) onExpandedChange(true)
    }

    fun showAddMaterial(project: Project?) {
        project ?: return
        isAddMaterialDialogVisible = true
    }

    fun reIndex(project: Project?, ragIndexingStatus: String?) {
        project ?: return
        if (shouldConfirmReIndex(ragIndexingStatus)) {
            isReIndexConfirmDialogVisible = true
        } else {
            requestReIndex(project, MANUAL_RE_INDEX_REASON)
        }
    }
}

@Composable
fun communityProjectSidePanel(
    project: Project?,
    ragIndexingStatus: String?,
    ragIndexingPercentage: Int?,
    indexedPaths: Set<String>,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onAddToChat: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = remember { SidePanelState(ApplicationPreferences.getProjectSidePanelWidth().dp) }

    val animatedWidth by animateDpAsState(
        targetValue = if (isExpanded) state.panelWidth else COLLAPSED_PANEL_WIDTH,
        animationSpec = tween(durationMillis = 300),
    )

    Card(
        modifier = modifier.width(animatedWidth).fillMaxHeight(),
        shape = RectangleShape,
        colors = AppColors.sidebarCardColors(),
    ) {
        Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            if (isExpanded) {
                panelWidthHandle(onDragBy = state::dragWidthBy, onDragEnd = state::saveWidth)
                expandedPanelBody(
                    selectedTab = state.selectedTab,
                    project = project,
                    ragIndexingStatus = ragIndexingStatus,
                    ragIndexingPercentage = ragIndexingPercentage,
                    indexedPaths = indexedPaths,
                    onCollapse = { onExpandedChange(false) },
                    onAddMaterial = { state.showAddMaterial(project) },
                    onReIndex = { state.reIndex(project, ragIndexingStatus) },
                    onAddToChat = onAddToChat,
                )
            }

            panelIconBar(selectedTab = state.selectedTab, onTabClick = { tab -> state.selectTab(tab, isExpanded, onExpandedChange) })
        }
    }

    panelDialogs(state = state, project = project)
}

@Composable
private fun panelDialogs(state: SidePanelState, project: Project?) {
    project ?: return

    if (state.isAddMaterialDialogVisible) {
        addReferenceMaterialDialog(
            onDismiss = { state.isAddMaterialDialogVisible = false },
            onAdd = { newSources ->
                addKnowledgeSources(project, newSources)
                state.isAddMaterialDialogVisible = false
            },
        )
    }

    // Re-index confirmation dialog (shown when user requests re-index while project is actively indexing)
    if (state.isReIndexConfirmDialogVisible) {
        reIndexConfirmDialog(
            projectName = project.name,
            onConfirm = {
                state.isReIndexConfirmDialogVisible = false
                requestReIndex(project, CONFIRMED_RE_INDEX_REASON)
            },
            onDismiss = { state.isReIndexConfirmDialogVisible = false },
        )
    }
}

/** The thin bar on the panel's left edge; dragging it reports the horizontal movement through [onDragBy]. */
@Composable
private fun panelWidthHandle(onDragBy: (Dp) -> Unit, onDragEnd: () -> Unit) {
    val currentOnDragBy by rememberUpdatedState(onDragBy)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)

    Box(
        modifier = Modifier
            .width(4.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outlineVariant)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.W_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        currentOnDragBy(dragAmount.x.toDp())
                    },
                    onDragEnd = { currentOnDragEnd() },
                )
            },
    )
}

@Composable
private fun RowScope.expandedPanelBody(
    selectedTab: PanelTab,
    project: Project?,
    ragIndexingStatus: String?,
    ragIndexingPercentage: Int?,
    indexedPaths: Set<String>,
    onCollapse: () -> Unit,
    onAddMaterial: () -> Unit,
    onReIndex: () -> Unit,
    onAddToChat: (List<String>) -> Unit,
) {
    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
        panelHeader(
            selectedTab = selectedTab,
            project = project,
            ragIndexingStatus = ragIndexingStatus,
            ragIndexingPercentage = ragIndexingPercentage,
            onCollapse = onCollapse,
            onAddMaterial = onAddMaterial,
            onReIndex = onReIndex,
        )

        Spacer(modifier = Modifier.height(Spacing.medium))
        HorizontalDivider(modifier = Modifier.padding(horizontal = Spacing.large))
        Spacer(modifier = Modifier.height(Spacing.extraSmall))

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (selectedTab) {
                PanelTab.RAG_SOURCES -> ragSourcesTabContent(
                    project = project,
                    indexedPaths = indexedPaths,
                    onAddMaterial = onAddMaterial,
                    onRemove = { source -> if (project != null) removeKnowledgeSource(project, source) },
                    onAddToChat = onAddToChat,
                )
            }
        }
    }
}

/** Title with the indexing status on the left; the "more" menu and the collapse button on the right. */
@Composable
private fun panelHeader(
    selectedTab: PanelTab,
    project: Project?,
    ragIndexingStatus: String?,
    ragIndexingPercentage: Int?,
    onCollapse: () -> Unit,
    onAddMaterial: () -> Unit,
    onReIndex: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large).padding(top = Spacing.large),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectedTab == PanelTab.RAG_SOURCES && project != null && project.knowledgeSources.isNotEmpty()) {
                ragStatusIcon(status = ragIndexingStatus, percentage = ragIndexingPercentage)
            }
            Text(
                text = stringResource(selectedTab.labelKey),
                style = AppTextStyles.sectionTitle,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
            if (selectedTab == PanelTab.RAG_SOURCES) {
                panelMoreMenu(onAddMaterial = onAddMaterial, onReIndex = onReIndex)
            }
            IconButton(
                onClick = onCollapse,
                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(Icons.Default.Remove, contentDescription = stringResource("panel.collapse"), tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** A spinner while indexing runs, otherwise an icon tinted by the outcome; both explain the state in a tooltip. */
@Composable
private fun ragStatusIcon(status: String?, percentage: Int?) {
    val message = ragStatusMessage(status, percentage)
    val tooltip = message.percentage?.let { stringResource(message.key, it) } ?: stringResource(message.key)

    themedTooltip(text = tooltip) {
        if (isRagIndexingActive(status)) {
            AppComponents.loadingSpinner(size = 14.dp)
        } else {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = tooltip,
                tint = when (ragStatusTint(status)) {
                    RagStatusTint.READY -> MaterialTheme.colorScheme.onSurface
                    RagStatusTint.FAILED -> MaterialTheme.colorScheme.error
                    RagStatusTint.NEUTRAL -> AppColors.tertiaryIconColor()
                },
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun panelMoreMenu(onAddMaterial: () -> Unit, onReIndex: () -> Unit) {
    var isMenuVisible by remember { mutableStateOf(false) }

    Box {
        IconButton(
            onClick = { isMenuVisible = true },
            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource("panel.context.menu"), tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
        }
        AppComponents.dropdownMenu(expanded = isMenuVisible, onDismissRequest = { isMenuVisible = false }) {
            panelMenuItem(labelKey = "panel.context.add.material", icon = Icons.Default.Add) {
                isMenuVisible = false
                onAddMaterial()
            }
            panelMenuItem(labelKey = "panel.context.reindex", icon = Icons.Default.Refresh) {
                isMenuVisible = false
                onReIndex()
            }
        }
    }
}

@Composable
private fun panelMenuItem(labelKey: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(labelKey)) },
        onClick = onClick,
        leadingIcon = { Icon(icon, contentDescription = null) },
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
    )
}

/** The 56 dp rail with one icon per tab; always visible, and clicking an icon also expands a collapsed panel. */
@Composable
private fun panelIconBar(selectedTab: PanelTab, onTabClick: (PanelTab) -> Unit) {
    Column(
        modifier = Modifier
            .width(COLLAPSED_PANEL_WIDTH).fillMaxHeight()
            .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED))
            .padding(vertical = Spacing.large, horizontal = Spacing.small),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.large),
    ) {
        PanelTab.entries.forEach { tab ->
            panelTabIcon(tab = tab, isSelected = selectedTab == tab, onClick = { onTabClick(tab) })
        }
    }
}

@Composable
private fun panelTabIcon(tab: PanelTab, isSelected: Boolean, onClick: () -> Unit) {
    themedTooltip(text = stringResource(tab.labelKey)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .background(if (isSelected) AppColors.surfaceColor(AppColors.Elevation.SELECTED) else Color.Transparent)
                .clickable(onClick = onClick, indication = null, interactionSource = remember { MutableInteractionSource() })
                .pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(imageVector = tab.icon, contentDescription = stringResource(tab.labelKey), tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
        }
    }
}
