/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.agent.ExternalAgentLoader
import io.askimo.core.agent.PopularSkillRepos
import io.askimo.core.agent.SkillExporter
import io.askimo.core.agent.SkillImporter
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.SkillTreeNode
import io.askimo.core.agent.repository.SkillRepository
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.SkillCatalogChangedEvent
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.util.AskimoHome
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.inlineErrorMessage
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.rememberSyncedTextFieldState
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.PanelLayoutPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.appOutlinedTextField
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.revealingMarkdownText
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.FileDialogUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Cursor
import java.awt.Desktop
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.relativeTo

private val log = currentFileLogger()

/** What the skills page is showing in a dialog; at most one is open at a time. */
internal sealed interface SkillsDialog {
    data class ImportGitHub(val prefillRepoUrl: String = "") : SkillsDialog

    data object ImportZip : SkillsDialog

    data class AddFile(val parentPath: String) : SkillsDialog

    data class AddFolder(val parentPath: String) : SkillsDialog

    data object Export : SkillsDialog
}

/** The skill tree, the current selection and the operations that change them. */
@Stable
internal class SkillsScreenState(
    private val repository: SkillRepository,
    private val onCatalogChanged: () -> Unit = { EventBus.post(SkillCatalogChangedEvent()) },
) {
    var refreshKey by mutableStateOf(0)
        private set
    var selectedSkill by mutableStateOf<SkillDefinition?>(null)
        private set

    // The selected file node, for files that are not a skill's entry file
    var selectedLeaf by mutableStateOf<SkillTreeNode.Leaf?>(null)
        private set

    fun loadTree(): List<SkillTreeNode> = repository.getTree()

    fun refresh() {
        refreshKey++
        onCatalogChanged()
    }

    private fun clearSelection() {
        selectedSkill = null
        selectedLeaf = null
    }

    fun selectSkill(skill: SkillDefinition) {
        selectedSkill = skill
        selectedLeaf = null
    }

    fun selectFile(leaf: SkillTreeNode.Leaf) {
        val entrySkill = leaf.skill?.takeIf { leaf.isSkillEntry }
        if (entrySkill != null) {
            selectSkill(entrySkill)
        } else {
            selectedLeaf = leaf
            selectedSkill = null
        }
    }

    fun goHome() = clearSelection()

    fun saveSkill(relativePath: String, content: String) {
        val saved = repository.save(relativePath, content)
        refresh()
        selectedSkill = saved
    }

    fun saveFile(absolutePath: Path, content: String) {
        Files.writeString(absolutePath, content)
        refresh()
    }

    fun createBlankSkill() {
        val folderName = "new-skill-${System.currentTimeMillis()}"
        val blankContent = "---\nname: New Skill\ndescription: \ntags: []\n---\n\nYou are a helpful assistant.\n"
        val saved = repository.save("$folderName/${SkillDefinition.SKILL_ENTRY}", blankContent)
        refresh()
        selectSkill(saved)
    }

    fun deleteSkill(skill: SkillDefinition) {
        repository.delete(skill.relativePath)
        if (selectedSkill?.relativePath == skill.relativePath) clearSelection()
        refresh()
    }

    fun deleteFile(relativePath: String) {
        repository.deleteFile(relativePath)
        if (selectedLeaf?.path == relativePath) selectedLeaf = null
        refresh()
    }

    fun deleteFolder(folderRelativePath: String) {
        repository.deleteFolder(folderRelativePath)
        if (selectedSkill?.run { relativePath.startsWith(folderRelativePath) } == true) selectedSkill = null
        if (selectedLeaf?.run { path.startsWith(folderRelativePath) } == true) selectedLeaf = null
        refresh()
    }

    fun deleteAll() {
        repository.deleteAll()
        clearSelection()
        refresh()
    }

    fun createFile(parentPath: String, fileName: String) {
        val absoluteDir = AskimoHome.skillsDir().resolve(parentPath)
        val absoluteFile = absoluteDir.resolve(fileName)
        Files.createDirectories(absoluteDir)
        if (!Files.exists(absoluteFile)) Files.createFile(absoluteFile)
        refresh()
        selectedLeaf = SkillTreeNode.Leaf(
            name = fileName,
            path = "$parentPath/$fileName",
            absolutePath = absoluteFile,
            skill = null,
            isSkillEntry = false,
        )
        selectedSkill = null
    }

    fun createFolder(parentPath: String, folderName: String) {
        Files.createDirectories(AskimoHome.skillsDir().resolve(parentPath).resolve(folderName))
        refresh()
    }
}

@Composable
fun agentsSettingsSection() {
    val state = remember { SkillsScreenState(SkillRepository()) }
    val tree by remember(state.refreshKey) { mutableStateOf(state.loadTree()) }
    var activeDialog by remember { mutableStateOf<SkillsDialog?>(null) }

    var isPanelExpanded by remember { mutableStateOf(PanelLayoutPreferences.getSkillsSidePanelExpanded()) }
    var panelWidth by remember { mutableStateOf(PanelLayoutPreferences.getSkillsSidePanelWidth().dp) }

    LaunchedEffect(isPanelExpanded) {
        PanelLayoutPreferences.setSkillsSidePanelExpanded(isPanelExpanded)
    }

    val animatedPanelWidth by animateDpAsState(
        targetValue = if (isPanelExpanded) panelWidth else 40.dp,
        animationSpec = tween(durationMillis = 250),
    )

    Row(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            skillsMainContent(
                selectedSkill = state.selectedSkill,
                selectedLeaf = state.selectedLeaf,
                onSaveSkill = state::saveSkill,
                onSaveFile = state::saveFile,
                hasSkills = tree.isNotEmpty(),
                onImportPopularRepo = { repoUrl -> activeDialog = SkillsDialog.ImportGitHub(repoUrl) },
                onNavigateHome = state::goHome,
            )
        }

        if (isPanelExpanded) {
            skillsPanelResizeHandle(
                onResize = { delta -> panelWidth = (panelWidth - delta).coerceIn(220.dp, 500.dp) },
                onResizeEnd = { PanelLayoutPreferences.setSkillsSidePanelWidth(panelWidth.value.toInt()) },
            )
        }

        Card(
            modifier = Modifier.width(animatedPanelWidth).fillMaxHeight(),
            shape = RectangleShape,
            colors = AppColors.sidebarCardColors(),
        ) {
            if (isPanelExpanded) {
                skillsTreePanel(
                    tree = tree,
                    selectedSkill = state.selectedSkill,
                    onSelectSkill = state::selectSkill,
                    onSelectFile = state::selectFile,
                    onDeleteSkill = state::deleteSkill,
                    onDeleteFile = state::deleteFile,
                    onDeleteFolder = state::deleteFolder,
                    onCollapse = { isPanelExpanded = false },
                    onNewSkill = state::createBlankSkill,
                    onImportFromGitHub = { activeDialog = SkillsDialog.ImportGitHub() },
                    onImportFromZip = { activeDialog = SkillsDialog.ImportZip },
                    onExportAll = { activeDialog = SkillsDialog.Export },
                    onAddFileInFolder = { parentPath -> activeDialog = SkillsDialog.AddFile(parentPath) },
                    onAddFolderInFolder = { parentPath -> activeDialog = SkillsDialog.AddFolder(parentPath) },
                    onDeleteAll = state::deleteAll,
                )
            } else {
                skillsCollapsedStrip(onExpand = { isPanelExpanded = true })
            }
        }
    }

    skillsDialogHost(
        dialog = activeDialog,
        state = state,
        onClose = { activeDialog = null },
    )
}

/** The draggable divider between the main content and the skills tree panel. */
@Composable
internal fun skillsPanelResizeHandle(onResize: (delta: Dp) -> Unit, onResizeEnd: () -> Unit) {
    val currentOnResize by rememberUpdatedState(onResize)
    val currentOnResizeEnd by rememberUpdatedState(onResizeEnd)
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
                        currentOnResize(dragAmount.x.toDp())
                    },
                    onDragEnd = { currentOnResizeEnd() },
                )
            },
    )
}

@Composable
internal fun skillsCollapsedStrip(onExpand: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED))
            .padding(vertical = Spacing.medium),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        IconButton(
            onClick = onExpand,
            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.ChevronLeft,
                contentDescription = "Expand skills panel",
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
internal fun skillsDialogHost(dialog: SkillsDialog?, state: SkillsScreenState, onClose: () -> Unit) {
    when (dialog) {
        null -> Unit

        is SkillsDialog.AddFile -> addFileInFolderDialog(
            parentPath = dialog.parentPath,
            onDismiss = onClose,
            onConfirm = { fileName ->
                if (fileName.isNotBlank()) state.createFile(dialog.parentPath, fileName)
                onClose()
            },
        )

        is SkillsDialog.AddFolder -> addFolderInFolderDialog(
            parentPath = dialog.parentPath,
            onDismiss = onClose,
            onConfirm = { folderName ->
                if (folderName.isNotBlank()) state.createFolder(dialog.parentPath, folderName)
                onClose()
            },
        )

        is SkillsDialog.ImportGitHub -> importWithSuccessDialog(onClose = onClose, onImported = state::refresh) { onImportedMessage ->
            importFromGitHubDialog(
                initialRepoUrl = dialog.prefillRepoUrl,
                onDismiss = onClose,
                onImported = onImportedMessage,
            )
        }

        SkillsDialog.ImportZip -> importWithSuccessDialog(onClose = onClose, onImported = state::refresh) { onImportedMessage ->
            importFromZipDialog(
                onDismiss = onClose,
                onImported = onImportedMessage,
            )
        }

        SkillsDialog.Export -> exportAllSkillsDialog(onDismiss = onClose)
    }
}

/**
 * Shows [importDialog] until it reports an import, then refreshes the tree and
 * replaces it with a success message that closes the flow when dismissed.
 */
@Composable
internal fun importWithSuccessDialog(
    onClose: () -> Unit,
    onImported: () -> Unit,
    importDialog: @Composable (onImported: (message: String) -> Unit) -> Unit,
) {
    var importSuccessMessage by remember { mutableStateOf<String?>(null) }
    val successMessage = importSuccessMessage
    if (successMessage != null) {
        importSuccessDialog(message = successMessage, onDismiss = onClose)
    } else {
        importDialog { message ->
            importSuccessMessage = message
            onImported()
        }
    }
}

// ── Main content ──────────────────────────────────────────────────────────────

@Composable
internal fun skillsMainContent(
    selectedSkill: SkillDefinition?,
    selectedLeaf: SkillTreeNode.Leaf?,
    onSaveSkill: (relativePath: String, content: String) -> Unit,
    onSaveFile: (absolutePath: Path, content: String) -> Unit,
    hasSkills: Boolean,
    onImportPopularRepo: (String) -> Unit = {},
    onNavigateHome: () -> Unit = {},
) {
    val scrollState = rememberScrollState()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = Spacing.extraLarge, top = Spacing.extraLarge, bottom = Spacing.extraLarge, end = Spacing.scrollbarGutter),
                verticalArrangement = Arrangement.spacedBy(Spacing.large),
            ) {
                skillsPageHeader()

                HorizontalDivider()

                if (selectedSkill != null || selectedLeaf != null) {
                    skillsBreadcrumb(
                        currentName = selectedSkill?.name ?: selectedLeaf?.name.orEmpty(),
                        onNavigateHome = onNavigateHome,
                    )
                }

                when {
                    selectedSkill != null -> skillEditorContent(
                        skill = selectedSkill,
                        onSave = onSaveSkill,
                    )

                    selectedLeaf != null -> fileEditorContent(
                        leaf = selectedLeaf,
                        onSave = onSaveFile,
                    )

                    hasSkills -> skillsMainSelectPrompt(onImportPopularRepo = onImportPopularRepo)

                    else -> {
                        skillsDirectoryCard()
                        skillsMainEmptyState(onImportPopularRepo = onImportPopularRepo)
                    }
                }
            } // end inner Column (widthIn)
        } // end outer Column (scroll)

        VerticalScrollbar(
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            adapter = rememberScrollbarAdapter(scrollState),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

@Composable
private fun skillsPageHeader() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource("settings.agents"),
                style = AppTextStyles.pageTitle,
            )
            val runtimes = ExternalAgentLoader.displayNames()
            val runtimesLabel = runtimes.mapIndexed { i, r ->
                if (i == runtimes.lastIndex) "or $r" else r
            }.joinToString(", ")
            Spacer(Modifier.height(Spacing.extraSmall))
            Text(
                text = stringResource("settings.agents.description", runtimesLabel),
                style = AppTextStyles.bodySecondary,
            )
            Spacer(Modifier.height(Spacing.small))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Text(
                    text = stringResource("settings.agents.runtimes"),
                    style = AppTextStyles.caption,
                )
                runtimes.forEach { runtime ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = AppColors.surfaceColor(AppColors.Elevation.RECESSED),
                    ) {
                        Text(
                            text = runtime,
                            style = AppTextStyles.hint,
                            modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.micro),
                        )
                    }
                }
            }
        }
        themedTooltip(text = stringResource("agents.view.docs.tooltip")) {
            IconButton(
                onClick = { val _ = runCatching { Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/desktop/skills/")) } },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = stringResource("agents.view.docs.tooltip"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun skillsBreadcrumb(currentName: String, onNavigateHome: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Text(
            text = stringResource("settings.agents.breadcrumb.home"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clickable(onClick = onNavigateHome)
                .pointerHoverIcon(PointerIcon.Hand),
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = AppTextStyles.secondaryContent,
        )
        Text(
            text = currentName,
            style = AppTextStyles.caption,
        )
    }
}

/** The skills directory path with an open-folder button; shown only on the empty state. */
@Composable
private fun skillsDirectoryCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier.padding(Spacing.large),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column {
                    Text(
                        text = stringResource("settings.agents.directory"),
                        style = AppTextStyles.fieldLabel,
                        color = AppTextStyles.secondaryContent,
                    )
                    Text(
                        text = AskimoHome.skillsDir().toString(),
                        style = AppTextStyles.caption,
                    )
                }
            }
            TextButton(
                onClick = { openSkillsFolder(AskimoHome.skillsDir()) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            ) {
                Text(stringResource("settings.agents.open.folder"))
            }
        }
    }
}

@Composable
private fun skillsMainSelectPrompt(onImportPopularRepo: (String) -> Unit = {}) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            Icon(
                Icons.Default.Extension,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = AppColors.tertiaryIconColor(),
            )
            Text(
                text = stringResource("settings.agents.select.prompt"),
                style = AppTextStyles.bodySecondary,
            )

            Spacer(Modifier.height(Spacing.large))
            popularSkillReposList(onImportPopularRepo = onImportPopularRepo)
        }
    }
}

@Composable
private fun skillsMainEmptyState(onImportPopularRepo: (String) -> Unit = {}) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            Icon(
                Icons.Default.Extension,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = AppColors.tertiaryIconColor(),
            )
            Text(
                text = stringResource("settings.agents.empty"),
                style = AppTextStyles.bodySecondary,
            )
            Text(
                text = stringResource("settings.agents.empty.hint"),
                style = AppTextStyles.caption,
            )

            Spacer(Modifier.height(Spacing.large))
            popularSkillReposList(onImportPopularRepo = onImportPopularRepo)
        }
    }
}

/**
 * Shared list of built-in [PopularSkillRepos] suggestions shown in both
 * [skillsMainEmptyState] (no skills imported yet) and [skillsMainSelectPrompt]
 * (skills already exist, but none selected) so the shortcut stays visible either way.
 */
@Composable
private fun popularSkillReposList(onImportPopularRepo: (String) -> Unit) {
    Text(
        text = stringResource("settings.agents.import.github.popular"),
        style = AppTextStyles.fieldLabel,
    )
    Column(
        modifier = Modifier.widthIn(max = 480.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        PopularSkillRepos.all.forEach { repo ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Spacing.micro),
                    ) {
                        Text(text = repo.name)
                        Text(
                            text = stringResource(repo.descriptionKey),
                            style = AppTextStyles.caption,
                        )
                    }
                    secondaryButton(
                        onClick = { onImportPopularRepo(repo.url) },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(stringResource("settings.agents.import.github.button"))
                    }
                }
            }
        }
    }
}

// ── Skill editor ──────────────────────────────────────────────────────────────

/**
 * Derives the actual on-disk relative path (from `skillsDir()`) that [skill]'s entry-file
 * content should be saved to. Extracted as a pure, non-Composable function so it's directly
 * unit-testable without a Compose runtime — see the two branches below for why this can't
 * just be recomputed from [SkillDefinition.relativePath] alone.
 *
 * @param skill     The skill whose entry file is being saved.
 * @param skillsDir Root skills directory, passed in (rather than read via [AskimoHome] here)
 *                  purely so tests can point this at an arbitrary temp directory.
 */
internal fun deriveSkillMdRelativePath(skill: SkillDefinition, skillsDir: Path): String {
    val isAlreadyFolderEntry = skill.absolutePath.fileName.toString().equals(SkillDefinition.SKILL_ENTRY, ignoreCase = true)
    return if (isAlreadyFolderEntry) {
        // Already a real, existing skill.md/SKILL.md entry file inside its own folder — write
        // back to the *exact* file on disk, preserving whatever case it already has, instead of
        // reconstructing a guessed path from the virtual relativePath. SkillRepository stores
        // relativePath as a *virtual* "<category>/<folder>.md" form for folder-based skills (see
        // SkillRepository's folder-loader), distinct from the real entry file's own path/case —
        // guessing SKILL_ENTRY's canonical case here would silently create a brand-new sibling
        // file next to an existing differently-cased entry on a case-sensitive filesystem, and
        // SkillRepository would then pick between the two nondeterministically (Files.list
        // order), so edits could appear lost.
        skill.absolutePath.relativeTo(skillsDir).toString().replace("\\", "/")
    } else {
        // A flat, single-file skill (not yet folder-based) — migrate it into a fresh
        // `<name>/SKILL.md` folder. Safe to use the canonical casing here since this
        // destination is guaranteed not to already exist.
        val withoutExt = skill.relativePath.removeSuffix(".md")
        "$withoutExt/${SkillDefinition.SKILL_ENTRY}"
    }
}

@Composable
internal fun skillEditorContent(
    skill: SkillDefinition,
    onSave: (relativePath: String, content: String) -> Unit,
) {
    // Derive the actual SKILL.md path.
    val skillMdRelativePath = remember(skill.relativePath, skill.absolutePath) {
        deriveSkillMdRelativePath(skill, AskimoHome.skillsDir())
    }

    // Read the raw skill.md body (not the merged content used for AI execution)
    val rawSkillMdBody = remember(skill.relativePath) {
        runCatching {
            stripFrontMatter(Files.readString(AskimoHome.skillsDir().resolve(skillMdRelativePath)))
        }.getOrDefault(skill.content)
    }

    var name by remember(skill.relativePath) { mutableStateOf(skill.name) }
    var description by remember(skill.relativePath) { mutableStateOf(skill.description) }
    var body by remember(skill.relativePath) { mutableStateOf(rawSkillMdBody) }

    // Inline edit state for name
    var isEditingName by remember(skill.relativePath) { mutableStateOf(false) }
    var nameInput by remember(skill.relativePath) { mutableStateOf(skill.name) }

    // Inline edit state for description
    var isEditingDesc by remember(skill.relativePath) { mutableStateOf(false) }
    var descInput by remember(skill.relativePath) { mutableStateOf(skill.description) }

    fun buildMarkdown(): String = buildString {
        appendLine("---")
        appendLine("name: $name")
        if (description.isNotBlank()) appendLine("description: $description")
        appendLine("---")
        append(body)
    }

    fun autoSave() {
        onSave(skillMdRelativePath, buildMarkdown())
    }

    fun commitName() {
        val trimmed = nameInput.trim()
        if (trimmed.isNotBlank()) {
            name = trimmed
        } else {
            nameInput = name
        }
        isEditingName = false
        autoSave()
    }

    fun commitDesc() {
        description = descInput.trim()
        isEditingDesc = false
        autoSave()
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.large)) {
        // ── Header: name (inline edit) · description (inline edit) ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.micro)) {
                inlineEditableRow(
                    displayText = name.ifBlank { stringResource("settings.agents.new.skill") },
                    textStyle = AppTextStyles.sectionTitle,
                    editContentDescription = "Edit name",
                    isEditing = isEditingName,
                    input = nameInput,
                    onInputChange = { nameInput = it },
                    onStartEdit = {
                        nameInput = name
                        isEditingName = true
                    },
                    onCommit = { commitName() },
                    onCancel = {
                        nameInput = name
                        isEditingName = false
                    },
                )
                inlineEditableRow(
                    displayText = description.ifBlank { stringResource("settings.agents.editor.description") },
                    textStyle = AppTextStyles.caption,
                    editContentDescription = "Edit description",
                    isEditing = isEditingDesc,
                    input = descInput,
                    onInputChange = { descInput = it },
                    onStartEdit = {
                        descInput = description
                        isEditingDesc = true
                    },
                    onCommit = { commitDesc() },
                    onCancel = {
                        descInput = description
                        isEditingDesc = false
                    },
                )
            }
        }

        systemPromptEditor(
            stateKey = skill.relativePath,
            body = body,
            onBodyChange = { body = it },
            onFocusLost = { autoSave() },
        )
    }
}

/** Returns [raw] without its leading `---` front matter block, or [raw] itself when there is none. */
internal fun stripFrontMatter(raw: String): String {
    val lines = raw.lines()
    if (lines.firstOrNull()?.trim() != "---") return raw
    val closingIdx = lines.drop(1).indexOfFirst { it.trim() == "---" }
    return if (closingIdx >= 0) lines.drop(closingIdx + 2).joinToString("\n") else raw
}

/** A line of text with an edit button that swaps to a text field with confirm and cancel buttons. */
@Composable
private fun inlineEditableRow(
    displayText: String,
    textStyle: TextStyle,
    editContentDescription: String,
    isEditing: Boolean,
    input: String,
    onInputChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onCommit: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isEditing) {
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                singleLine = true,
                textStyle = textStyle,
                colors = AppColors.outlinedTextFieldColors(),
                modifier = Modifier.weight(1f),
            )
            inlineEditIconButton(Icons.Default.Check, "Confirm", MaterialTheme.colorScheme.onSurface, onCommit)
            inlineEditIconButton(Icons.Default.Close, "Cancel", MaterialTheme.colorScheme.onSurfaceVariant, onCancel)
        } else {
            Text(
                text = displayText,
                style = textStyle,
                modifier = Modifier.weight(1f),
            )
            inlineEditIconButton(Icons.Default.Edit, editContentDescription, MaterialTheme.colorScheme.onSurfaceVariant, onStartEdit)
        }
    }
}

@Composable
private fun inlineEditIconButton(icon: ImageVector, description: String, tint: Color, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(14.dp), tint = tint)
    }
}

/** The system prompt with a Read / Edit toggle; [onFocusLost] fires when the edit field loses focus. */
@Composable
private fun systemPromptEditor(
    stateKey: String,
    body: String,
    onBodyChange: (String) -> Unit,
    onFocusLost: () -> Unit,
) {
    var isPreviewMode by remember(stateKey) { mutableStateOf(true) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = stringResource("settings.agents.editor.system.prompt"),
                    style = AppTextStyles.fieldLabel,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource("settings.agents.editor.system.prompt.hint"),
                    style = AppTextStyles.hint,
                )
            }
            readEditToggle(isPreviewMode = isPreviewMode, onToggle = { isPreviewMode = it })
        }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 260.dp),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Box(modifier = Modifier.padding(Spacing.large)) {
                if (isPreviewMode) {
                    revealingMarkdownText(
                        markdown = body.ifBlank { "*${stringResource("settings.agents.editor.system.prompt.placeholder")}*" },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    key(stateKey) {
                        val state = rememberSyncedTextFieldState(body, onBodyChange)
                        BasicTextField(
                            state = state,
                            modifier = Modifier.fillMaxWidth().onFocusLost(state, onBodyChange, onFocusLost),
                            textStyle = AppTextStyles.editor.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            decorator = { innerTextField ->
                                if (state.text.isEmpty()) {
                                    Text(
                                        text = stringResource("settings.agents.editor.system.prompt.placeholder"),
                                        style = AppTextStyles.editor.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                                    )
                                }
                                innerTextField()
                            },
                        )
                    }
                }
            }
        }
    }
}

// ── Generic file editor ──────────────────────────────────────────────────────

@Composable
internal fun fileEditorContent(
    leaf: SkillTreeNode.Leaf,
    onSave: (absolutePath: Path, content: String) -> Unit,
) {
    val initialContent = remember(leaf.path) {
        runCatching { Files.readString(leaf.absolutePath) }.getOrDefault("")
    }
    var body by remember(leaf.path) { mutableStateOf(initialContent) }
    val isMarkdown = leaf.name.endsWith(".md")
    // Start in edit mode for new/empty files; preview mode only for markdown with existing content
    var isPreviewMode by remember(leaf.path) { mutableStateOf(false) }
    val lineCount = body.lines().size

    // Inline rename state
    var isRenaming by remember(leaf.path) { mutableStateOf(false) }
    var renameInput by remember(leaf.path) { mutableStateOf(leaf.name) }
    // Track current display name (updated after successful rename)
    var currentName by remember(leaf.path) { mutableStateOf(leaf.name) }

    // Track the actual current absolute path (updates after rename)
    var currentAbsolutePath by remember(leaf.path) { mutableStateOf(leaf.absolutePath) }

    fun saveContent() {
        runCatching { Files.writeString(currentAbsolutePath, body) }
            .onFailure { log.warn("Failed to save skill file $currentAbsolutePath", it) }
        onSave(currentAbsolutePath, body)
    }

    fun commitRename() {
        val newName = renameInput.trim()
        if (newName.isNotBlank() && newName != currentName) {
            runCatching {
                val newAbsolute = leaf.absolutePath.parent.resolve(newName)
                Files.writeString(newAbsolute, body)
                Files.deleteIfExists(currentAbsolutePath)
                currentName = newName
                currentAbsolutePath = newAbsolute
                onSave(newAbsolute, body)
            }.onFailure { log.warn("Failed to rename skill file $currentAbsolutePath to $newName", it) }
        }
        isRenaming = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.large)) {
        fileEditorHeader(
            tooltipText = leaf.path,
            fileName = currentName,
            isRenaming = isRenaming,
            renameInput = renameInput,
            canRename = !leaf.isSkillEntry,
            showReadEditToggle = isMarkdown,
            isPreviewMode = isPreviewMode,
            onPreviewModeChange = { isPreviewMode = it },
            onRenameInputChange = { renameInput = it },
            onStartRename = {
                renameInput = currentName
                isRenaming = true
            },
            onCommitRename = { commitRename() },
            onCancelRename = {
                renameInput = currentName
                isRenaming = false
            },
        )

        fileEditorSurface(
            stateKey = leaf.path,
            body = body,
            onBodyChange = { body = it },
            showPreview = isMarkdown && isPreviewMode,
            onFocusLost = { saveContent() },
        )

        Text(
            text = if (lineCount == 1) {
                stringResource("settings.agents.editor.line.count").replace("{0}", "$lineCount")
            } else {
                stringResource("settings.agents.editor.line.count.plural").replace("{0}", "$lineCount")
            },
            style = AppTextStyles.hint,
        )
    }
}

/** The file emoji and name (with inline rename) on the left, and the Read / Edit toggle for markdown on the right. */
@Composable
private fun fileEditorHeader(
    tooltipText: String,
    fileName: String,
    isRenaming: Boolean,
    renameInput: String,
    canRename: Boolean,
    showReadEditToggle: Boolean,
    isPreviewMode: Boolean,
    onPreviewModeChange: (Boolean) -> Unit,
    onRenameInputChange: (String) -> Unit,
    onStartRename: () -> Unit,
    onCommitRename: () -> Unit,
    onCancelRename: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
            modifier = if (isRenaming) Modifier.fillMaxWidth() else Modifier.weight(1f),
        ) {
            themedTooltip(text = tooltipText) {
                Text(fileTypeEmoji(fileName), style = AppTextStyles.sectionTitle)
            }
            if (isRenaming) {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = onRenameInputChange,
                    singleLine = true,
                    textStyle = AppTextStyles.sectionTitle,
                    colors = AppColors.outlinedTextFieldColors(),
                    modifier = Modifier.weight(1f),
                )
                renameIconButton(Icons.Default.Check, "Confirm rename", MaterialTheme.colorScheme.onSurface, onCommitRename)
                renameIconButton(Icons.Default.Close, "Cancel rename", MaterialTheme.colorScheme.onSurfaceVariant, onCancelRename)
            } else {
                Text(
                    text = fileName,
                    style = AppTextStyles.sectionTitle,
                )
                if (canRename) {
                    IconButton(
                        onClick = onStartRename,
                        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "Rename file",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (showReadEditToggle && !isRenaming) {
            readEditToggle(isPreviewMode = isPreviewMode, onToggle = onPreviewModeChange)
        }
    }
}

@Composable
private fun renameIconButton(icon: ImageVector, description: String, tint: Color, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(16.dp), tint = tint)
    }
}

/**
 * Reports the field's text to [onTextChange] and then calls [onFocusLost] when the field loses focus. Edits reach
 * [onTextChange] asynchronously, so a keystroke right before the focus moves would otherwise be left out of the save.
 */
private fun Modifier.onFocusLost(state: TextFieldState, onTextChange: (String) -> Unit, onFocusLost: () -> Unit): Modifier = onFocusChanged { focus ->
    if (!focus.isFocused) {
        onTextChange(state.text.toString())
        onFocusLost()
    }
}

/**
 * The file body as rendered markdown when [showPreview] is set, otherwise as an editable text field. [stateKey]
 * identifies the file, so that another file gets a fresh field.
 */
@Composable
private fun fileEditorSurface(
    stateKey: String,
    body: String,
    onBodyChange: (String) -> Unit,
    showPreview: Boolean,
    onFocusLost: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 320.dp),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Box(modifier = Modifier.padding(Spacing.large).fillMaxSize()) {
            if (showPreview) {
                revealingMarkdownText(
                    markdown = body.ifBlank { "*${stringResource("settings.agents.editor.empty.file")}*" },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                key(stateKey) {
                    val state = rememberSyncedTextFieldState(body, onBodyChange)
                    BasicTextField(
                        state = state,
                        modifier = Modifier.fillMaxSize().onFocusLost(state, onBodyChange, onFocusLost),
                        textStyle = AppTextStyles.editor.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}

// ── Skills tree panel ─────────────────────────────────────────────────────────

@Composable
internal fun skillsTreePanel(
    tree: List<SkillTreeNode>,
    selectedSkill: SkillDefinition?,
    onSelectSkill: (SkillDefinition) -> Unit,
    onSelectFile: (SkillTreeNode.Leaf) -> Unit,
    onDeleteSkill: (SkillDefinition) -> Unit,
    onDeleteFile: (relativePath: String) -> Unit = {},
    onDeleteFolder: (folderRelativePath: String) -> Unit = {},
    onCollapse: () -> Unit,
    onNewSkill: () -> Unit,
    onImportFromGitHub: () -> Unit = {},
    onImportFromZip: () -> Unit = {},
    onExportAll: () -> Unit = {},
    onAddFileInFolder: (folderRelativePath: String) -> Unit = {},
    onAddFolderInFolder: (folderRelativePath: String) -> Unit = {},
    onDeleteAll: () -> Unit = {},
) {
    val scrollState = rememberScrollState()
    var isAddMenuVisible by remember { mutableStateOf(false) }
    var isDeleteAllConfirmVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val filteredTree = remember(tree, searchQuery) {
        filterSkillTree(tree, searchQuery)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Panel header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.medium, vertical = Spacing.medium),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource("settings.agents.skills.title"),
                style = AppTextStyles.itemTitle,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                // + dropdown button
                Box {
                    IconButton(
                        onClick = { isAddMenuVisible = true },
                        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add", modifier = Modifier.size(18.dp))
                    }
                    AppComponents.dropdownMenu(
                        expanded = isAddMenuVisible,
                        onDismissRequest = { isAddMenuVisible = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource("settings.agents.new.skill")) },
                            onClick = {
                                isAddMenuVisible = false
                                onNewSkill()
                            },
                            leadingIcon = { Icon(Icons.Default.Extension, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource("settings.agents.import.github")) },
                            onClick = {
                                isAddMenuVisible = false
                                onImportFromGitHub()
                            },
                            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource("settings.agents.import.zip")) },
                            onClick = {
                                isAddMenuVisible = false
                                onImportFromZip()
                            },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                    }
                }
                // Delete all button
                IconButton(
                    onClick = { isDeleteAllConfirmVisible = true },
                    modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete all skills", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                }
                // Export all button
                themedTooltip(text = stringResource("settings.agents.export.all")) {
                    IconButton(
                        onClick = onExportAll,
                        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(Icons.Default.Archive, contentDescription = stringResource("settings.agents.export.all"), modifier = Modifier.size(18.dp))
                    }
                }
                // Collapse button
                IconButton(
                    onClick = onCollapse,
                    modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "Collapse", modifier = Modifier.size(18.dp))
                }
            }
        }
        HorizontalDivider()

        appOutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text(stringResource("agents.view.search.placeholder")) },
            leadingIcon = {
                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            trailingIcon = {
                if (searchQuery.isNotBlank()) {
                    IconButton(
                        onClick = { searchQuery = "" },
                        modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource("agents.view.search.clear"), modifier = Modifier.size(14.dp))
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.small),
        )
        HorizontalDivider()

        if (isDeleteAllConfirmVisible) {
            deleteAllSkillsDialog(
                onDismiss = { isDeleteAllConfirmVisible = false },
                onConfirm = {
                    isDeleteAllConfirmVisible = false
                    onDeleteAll()
                },
            )
        }

        // Tree content
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = Spacing.small, vertical = Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.micro),
            ) {
                if (filteredTree.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (searchQuery.isBlank()) {
                                stringResource("settings.agents.empty")
                            } else {
                                stringResource("agents.view.empty.search")
                            },
                            style = AppTextStyles.caption,
                        )
                    }
                } else {
                    val treeActions = remember(
                        onSelectSkill,
                        onSelectFile,
                        onDeleteSkill,
                        onDeleteFile,
                        onDeleteFolder,
                        onAddFileInFolder,
                        onAddFolderInFolder,
                    ) {
                        SkillTreeActions(
                            onSelectSkill = onSelectSkill,
                            onSelectFile = onSelectFile,
                            onDeleteSkill = onDeleteSkill,
                            onDeleteFile = onDeleteFile,
                            onDeleteFolder = onDeleteFolder,
                            onAddFileInFolder = onAddFileInFolder,
                            onAddFolderInFolder = onAddFolderInFolder,
                        )
                    }
                    filteredTree.forEach { node ->
                        skillTreeNodeItem(
                            node = node,
                            selectedSkillPath = selectedSkill?.relativePath,
                            actions = treeActions,
                            forceExpanded = searchQuery.isNotBlank(),
                        )
                    }
                }
            }

            VerticalScrollbar(
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                adapter = rememberScrollbarAdapter(scrollState),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

/** The callbacks the skills tree reports to, bundled so one value can be passed down the tree's recursion. */
internal class SkillTreeActions(
    val onSelectSkill: (SkillDefinition) -> Unit,
    val onSelectFile: (SkillTreeNode.Leaf) -> Unit,
    val onDeleteSkill: (SkillDefinition) -> Unit,
    val onDeleteFile: (relativePath: String) -> Unit,
    val onDeleteFolder: (folderRelativePath: String) -> Unit,
    val onAddFileInFolder: (folderRelativePath: String) -> Unit,
    val onAddFolderInFolder: (folderRelativePath: String) -> Unit,
)

@Composable
internal fun skillTreeNodeItem(
    node: SkillTreeNode,
    depth: Int = 0,
    selectedSkillPath: String?,
    actions: SkillTreeActions,
    forceExpanded: Boolean = false,
) {
    when (node) {
        is SkillTreeNode.Category -> skillTreeCategoryItem(node, depth, selectedSkillPath, actions, forceExpanded)
        is SkillTreeNode.Leaf -> skillTreeLeafItem(node, depth, selectedSkillPath, actions)
    }
}

@Composable
private fun skillTreeCategoryItem(
    node: SkillTreeNode.Category,
    depth: Int,
    selectedSkillPath: String?,
    actions: SkillTreeActions,
    forceExpanded: Boolean,
) {
    var isExpanded by remember { mutableStateOf(true) }
    var isDeleteConfirmVisible by remember { mutableStateOf(false) }
    val folderSkill = if (node.isSkillFolder) node.skill else null
    val isExpandedNow = forceExpanded || isExpanded

    Column(modifier = Modifier.fillMaxWidth()) {
        skillCategoryRow(
            node = node,
            depth = depth,
            folderSkill = folderSkill,
            isSelected = folderSkill != null && selectedSkillPath == folderSkill.relativePath,
            isExpanded = isExpandedNow,
            onToggleExpanded = { if (!forceExpanded) isExpanded = !isExpanded },
            actions = actions,
            onRequestDelete = { isDeleteConfirmVisible = true },
        )
        if (isExpandedNow) {
            node.children.forEach { child ->
                skillTreeNodeItem(
                    node = child,
                    depth = depth + 1,
                    selectedSkillPath = selectedSkillPath,
                    actions = actions,
                    forceExpanded = forceExpanded,
                )
            }
        }
    }

    if (isDeleteConfirmVisible) {
        deleteFolderConfirmDialog(
            folderName = node.name,
            onDismiss = { isDeleteConfirmVisible = false },
            onConfirm = {
                isDeleteConfirmVisible = false
                actions.onDeleteFolder(node.path)
            },
        )
    }
}

/** A folder row: the expand arrow, the folder or skill icon and name, and, while hovered, its actions. */
@Composable
private fun skillCategoryRow(
    node: SkillTreeNode.Category,
    depth: Int,
    folderSkill: SkillDefinition?,
    isSelected: Boolean,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    actions: SkillTreeActions,
    onRequestDelete: () -> Unit,
) {
    var isAddMenuVisible by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isSkillFolder = folderSkill != null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(selectedRowColor(isSelected), shape = MaterialTheme.shapes.small)
            .hoverable(interactionSource)
            .clickable { if (folderSkill != null) actions.onSelectSkill(folderSkill) else onToggleExpanded() }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(start = (depth * 12).dp, top = Spacing.extraSmall, bottom = Spacing.extraSmall, end = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        skillCategoryArrow(hasChildren = node.children.isNotEmpty(), isExpanded = isExpanded, onToggleExpanded = onToggleExpanded)
        Icon(
            if (isSkillFolder) Icons.Default.Extension else Icons.Default.FolderOpen,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = node.name,
            color = if (isSkillFolder) AppTextStyles.primaryContent else AppTextStyles.secondaryContent,
            fontWeight = if (isSkillFolder) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (isHovered || isAddMenuVisible) {
            skillCategoryActions(
                node = node,
                isAddMenuVisible = isAddMenuVisible,
                onAddMenuVisibleChange = { isAddMenuVisible = it },
                actions = actions,
                onRequestDelete = onRequestDelete,
            )
        }
    }
}

@Composable
private fun skillCategoryArrow(hasChildren: Boolean, isExpanded: Boolean, onToggleExpanded: () -> Unit) {
    if (hasChildren) {
        Icon(
            if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = if (isExpanded) "Collapse" else "Expand",
            modifier = Modifier.size(14.dp).clickable(onClick = onToggleExpanded),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Spacer(Modifier.size(14.dp))
    }
}

/** The add (file or folder), open and delete buttons of a hovered folder row. */
@Composable
private fun skillCategoryActions(
    node: SkillTreeNode.Category,
    isAddMenuVisible: Boolean,
    onAddMenuVisibleChange: (Boolean) -> Unit,
    actions: SkillTreeActions,
    onRequestDelete: () -> Unit,
) {
    Box {
        skillTreeActionButton(Icons.Default.Add, "Add", MaterialTheme.colorScheme.onSurfaceVariant) { onAddMenuVisibleChange(true) }
        AppComponents.dropdownMenu(
            expanded = isAddMenuVisible,
            onDismissRequest = { onAddMenuVisibleChange(false) },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource("settings.agents.add.file")) },
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp)) },
                onClick = {
                    onAddMenuVisibleChange(false)
                    actions.onAddFileInFolder(node.path)
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
            DropdownMenuItem(
                text = { Text(stringResource("settings.agents.add.folder")) },
                leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp)) },
                onClick = {
                    onAddMenuVisibleChange(false)
                    actions.onAddFolderInFolder(node.path)
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
        }
    }
    skillTreeActionButton(Icons.Default.FolderOpen, "Open folder", MaterialTheme.colorScheme.onSurfaceVariant) {
        openSkillsFolder(AskimoHome.skillsDir().resolve(node.path))
    }
    skillTreeActionButton(Icons.Default.Delete, "Delete", MaterialTheme.colorScheme.error, onClick = onRequestDelete)
}

@Composable
private fun skillTreeActionButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    iconSize: Dp = 12.dp,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(iconSize), tint = tint)
    }
}

@Composable
private fun selectedRowColor(isSelected: Boolean): Color = if (isSelected) AppColors.surfaceColor(AppColors.Elevation.SELECTED) else Color.Transparent

@Composable
private fun skillTreeLeafItem(
    node: SkillTreeNode.Leaf,
    depth: Int,
    selectedSkillPath: String?,
    actions: SkillTreeActions,
) {
    val isSelected = isLeafSelected(node, selectedSkillPath)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var isDeleteConfirmVisible by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (depth * 12).dp)
            .background(selectedRowColor(isSelected), shape = MaterialTheme.shapes.small)
            .hoverable(interactionSource)
            .clickable { actions.onSelectFile(node) }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = if (node.isSkillEntry) "📋" else fileTypeEmoji(node.name),
                style = AppTextStyles.hint,
            )
            skillLeafLabel(node, isSelected)
        }
        if (isHovered && !node.isSkillEntry) {
            skillTreeActionButton(Icons.Default.Delete, "Delete", MaterialTheme.colorScheme.error, iconSize = 11.dp) {
                isDeleteConfirmVisible = true
            }
        }
    }

    if (isDeleteConfirmVisible) {
        deleteFileConfirmDialog(
            fileName = node.name,
            onDismiss = { isDeleteConfirmVisible = false },
            onConfirm = {
                isDeleteConfirmVisible = false
                val skill = node.skill
                if (skill != null) actions.onDeleteSkill(skill) else actions.onDeleteFile(node.path)
            },
        )
    }
}

@Composable
private fun skillLeafLabel(node: SkillTreeNode.Leaf, isSelected: Boolean) {
    Column {
        Text(
            text = node.name,
            fontWeight = if (isSelected || node.isSkillEntry) FontWeight.SemiBold else FontWeight.Normal,
            color = AppTextStyles.primaryContent,
        )
        val entryDescription = node.skill?.run { description.takeIf { node.isSkillEntry && it.isNotBlank() } }
        if (entryDescription != null) {
            Text(
                text = entryDescription,
                style = AppTextStyles.hint,
                maxLines = 1,
            )
        }
    }
}

internal fun isLeafSelected(leaf: SkillTreeNode.Leaf, selectedSkillPath: String?): Boolean {
    val skill = leaf.skill
    return selectedSkillPath == leaf.path || (skill != null && selectedSkillPath == skill.relativePath)
}

internal fun fileTypeEmoji(fileName: String): String = when {
    fileName.endsWith(".md") -> "📄"
    fileName.endsWith(".java") || fileName.endsWith(".kt") -> "☕"
    fileName.endsWith(".json") -> "🔧"
    fileName.endsWith(".txt") -> "📃"
    else -> "📎"
}

internal fun filterSkillTree(
    tree: List<SkillTreeNode>,
    query: String,
): List<SkillTreeNode> {
    val normalizedQuery = query.trim().lowercase()
    if (normalizedQuery.isBlank()) return tree

    fun SkillTreeNode.matchesSelf(): Boolean = when (this) {
        is SkillTreeNode.Category -> {
            name.lowercase().contains(normalizedQuery) ||
                path.lowercase().contains(normalizedQuery) ||
                skill?.run { name.lowercase().contains(normalizedQuery) } == true ||
                skill?.run { description.lowercase().contains(normalizedQuery) } == true
        }

        is SkillTreeNode.Leaf -> {
            name.lowercase().contains(normalizedQuery) ||
                path.lowercase().contains(normalizedQuery) ||
                skill?.run { name.lowercase().contains(normalizedQuery) } == true ||
                skill?.run { description.lowercase().contains(normalizedQuery) } == true
        }
    }

    fun filterNode(node: SkillTreeNode): SkillTreeNode? = when (node) {
        is SkillTreeNode.Leaf -> if (node.matchesSelf()) node else null

        is SkillTreeNode.Category -> {
            val filteredChildren = node.children.mapNotNull(::filterNode)
            if (node.matchesSelf() || filteredChildren.isNotEmpty()) {
                node.copy(children = filteredChildren)
            } else {
                null
            }
        }
    }

    return tree.mapNotNull(::filterNode)
}

@Composable
private fun readEditToggle(
    isPreviewMode: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        // Read (preview) segment
        previewEditSegmentButton(
            isPreview = true,
            label = stringResource("settings.agents.editor.mode.read"),
            icon = Icons.Default.Visibility,
            isActive = isPreviewMode,
            hasBorderStart = false,
            onToggle = onToggle,
        )
        // Edit segment
        previewEditSegmentButton(
            isPreview = false,
            label = stringResource("settings.agents.editor.mode.edit"),
            icon = Icons.Default.Edit,
            isActive = !isPreviewMode,
            hasBorderStart = true,
            onToggle = onToggle,
        )
    }
}

@Composable
private fun previewEditSegmentButton(
    isPreview: Boolean,
    label: String,
    icon: ImageVector,
    isActive: Boolean,
    hasBorderStart: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Box(
        modifier = Modifier
            .background(
                if (isActive) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    AppColors.surfaceColor(AppColors.Elevation.RAISED)
                },
            )
            .then(
                if (hasBorderStart) {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RectangleShape)
                } else {
                    Modifier
                },
            )
            .clickable { onToggle(isPreview) }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(13.dp),
                tint = AppTextStyles.primaryContent,
            )
            Text(
                text = label,
                style = AppTextStyles.hint,
            )
        }
    }
}

private fun openSkillsFolder(path: Path) {
    val _ = runCatching { Desktop.getDesktop().open(path.toFile().apply { mkdirs() }) }
}

// ── Dialogs ───────────────────────────────────────────────────────────────────

@Composable
private fun importFromGitHubDialog(
    onDismiss: () -> Unit,
    onImported: (message: String) -> Unit,
    initialRepoUrl: String = "",
) {
    val scope = rememberCoroutineScope()
    val importSuccessTemplate = stringResource("settings.agents.import.success.message")
    var repoUrl by remember { mutableStateOf(initialRepoUrl) }
    var isImporting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AppComponents.alertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        title = { Text(stringResource("settings.agents.import.github")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(
                    text = stringResource("settings.agents.import.github.description"),
                    style = AppTextStyles.caption,
                )

                appOutlinedTextField(
                    value = repoUrl,
                    onValueChange = { url ->
                        repoUrl = url
                        errorMessage = null
                    },
                    label = { Text(stringResource("settings.agents.import.github.url.label")) },
                    placeholder = { Text("https://github.com/user/my-skills") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isImporting,
                )

                errorMessage?.let { message ->
                    inlineErrorMessage(message)
                }
            }
        },
        confirmButton = {
            primaryButton(
                onClick = {
                    scope.launch {
                        isImporting = true
                        errorMessage = null
                        val result = withContext(Dispatchers.IO) {
                            SkillImporter.importFromGitHub(repoUrl.trim())
                        }
                        when (result) {
                            is SkillImporter.ImportResult.Success -> {
                                onImported(
                                    importSuccessTemplate
                                        .replace("{0}", result.skillCount.toString())
                                        .replace("{1}", result.targetDir.fileName.toString()),
                                )
                            }

                            is SkillImporter.ImportResult.Failure -> {
                                errorMessage = result.message
                                isImporting = false
                            }
                        }
                    }
                },
                enabled = repoUrl.isNotBlank() && !isImporting,
            ) {
                Text(if (isImporting) stringResource("settings.agents.import.github.importing") else stringResource("settings.agents.import.github.button"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss, enabled = !isImporting) {
                Text(stringResource("action.cancel"))
            }
        },
    )
}

@Composable
private fun importFromZipDialog(
    onDismiss: () -> Unit,
    onImported: (message: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val importSuccessTemplate = stringResource("settings.agents.import.success.message")
    val zipPickerTitle = stringResource("settings.agents.import.zip.picker.title")
    var selectedZipPath by remember { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AppComponents.alertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        title = { Text(stringResource("settings.agents.import.zip")) },
        text = {
            importZipDialogBody(
                selectedZipPath = selectedZipPath,
                errorMessage = errorMessage,
                isImporting = isImporting,
                onPick = {
                    if (!isImporting) {
                        errorMessage = null
                        scope.launch {
                            FileDialogUtils.pickFilePath(title = zipPickerTitle, extensions = listOf("zip"))
                                ?.let { selectedZipPath = it }
                        }
                    }
                },
            )
        },
        confirmButton = {
            primaryButton(
                onClick = {
                    selectedZipPath?.let { path ->
                        isImporting = true
                        errorMessage = null
                        scope.launch {
                            importSkillsZip(
                                zipPath = path,
                                successTemplate = importSuccessTemplate,
                                onImported = onImported,
                                onFailed = { message ->
                                    errorMessage = message
                                    isImporting = false
                                },
                            )
                        }
                    }
                },
                enabled = selectedZipPath != null && !isImporting,
            ) {
                Text(stringResource(if (isImporting) "settings.agents.import.zip.importing" else "settings.agents.import.zip.button"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss, enabled = !isImporting) {
                Text(stringResource("action.cancel"))
            }
        },
    )
}

@Composable
private fun importZipDialogBody(
    selectedZipPath: String?,
    errorMessage: String?,
    isImporting: Boolean,
    onPick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(
            text = stringResource("settings.agents.import.zip.description"),
            style = AppTextStyles.caption,
        )

        secondaryButton(onClick = onPick, enabled = !isImporting) {
            Text(stringResource("settings.agents.import.zip.pick.button"))
        }

        selectedZipPath?.let { path ->
            Text(
                text = Path.of(path).fileName.toString(),
                style = AppTextStyles.hint,
            )
        }

        errorMessage?.let { message ->
            inlineErrorMessage(message)
        }
    }
}

/** Imports the skills in [zipPath] off the main thread, then reports either [onImported] or [onFailed]. */
internal suspend fun importSkillsZip(
    zipPath: String,
    successTemplate: String,
    onImported: (message: String) -> Unit,
    onFailed: (message: String) -> Unit,
) {
    val result = withContext(Dispatchers.IO) {
        SkillImporter.importFromZip(Path.of(zipPath))
    }
    when (result) {
        is SkillImporter.ImportResult.Success -> onImported(
            successTemplate
                .replace("{0}", result.skillCount.toString())
                .replace("{1}", result.targetDir.fileName.toString()),
        )

        is SkillImporter.ImportResult.Failure -> onFailed(result.message)
    }
}

/**
 * Triggers a native "save as" picker for a `.zip` destination, then exports every skill
 * under [AskimoHome.skillsDir] into it via [SkillExporter.exportAll].
 * If the user cancels the picker, the dialog closes with no further action.
 */
@Composable
private fun exportAllSkillsDialog(
    onDismiss: () -> Unit,
) {
    val savePickerTitle = stringResource("settings.agents.export.picker.title")
    val exportSuccessTemplate = stringResource("settings.agents.export.success.message")
    var exportSuccessMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val successMessage = exportSuccessMessage
    val exportError = errorMessage
    when {
        successMessage != null -> {
            importSuccessDialog(
                message = successMessage,
                onDismiss = onDismiss,
            )
        }

        exportError != null -> {
            AppComponents.alertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource("settings.agents.export.failed.title")) },
                text = { Text(text = exportError, style = AppTextStyles.body) },
                confirmButton = {
                    primaryButton(onClick = onDismiss) { Text(stringResource("action.ok")) }
                },
            )
        }

        else -> {
            // The picker opens immediately when this dialog is shown (no confirm-button
            // gesture needed, unlike the GitHub/ZIP import dialogs) — both the file pick and
            // the export itself run inside this single effect.
            LaunchedEffect(Unit) {
                val target = FileDialogUtils.pickSavePath(
                    suggestedName = "askimo-skills",
                    extension = "zip",
                    title = savePickerTitle,
                )
                if (target == null) {
                    onDismiss()
                } else {
                    val result = withContext(Dispatchers.IO) {
                        SkillExporter.exportAll(target.toPath())
                    }
                    when (result) {
                        is SkillExporter.ExportResult.Success -> {
                            exportSuccessMessage = exportSuccessTemplate
                                .replace("{0}", result.skillCount.toString())
                                .replace("{1}", result.zipFile.toString())
                        }

                        is SkillExporter.ExportResult.Failure -> {
                            errorMessage = result.message
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun addFileInFolderDialog(
    parentPath: String,
    onDismiss: () -> Unit,
    onConfirm: (fileName: String) -> Unit,
) {
    var fileName by remember { mutableStateOf("") }
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("settings.agents.add.file")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(
                    text = "📁 $parentPath/",
                    style = AppTextStyles.hint,
                )
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text(stringResource("settings.agents.add.file.name")) },
                    placeholder = { Text("notes.md") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            primaryButton(
                onClick = { onConfirm(fileName.trim()) },
                enabled = fileName.isNotBlank(),
            ) { Text(stringResource("action.create")) }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("action.cancel"))
            }
        },
    )
}

@Composable
private fun addFolderInFolderDialog(
    parentPath: String,
    onDismiss: () -> Unit,
    onConfirm: (folderName: String) -> Unit,
) {
    var folderName by remember { mutableStateOf("") }
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("settings.agents.add.folder")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(
                    text = "📁 $parentPath/",
                    style = AppTextStyles.hint,
                )
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it.replace(" ", "-").lowercase() },
                    label = { Text(stringResource("settings.agents.add.folder.name")) },
                    placeholder = { Text("examples") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            primaryButton(
                onClick = { onConfirm(folderName.trim()) },
                enabled = folderName.isNotBlank(),
            ) { Text(stringResource("action.create")) }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("action.cancel"))
            }
        },
    )
}

@Composable
private fun deleteFileConfirmDialog(
    fileName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("settings.agents.delete.file.title")) },
        text = {
            Text(
                text = stringResource("settings.agents.delete.file.confirm").replace("{0}", fileName),
                style = AppTextStyles.body,
            )
        },
        confirmButton = {
            dangerButton(onClick = onConfirm) { Text(stringResource("action.delete")) }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) { Text(stringResource("action.cancel")) }
        },
    )
}

@Composable
private fun deleteFolderConfirmDialog(
    folderName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("settings.agents.delete.folder.title")) },
        text = {
            Text(
                text = stringResource("settings.agents.delete.folder.confirm").replace("{0}", folderName),
                style = AppTextStyles.body,
            )
        },
        confirmButton = {
            dangerButton(onClick = onConfirm) { Text(stringResource("action.delete")) }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) { Text(stringResource("action.cancel")) }
        },
    )
}

@Composable
private fun deleteAllSkillsDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("settings.agents.delete.all.title")) },
        text = {
            Text(
                text = stringResource("settings.agents.delete.all.confirm"),
                style = AppTextStyles.body,
            )
        },
        confirmButton = {
            dangerButton(onClick = onConfirm) { Text(stringResource("action.delete")) }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) { Text(stringResource("action.cancel")) }
        },
    )
}

@Composable
private fun importSuccessDialog(
    message: String,
    onDismiss: () -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("settings.agents.import.success.title")) },
        text = {
            Text(
                text = message,
                style = AppTextStyles.body,
            )
        },
        confirmButton = {
            primaryButton(
                onClick = onDismiss,
            ) { Text(stringResource("action.ok")) }
        },
    )
}
