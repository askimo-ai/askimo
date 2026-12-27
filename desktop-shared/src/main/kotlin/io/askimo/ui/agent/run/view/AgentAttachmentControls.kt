/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.ui.agent.common.model.QuickOpenFileResult
import io.askimo.ui.agent.common.model.indexWorkspaceFiles
import io.askimo.ui.agent.common.model.rankWorkspaceFiles
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.MAX_AGENT_ATTACHMENTS
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.AboveAnchorPopupPositionProvider
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Path

private const val MAX_ATTACH_SEARCH_RESULTS = 50

/**
 * Paperclip button for the agent input. Workspace search and open editor files live in this popup;
 * picking a file toggles it and closes the popup.
 */
@Composable
internal fun agentAttachButton(
    context: AgentAttachmentContext,
    enabled: Boolean,
) {
    val attachments = context.attachments
    var isExpanded by remember { mutableStateOf(false) }
    var isSearchMode by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var files by remember(attachments.workDir) { mutableStateOf<List<File>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var hasScanFailed by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<QuickOpenFileResult>>(emptyList()) }
    var selectedIndex by remember { mutableIntStateOf(0) }
    var isSearchFocusRequested by remember { mutableStateOf(false) }
    var observedSearchRequestKey by remember { mutableIntStateOf(context.searchRequestKey) }
    val focusRequester = remember { FocusRequester() }
    val attachedPaths = context.selectedAbsolutePaths
    val workDirPath = remember(attachments.workDir) { attachments.workDir.toPath().toAbsolutePath().normalize() }

    LaunchedEffect(isExpanded, isSearchMode, workDirPath) {
        if (isExpanded && isSearchMode) {
            isLoading = true
            hasScanFailed = false
            try {
                files = withContext(Dispatchers.IO) { indexWorkspaceFiles(attachments.workDir) }
            } catch (_: IOException) {
                hasScanFailed = true
            } finally {
                isLoading = false
            }
        }
    }

    LaunchedEffect(isExpanded, isSearchMode, files, query, context.openFilePaths, workDirPath, isLoading, hasScanFailed) {
        if (isExpanded && isSearchMode && !isLoading && !hasScanFailed) {
            results = withContext(Dispatchers.Default) {
                rankWorkspaceFiles(attachments.workDir, files, query, context.openFilePaths)
                    .take(MAX_ATTACH_SEARCH_RESULTS)
            }
        }
    }

    LaunchedEffect(context.searchRequestKey) {
        val shouldOpenSearch = context.searchRequestKey > 0 &&
            context.searchRequestKey != observedSearchRequestKey
        observedSearchRequestKey = context.searchRequestKey
        if (shouldOpenSearch) {
            isExpanded = true
            isSearchMode = true
            query = ""
            isSearchFocusRequested = true
        }
    }

    LaunchedEffect(isExpanded, isSearchMode, isSearchFocusRequested) {
        if (isExpanded && isSearchMode && isSearchFocusRequested) {
            withFrameNanos { }
            focusRequester.requestFocus()
            isSearchFocusRequested = false
        }
    }

    LaunchedEffect(query, results) { selectedIndex = 0 }

    fun closeMenu() {
        isExpanded = false
        isSearchMode = false
        query = ""
    }

    fun pickFile(file: File) {
        context.toggleFile(file)
        closeMenu()
        context.onRequestInputFocus()
    }

    Box {
        themedTooltip(
            text = stringResource("agents.attach.tooltip", KeyMapManager.AppShortcut.ATTACH_FILE.getDisplayString()),
        ) {
            IconButton(
                onClick = {
                    isSearchMode = false
                    query = ""
                    isExpanded = true
                },
                enabled = enabled,
                modifier = Modifier
                    .size(28.dp)
                    .pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = stringResource("chat.attach.file.menu"),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (isExpanded) {
            val gapPx = with(LocalDensity.current) { Spacing.extraSmall.roundToPx() }
            AppComponents.anchoredPopup(
                positionProvider = remember(gapPx) { AboveAnchorPopupPositionProvider(gapPx) },
                onDismissRequest = ::closeMenu,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(min = 300.dp, max = 360.dp)
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (isSearchMode) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text(stringResource("agents.quick.open.placeholder")) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        isSearchMode = false
                                        query = ""
                                    },
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource("agents.attach.open.files"),
                                    )
                                }
                            },
                            singleLine = true,
                            colors = AppColors.outlinedTextFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(Spacing.small)
                                .focusRequester(focusRequester)
                                .onKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) {
                                        false
                                    } else {
                                        when (event.key) {
                                            Key.DirectionDown -> {
                                                if (results.isNotEmpty()) {
                                                    selectedIndex = (selectedIndex + 1).coerceAtMost(results.lastIndex)
                                                }
                                                true
                                            }

                                            Key.DirectionUp -> {
                                                if (results.isNotEmpty()) {
                                                    selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                                                }
                                                true
                                            }

                                            Key.Enter -> {
                                                results.getOrNull(selectedIndex)
                                                    ?.takeIf { it.file.path in attachedPaths || !attachments.isFull }
                                                    ?.let { pickFile(it.file) }
                                                true
                                            }

                                            Key.Escape -> {
                                                if (query.isNotEmpty()) {
                                                    query = ""
                                                } else {
                                                    closeMenu()
                                                    context.onRequestInputFocus()
                                                }
                                                true
                                            }

                                            else -> false
                                        }
                                    }
                                },
                        )

                        HorizontalDivider()
                        when {
                            isLoading -> attachSearchMessage(stringResource("agents.quick.open.scanning"))

                            hasScanFailed -> attachSearchMessage(stringResource("agents.quick.open.error"))

                            results.isEmpty() -> attachSearchMessage(stringResource("agents.quick.open.noResults"))

                            else -> results.forEachIndexed { index, result ->
                                val file = result.file
                                val isAttached = file.path in attachedPaths
                                themedTooltip(text = result.relativePath) {
                                    DropdownMenuItem(
                                        leadingIcon = { fileTypeIcon(fileName = file.name, size = 14.dp) },
                                        text = {
                                            Text(
                                                text = file.name,
                                                style = AppTextStyles.body,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = 280.dp),
                                            )
                                        },
                                        trailingIcon = {
                                            if (isAttached) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        },
                                        enabled = isAttached || !attachments.isFull,
                                        onClick = { pickFile(file) },
                                        modifier = Modifier
                                            .then(
                                                if (index == selectedIndex) {
                                                    Modifier.background(MaterialTheme.colorScheme.primaryContainer)
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .pointerHoverIcon(PointerIcon.Hand),
                                    )
                                }
                            }
                        }
                    } else {
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.attach.search"), style = AppTextStyles.body) },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            trailingIcon = {
                                Text(
                                    text = KeyMapManager.AppShortcut.ATTACH_FILE.getDisplayString(),
                                    style = AppTextStyles.hint,
                                )
                            },
                            onClick = {
                                isSearchMode = true
                                query = ""
                                isSearchFocusRequested = true
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )

                        HorizontalDivider()
                        Text(
                            text = stringResource("agents.attach.open.files"),
                            style = AppTextStyles.hint,
                            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
                        )

                        if (context.openFilePaths.isEmpty()) {
                            Text(
                                text = stringResource("agents.attach.open.files.empty"),
                                style = AppTextStyles.caption,
                                color = AppTextStyles.secondaryContent,
                                modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
                            )
                        }

                        context.openFilePaths.forEach { path ->
                            val file = File(path)
                            val isAttached = path in attachedPaths
                            val isInsideWorkspace = file.toPath().toAbsolutePath().normalize().startsWith(workDirPath)
                            themedTooltip(text = attachmentPathLabel(workDirPath, file)) {
                                DropdownMenuItem(
                                    leadingIcon = { fileTypeIcon(fileName = file.name, size = 14.dp) },
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                        ) {
                                            Text(
                                                text = file.name,
                                                style = AppTextStyles.body,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = 240.dp),
                                            )
                                            if (path == context.activeFilePath) {
                                                Text(
                                                    text = stringResource("agents.attach.active"),
                                                    style = AppTextStyles.hint,
                                                )
                                            }
                                        }
                                    },
                                    trailingIcon = {
                                        if (isAttached) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    },
                                    enabled = isInsideWorkspace &&
                                        (isAttached || path == context.activeFilePath || !attachments.isFull),
                                    onClick = { pickFile(file) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                )
                            }
                        }

                        if (attachments.isFull) {
                            HorizontalDivider()
                            Text(
                                text = stringResource("agents.attach.limit", MAX_AGENT_ATTACHMENTS),
                                style = AppTextStyles.hint,
                                modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun attachSearchMessage(message: String) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(Spacing.large),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = message, style = AppTextStyles.bodySecondary)
    }
}

/** Removable chips for the files attached to the message being composed. */
@Composable
internal fun agentAttachmentChips(
    attachments: List<AgentAttachment>,
    activeAttachment: AgentAttachment?,
    isActiveAttachmentPinned: Boolean,
    isActiveAttachmentSelected: Boolean,
    canPinActiveAttachment: Boolean,
    enabled: Boolean,
    onRemove: (AgentAttachment) -> Unit,
    onToggleActiveAttachment: () -> Unit,
    onPinActiveAttachment: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        if (activeAttachment != null) {
            themedTooltip(text = activeAttachment.displayPath) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = AppColors.surfaceColor(AppColors.Elevation.RECESSED),
                    border = BorderStroke(1.dp, AppColors.codeBlockBorderColor()),
                ) {
                    Row(
                        modifier = Modifier
                            .padding(start = Spacing.small, end = Spacing.micro)
                            .alpha(if (isActiveAttachmentSelected || isActiveAttachmentPinned) 1f else 0.45f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    ) {
                        fileTypeIcon(fileName = activeAttachment.fileName, size = 14.dp)
                        Text(
                            text = activeAttachment.displayName,
                            style = AppTextStyles.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 220.dp),
                        )
                        if (isActiveAttachmentPinned) {
                            IconButton(
                                onClick = { onRemove(activeAttachment) },
                                enabled = enabled,
                                modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource("agents.attach.unpin.active"),
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        } else {
                            themedTooltip(text = stringResource("agents.attach.keep.active")) {
                                IconButton(
                                    onClick = onPinActiveAttachment,
                                    enabled = enabled && canPinActiveAttachment,
                                    modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = stringResource("agents.attach.keep.active"),
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            themedTooltip(text = stringResource("agents.attach.exclude.active")) {
                                IconButton(
                                    onClick = onToggleActiveAttachment,
                                    enabled = enabled,
                                    modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource("agents.attach.exclude.active"),
                                        modifier = Modifier.size(14.dp),
                                        tint = AppColors.secondaryIconColor(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        attachments.forEach { attachment ->
            val name = if (attachment.isPatch) {
                stringResource("agents.attach.patch.label", attachment.patchLabel ?: attachment.fileName)
            } else {
                attachment.displayName
            }
            val path = if (attachment.isPatch) {
                stringResource("agents.attach.patch.tooltip", attachment.patchLabel ?: attachment.relativePath)
            } else {
                attachment.displayPath
            }
            themedTooltip(text = path) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
                    border = BorderStroke(1.dp, AppColors.codeBlockBorderColor()),
                ) {
                    Row(
                        modifier = Modifier.padding(start = Spacing.small, end = Spacing.micro),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    ) {
                        fileTypeIcon(fileName = attachment.fileName, size = 14.dp)
                        Text(
                            text = name,
                            style = AppTextStyles.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 220.dp),
                        )
                        IconButton(
                            onClick = { onRemove(attachment) },
                            enabled = enabled,
                            modifier = Modifier
                                .size(24.dp)
                                .pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource("chat.attachment.remove"),
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun attachmentPathLabel(workDirPath: Path, file: File): String {
    val path = file.toPath().toAbsolutePath().normalize()
    if (!path.startsWith(workDirPath)) return path.toString()
    return workDirPath.relativize(path).toString().replace(File.separatorChar, '/')
}
