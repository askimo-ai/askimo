/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun agentWorkspaceEditor(
    workDir: File,
    tabs: AgentWorkspaceTabs,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onCloseOthers: (String) -> Unit,
    onCloseToRight: (String) -> Unit,
    onCloseAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stateHolder = rememberSaveableStateHolder()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var contextMenuPath by remember { mutableStateOf<String?>(null) }
    val activePath = tabs.activePath

    fun selectTab(path: String) {
        scope.launch {
            val currentPath = activePath
            if (currentPath != null && currentPath != path) {
                val saveResult = AgentWorkspaceDocumentSessions.get(currentPath).saveNow()
                if (saveResult != AgentWorkspaceSaveResult.SAVED) return@launch
            }
            onSelectTab(path)
        }
    }

    fun saveThenClose(paths: List<String>, onClosed: () -> Unit) {
        scope.launch {
            for (path in paths.distinct()) {
                val saveResult = AgentWorkspaceDocumentSessions.get(path).saveNow()
                if (saveResult != AgentWorkspaceSaveResult.SAVED) {
                    contextMenuPath = null
                    onSelectTab(path)
                    return@launch
                }
            }
            paths.forEach {
                AgentWorkspaceDocumentSessions.remove(it)
                stateHolder.removeState(it)
            }
            onClosed()
        }
    }

    fun closeTab(path: String) {
        saveThenClose(listOf(path)) {
            onCloseTab(path)
        }
    }

    fun closeOtherTabs(path: String) {
        saveThenClose(tabs.paths.filterNot { it == path }) {
            onCloseOthers(path)
        }
    }

    fun closeTabsToRight(path: String) {
        val index = tabs.paths.indexOf(path)
        saveThenClose(if (index >= 0) tabs.paths.drop(index + 1) else emptyList()) {
            onCloseToRight(path)
        }
    }

    fun closeAllTabs() {
        saveThenClose(tabs.paths) {
            onCloseAll()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (tabs.paths.isNotEmpty()) {
            LaunchedEffect(activePath, tabs.paths) {
                val activeIndex = tabs.paths.indexOf(activePath)
                if (activeIndex >= 0) listState.animateScrollToItem(activeIndex)
            }

            val hasOverflow by remember(listState) {
                derivedStateOf {
                    listState.layoutInfo.totalItemsCount > listState.layoutInfo.visibleItemsInfo.size
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AppColors.surfaceColor(AppColors.Elevation.RAISED)),
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(38.dp)) {
                    LazyRow(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        itemsIndexed(tabs.paths, key = { _, path -> path }) { _, path ->
                            val file = File(path)
                            val relativePath = file.relativeTo(workDir).invariantSeparatorsPath
                            val documentSession = remember(path) { AgentWorkspaceDocumentSessions.get(path) }
                            val document by documentSession.state.collectAsState()
                            val hasDuplicateName = tabs.paths.count { File(it).name == file.name } > 1
                            val title = if (hasDuplicateName) {
                                "${file.name} — ${file.parentFile?.name.orEmpty()}"
                            } else {
                                file.name
                            }
                            val isActive = path == activePath
                            val interactionSource = remember(path) { MutableInteractionSource() }
                            val isHovered by interactionSource.collectIsHoveredAsState()

                            Column(
                                modifier = Modifier
                                    .widthIn(min = 104.dp, max = 240.dp)
                                    .height(38.dp)
                                    .background(
                                        if (isActive) {
                                            AppColors.surfaceColor(AppColors.Elevation.RECESSED)
                                        } else {
                                            AppColors.surfaceColor(AppColors.Elevation.RAISED)
                                        },
                                    )
                                    .hoverable(interactionSource)
                                    .onClick(
                                        matcher = PointerMatcher.mouse(PointerButton.Primary),
                                        onClick = { selectTab(path) },
                                    )
                                    .onClick(
                                        matcher = PointerMatcher.mouse(PointerButton.Secondary),
                                        onClick = { contextMenuPath = path },
                                    )
                                    .onClick(
                                        matcher = PointerMatcher.mouse(PointerButton.Tertiary),
                                        onClick = { closeTab(path) },
                                    )
                                    .pointerHoverIcon(PointerIcon.Hand),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = Spacing.small, end = Spacing.extraSmall),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.InsertDriveFile,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = tabFileIconTint(file.name),
                                    )
                                    Text(
                                        text = title,
                                        style = AppTextStyles.caption,
                                        color = if (isActive) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (document.isDirty || document.isSaving) {
                                        themedTooltip(text = stringResource("agents.editor.unsaved")) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .background(
                                                        if (document.hasExternalChanges || document.saveError != null) {
                                                            MaterialTheme.colorScheme.error
                                                        } else {
                                                            MaterialTheme.colorScheme.primary
                                                        },
                                                        CircleShape,
                                                    ),
                                            )
                                        }
                                    }
                                    if (isActive || isHovered) {
                                        themedTooltip(text = stringResource("action.close")) {
                                            IconButton(
                                                onClick = { closeTab(path) },
                                                modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                                            ) {
                                                Icon(
                                                    Icons.Default.Close,
                                                    contentDescription = stringResource("action.close"),
                                                    modifier = Modifier.size(14.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    } else {
                                        Spacer(Modifier.size(24.dp))
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.dp)
                                        .background(
                                            if (isActive) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                Color.Transparent
                                            },
                                        ),
                                )
                            }

                            AppComponents.dropdownMenu(
                                expanded = contextMenuPath == path,
                                onDismissRequest = { contextMenuPath = null },
                            ) {
                                AppComponents.menuItem(
                                    text = { Text(stringResource("action.close")) },
                                    onClick = {
                                        contextMenuPath = null
                                        closeTab(path)
                                    },
                                    colors = AppColors.menuItemColors(),
                                )
                                AppComponents.menuItem(
                                    text = { Text(stringResource("agents.editor.tab.close.others")) },
                                    onClick = {
                                        contextMenuPath = null
                                        closeOtherTabs(path)
                                    },
                                    enabled = tabs.paths.size > 1,
                                    colors = AppColors.menuItemColors(),
                                )
                                AppComponents.menuItem(
                                    text = { Text(stringResource("agents.editor.tab.close.right")) },
                                    onClick = {
                                        contextMenuPath = null
                                        closeTabsToRight(path)
                                    },
                                    enabled = tabs.paths.lastIndexOf(path) < tabs.paths.lastIndex,
                                    colors = AppColors.menuItemColors(),
                                )
                                AppComponents.menuItem(
                                    text = { Text(stringResource("agents.editor.tab.close.all")) },
                                    onClick = {
                                        contextMenuPath = null
                                        closeAllTabs()
                                    },
                                    colors = AppColors.menuItemColors(),
                                )
                            }
                        }
                    }

                    if (hasOverflow) {
                        HorizontalScrollbar(
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                            adapter = rememberScrollbarAdapter(listState),
                            style = AppComponents.scrollbarStyle(),
                        )
                    }
                }
                HorizontalDivider(color = AppColors.codeBlockBorderColor())
            }
        }

        if (activePath == null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.AutoMirrored.Filled.InsertDriveFile,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = AppColors.tertiaryIconColor(),
                    )
                    Spacer(Modifier.size(Spacing.small))
                    Text(
                        text = stringResource("agents.editor.empty"),
                        style = AppTextStyles.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            val activeFile = File(activePath)
            val documentSession = remember(activePath) { AgentWorkspaceDocumentSessions.get(activePath) }
            stateHolder.SaveableStateProvider(activePath) {
                agentCodeEditor(
                    path = activePath,
                    displayName = activeFile.relativeTo(workDir).invariantSeparatorsPath,
                    session = documentSession,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun tabFileIconTint(name: String) = when (File(name).extension.lowercase()) {
    "sh", "bash" -> AppColors.warningColor()
    "md", "kt", "java", "py", "js", "ts", "json", "xml", "yaml", "yml" -> AppColors.secondaryIconColor()
    else -> AppColors.tertiaryIconColor()
}
