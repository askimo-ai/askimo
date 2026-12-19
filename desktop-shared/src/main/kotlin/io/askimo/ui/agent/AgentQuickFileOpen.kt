/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

private const val MAX_QUICK_OPEN_RESULTS = 100

internal data class QuickOpenFileResult(
    val file: File,
    val relativePath: String,
    val score: Int,
)

/** Quick Open: picking a file opens it in the editor and closes the dialog (the caller decides). */
@Composable
internal fun agentQuickFileOpenDialog(
    workDir: File,
    recentPaths: List<String>,
    onDismiss: () -> Unit,
    onOpenFile: (File) -> Unit,
    modifier: Modifier = Modifier,
) {
    agentFilePickerDialog(
        workDir = workDir,
        recentPaths = recentPaths,
        title = "${stringResource("agents.quick.open.title")} · ${KeyMapManager.AppShortcut.OPEN_AGENT_FILE.getDisplayString()}",
        onDismiss = onDismiss,
        onPickFile = onOpenFile,
        modifier = modifier,
    )
}

/**
 * Fuzzy workspace file finder shared by Quick Open and file attachment.
 *
 * With [checkedPaths] == null every pick is a one-shot action. With a non-null set the dialog is a
 * multi-select: rows whose normalized absolute path is in [checkedPaths] show a check mark, and
 * [onPickFile] toggles a file while the dialog stays open.
 */
@Composable
internal fun agentFilePickerDialog(
    workDir: File,
    recentPaths: List<String>,
    title: String,
    onDismiss: () -> Unit,
    onPickFile: (File) -> Unit,
    modifier: Modifier = Modifier,
    checkedPaths: Set<String>? = null,
) {
    var query by remember(workDir) { mutableStateOf("") }
    var files by remember(workDir) { mutableStateOf<List<File>>(emptyList()) }
    var isLoading by remember(workDir) { mutableStateOf(true) }
    var isRanking by remember(workDir) { mutableStateOf(false) }
    var scanFailed by remember(workDir) { mutableStateOf(false) }
    var selectedIndex by remember(workDir) { mutableIntStateOf(0) }
    var results by remember(workDir) { mutableStateOf<List<QuickOpenFileResult>>(emptyList()) }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    LaunchedEffect(workDir) {
        isLoading = true
        scanFailed = false
        try {
            files = withContext(Dispatchers.IO) { indexWorkspaceFiles(workDir) }
        } catch (_: IOException) {
            scanFailed = true
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(files, query, recentPaths, workDir) {
        isRanking = true
        results = withContext(Dispatchers.Default) {
            rankWorkspaceFiles(workDir, files, query, recentPaths).take(MAX_QUICK_OPEN_RESULTS)
        }
        isRanking = false
    }
    val scanningMessage = stringResource("agents.quick.open.scanning")
    val scanErrorMessage = stringResource("agents.quick.open.error")
    val noResultsMessage = stringResource("agents.quick.open.noResults")
    LaunchedEffect(query, files) { selectedIndex = 0 }
    LaunchedEffect(selectedIndex, results.size) {
        if (results.isNotEmpty()) listState.animateScrollToItem(selectedIndex.coerceIn(0, results.lastIndex))
    }

    fun pickSelected() {
        results.getOrNull(selectedIndex)?.let { onPickFile(it.file) }
    }

    AppComponents.scaffoldDialogLazyColumn(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        width = 620.dp,
        maxHeightFraction = 0.7f,
        listState = listState,
        itemSpacing = 0.dp,
        title = {
            Text(
                text = title,
                style = AppTextStyles.sectionTitle,
            )
        },
        modifier = modifier,
        actions = {},
        stickyHeader = {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource("agents.quick.open.placeholder")) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                colors = AppColors.outlinedTextFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequesterAutoFocus(focusRequester)
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.key) {
                            Key.DirectionDown -> {
                                if (results.isNotEmpty()) selectedIndex = (selectedIndex + 1).coerceAtMost(results.lastIndex)
                                true
                            }

                            Key.DirectionUp -> {
                                if (results.isNotEmpty()) selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                                true
                            }

                            Key.Enter -> {
                                pickSelected()
                                true
                            }

                            Key.Escape -> {
                                onDismiss()
                                true
                            }

                            else -> false
                        }
                    },
            )
        },
        content = {
            when {
                isLoading || isRanking -> quickOpenMessage(scanningMessage)

                scanFailed -> quickOpenMessage(scanErrorMessage)

                results.isEmpty() -> quickOpenMessage(noResultsMessage)

                else -> items(results.size) { index ->
                    val result = results[index]
                    val isSelected = index == selectedIndex
                    val folder = result.relativePath.substringBeforeLast('/', "")
                    val isChecked = checkedPaths != null && result.file.path in checkedPaths
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .clickable { onPickFile(result.file) }
                            .pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = AppTextStyles.secondaryContent,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = highlightFuzzyMatches(result.file.name, query),
                                    style = AppTextStyles.body,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                if (folder.isNotEmpty()) {
                                    Text(
                                        text = highlightFuzzyMatches(folder, query),
                                        style = AppTextStyles.caption,
                                        color = AppTextStyles.secondaryContent,
                                        maxLines = 1,
                                    )
                                }
                            }
                            if (isChecked) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

private fun LazyListScope.quickOpenMessage(message: String) {
    item {
        Box(
            modifier = Modifier.fillMaxWidth().height(100.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = message, style = AppTextStyles.bodySecondary)
        }
    }
}

internal fun indexWorkspaceFiles(workDir: File): List<File> {
    val root = workDir.toPath().toAbsolutePath().normalize()
    val indexedFiles = mutableListOf<File>()
    Files.walkFileTree(
        root,
        object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                val directoryName = dir.fileName?.toString()?.lowercase()
                return if (dir != root && directoryName != null && directoryName in IGNORED_DIRECTORIES) {
                    FileVisitResult.SKIP_SUBTREE
                } else {
                    FileVisitResult.CONTINUE
                }
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) indexedFiles += file.toFile()
                return FileVisitResult.CONTINUE
            }
        },
    )
    return indexedFiles.sortedBy { root.relativize(it.toPath().toAbsolutePath().normalize()).toString().normalizeSeparators() }
}

internal fun rankWorkspaceFiles(
    workDir: File,
    files: List<File>,
    query: String,
    recentPaths: List<String>,
): List<QuickOpenFileResult> {
    val root = workDir.toPath().toAbsolutePath().normalize()
    val recentOrder = recentPaths.mapIndexed { index, path -> File(path).absoluteFile.normalize().path to index }.toMap()
    val normalizedQuery = query.trim()

    return files.mapNotNull { file ->
        val normalizedFile = file.absoluteFile.normalize()
        val relativePath = root.relativize(normalizedFile.toPath()).toString().normalizeSeparators()
        val score = if (normalizedQuery.isEmpty()) {
            0
        } else {
            val nameScore = fuzzyMatchScore(file.name, normalizedQuery)
            val pathScore = fuzzyMatchScore(relativePath, normalizedQuery)
            when {
                nameScore != null -> nameScore + 1_000
                pathScore != null -> pathScore
                else -> return@mapNotNull null
            }
        }
        QuickOpenFileResult(normalizedFile, relativePath, score)
    }.sortedWith(
        compareByDescending<QuickOpenFileResult> { it.score }
            .thenBy { recentOrder[it.file.path] ?: Int.MAX_VALUE }
            .thenBy { it.relativePath.lowercase() },
    )
}

internal fun fuzzyMatchScore(candidate: String, query: String): Int? {
    val normalizedQuery = query.lowercase().filterNot(Char::isWhitespace)
    if (normalizedQuery.isEmpty()) return 0

    val normalizedCandidate = candidate.lowercase()
    var searchFrom = 0
    var previousMatch = -2
    var score = 0
    normalizedQuery.forEach { character ->
        val match = normalizedCandidate.indexOf(character, searchFrom)
        if (match < 0) return null
        score += 10
        if (match == 0 || !normalizedCandidate[match - 1].isLetterOrDigit()) score += 8
        if (match == previousMatch + 1) score += 6
        score -= match - searchFrom
        searchFrom = match + 1
        previousMatch = match
    }
    return score
}

@Composable
private fun highlightFuzzyMatches(text: String, query: String): AnnotatedString {
    val matches = fuzzyMatchIndices(text, query)
    return buildAnnotatedString {
        append(text)
        matches.forEach { index ->
            addStyle(
                SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold),
                index,
                index + 1,
            )
        }
    }
}

private fun fuzzyMatchIndices(text: String, query: String): List<Int> {
    val normalizedQuery = query.lowercase().filterNot(Char::isWhitespace)
    val normalizedText = text.lowercase()
    var searchFrom = 0
    return normalizedQuery.mapNotNull { character ->
        val match = normalizedText.indexOf(character, searchFrom)
        if (match < 0) {
            null
        } else {
            searchFrom = match + 1
            match
        }
    }
}

private fun String.normalizeSeparators(): String = replace(File.separatorChar, '/')

private val IGNORED_DIRECTORIES = setOf(
    ".git",
    ".gradle",
    ".idea",
    ".next",
    ".venv",
    "build",
    "dist",
    "node_modules",
    "out",
    "target",
    "venv",
)
