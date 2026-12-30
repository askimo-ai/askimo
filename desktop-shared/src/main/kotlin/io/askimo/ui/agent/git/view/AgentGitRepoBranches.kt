/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsTag
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.agent.git.model.gitSwitchBranchDetail
import io.askimo.ui.agent.git.model.gitSwitchBranches
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.agent.git.state.GitRepoBranchSelection
import io.askimo.ui.agent.git.state.GitRepoBrowserState
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip

internal const val GIT_REPO_BRANCHES_LIST_TEST_TAG = "agentGitRepoBranchesList"
internal const val GIT_REPO_DETACHED_ROW_TEST_TAG = "agentGitRepoDetachedRow"

/** Followed by `-` and the branch's full ref name. */
internal const val GIT_REPO_BRANCH_ROW_TEST_TAG = "agentGitRepoBranch"

/** Followed by `-` and the branch's full ref name. */
internal const val GIT_REPO_BRANCH_SWITCH_TEST_TAG = "agentGitRepoBranchSwitch"

/** Followed by `-` and the branch's full ref name; the detached row's is followed by `-HEAD`. */
internal const val GIT_REPO_BRANCH_MENU_TEST_TAG = "agentGitRepoBranchMenu"

/** Followed by `-` and the stash's index. */
internal const val GIT_REPO_STASH_ROW_TEST_TAG = "agentGitRepoStashRow"

/** Followed by the tag's full ref name. */
internal const val GIT_REPO_TAG_ROW_TEST_TAG = "agentGitRepoTagRow"

/** Followed by the tag's full ref name. */
internal const val GIT_REPO_TAG_MENU_TEST_TAG = "agentGitRepoTagMenu"

/**
 * The Repository dialog's Branches column: New branch, then the local branches, with the checked-out one in bold, the
 * remote ones, tags, and stashes, each list loaded when the column first shows and again on each refresh. Clicking a
 * row shows it in the History column; clicking the checked-out branch shows it again. Double-clicking a branch, or its
 * Switch icon, which shows on the selected row and on hover, switches to it through [switch], with the working tree's
 * [uncommitted] count. Every remote branch can be viewed, but only those that no local branch tracks can be switched
 * to, which creates the local one. [switch] is null while an operation is in progress, which hides switching and New
 * branch; [block] disables them. With a [menu], a right-click on a branch or the detached row, or its ⋮ button, opens
 * its menu ([gitBranchMenuEntries]), and on a tag its menu ([gitTagMenuEntries]); stashes have no menu.
 */
@Composable
internal fun gitRepoBranches(
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    browser: GitRepoBrowserState,
    switch: GitSwitchFlow?,
    uncommitted: VcsRepoResult<Int>?,
    block: GitWriteBlock?,
    menu: GitBranchMenuContext? = null,
) {
    val branches = state.branches
    val tags = state.tags
    val stashes = state.stashes
    LaunchedEffect(state) {
        state.loadBranches()
        state.loadTags()
        state.loadStashList()
    }
    var isRemoteOpen by rememberSaveable { mutableStateOf(true) }
    var isTagsOpen by rememberSaveable { mutableStateOf(true) }
    var isStashesOpen by rememberSaveable { mutableStateOf(true) }
    Column(modifier = Modifier.fillMaxSize()) {
        gitRepoBranchesHeader(summary, block, onNewBranch = switch?.let { it::startNewBranch })
        val listState = rememberLazyListState()
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag(GIT_REPO_BRANCHES_LIST_TEST_TAG)) {
                val selection = browser.selection
                gitRepoDetachedRow(summary, browser, menu)
                val switchable = (branches as? VcsRepoResult.Ok)?.run { gitSwitchBranches(value).mapTo(HashSet()) { it.ref.fullName } }.orEmpty()
                val onSwitch = switch?.let { flow -> { branch: VcsBranch -> flow.switchTo(branch, uncommitted) } }
                val rows = GitRepoBranchRows(selection, switchable, block, onSwitch, menu) {
                    browser.selection = if (it.isCurrent) GitRepoBranchSelection.Head else GitRepoBranchSelection.Branch(it)
                }
                gitRepoBranchLists(branches, rows, isRemoteOpen, onToggleRemote = { isRemoteOpen = !isRemoteOpen }, onRetry = state::loadBranches)
                item { gitRepoSectionHeader(GitRepoBranchesSection.TAGS, isTagsOpen) { isTagsOpen = !isTagsOpen } }
                if (isTagsOpen) gitRepoTagSection(tags, selection, browser, menu, onRetry = state::loadTags)
                item { gitRepoSectionHeader(GitRepoBranchesSection.STASHES, isStashesOpen) { isStashesOpen = !isStashesOpen } }
                if (isStashesOpen) gitRepoStashSection(stashes, selection, browser, onRetry = state::loadStashList)
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

/** The checked-out commit, first in the list, when no branch is checked out; a [menu] gives it New Branch and Copy Commit ID. */
private fun LazyListScope.gitRepoDetachedRow(summary: VcsRepoSummary, browser: GitRepoBrowserState, menu: GitBranchMenuContext?) {
    val head = summary.headOid
    if (summary.branch != null || head == null) return
    item {
        val entries: @Composable () -> List<AppContextMenuItem> = { menu?.let { gitDetachedMenuEntries(head, it) }.orEmpty() }
        gitRepoBranchRow(
            name = stringResource("agents.workspace.gitRepo.detached", head.take(GIT_SHORT_ID_LENGTH)),
            detail = null,
            isCurrent = true,
            isSelected = browser.selection == GitRepoBranchSelection.Head,
            switchAction = null,
            testTag = GIT_REPO_DETACHED_ROW_TEST_TAG,
            onClick = { browser.selection = GitRepoBranchSelection.Head },
            menuEntries = entries.takeIf { menu != null },
            menuTestTag = "$GIT_REPO_BRANCH_MENU_TEST_TAG-HEAD",
        )
    }
}

/** The local branches, then the remote ones under a header that [onToggleRemote] opens and closes; or why there are none. */
private fun LazyListScope.gitRepoBranchLists(
    branches: VcsRepoResult<List<VcsBranch>>?,
    rows: GitRepoBranchRows,
    isRemoteOpen: Boolean,
    onToggleRemote: () -> Unit,
    onRetry: () -> Unit,
) {
    when (branches) {
        null -> item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.branches.loading"), isLoading = true) }

        is VcsRepoResult.Failed -> item {
            gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.failed", branches.message), onRetry = onRetry)
        }

        VcsRepoResult.Unavailable -> item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.unavailable")) }

        is VcsRepoResult.Ok -> {
            val (remote, local) = branches.value.partition { it.isRemote }
            gitRepoBranchSection(GitRepoBranchesSection.LOCAL, local, rows)
            if (remote.isNotEmpty()) {
                item { gitRepoSectionHeader(GitRepoBranchesSection.REMOTE, isRemoteOpen, onToggleRemote) }
                if (isRemoteOpen) gitRepoBranchSection(section = null, remote, rows)
            }
        }
    }
}

/** "Branches", and New branch from the checked-out branch or commit with [onNewBranch]; there is none before the first commit. */
@Composable
private fun gitRepoBranchesHeader(summary: VcsRepoSummary, block: GitWriteBlock?, onNewBranch: ((String) -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.small, end = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource("agents.workspace.gitRepo.branches.title"),
            style = AppTextStyles.itemTitle.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.weight(1f),
        )
        val head = summary.headOid
        if (head != null && onNewBranch != null) gitRepoNewBranchButton(summary, block) { onNewBranch(head) }
    }
}

@Composable
private fun gitRepoNewBranchButton(summary: VcsRepoSummary, block: GitWriteBlock?, onClick: () -> Unit) {
    val isEnabled = block == null
    val label = stringResource("agents.workspace.gitRepo.switch.newBranch", gitBranchLogLabel(summary))
    themedTooltip(text = block?.let { stringResource(it.messageKey) } ?: label) {
        IconButton(
            onClick = onClick,
            enabled = isEnabled,
            modifier = Modifier
                .size(28.dp)
                .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
                .testTag(GIT_SWITCH_NEW_BRANCH_TEST_TAG),
        ) {
            Icon(Icons.Default.Add, contentDescription = label, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * What every branch row of one list needs: the selection, the branches that can be switched to, the actions, and
 * the [menu]'s context.
 */
private class GitRepoBranchRows(
    val selection: GitRepoBranchSelection,
    val switchable: Set<String>,
    val block: GitWriteBlock?,
    val onSwitch: ((VcsBranch) -> Unit)?,
    val menu: GitBranchMenuContext?,
    val onView: (VcsBranch) -> Unit,
)

private fun LazyListScope.gitRepoBranchSection(section: GitRepoBranchesSection?, branches: List<VcsBranch>, rows: GitRepoBranchRows) {
    if (section != null) item { gitRepoSectionHeader(section, isOpen = null, onToggle = null) }
    items(branches, key = { it.ref.fullName }) { branch ->
        val isSelected = when (val selection = rows.selection) {
            GitRepoBranchSelection.Head -> branch.isCurrent
            is GitRepoBranchSelection.Branch -> selection.branch.ref.fullName == branch.ref.fullName
            is GitRepoBranchSelection.Tag -> false
            is GitRepoBranchSelection.Stash -> false
        }
        val isSwitchable = !branch.isCurrent && branch.ref.fullName in rows.switchable
        val onSwitch = rows.onSwitch?.takeIf { isSwitchable }
        val menu = rows.menu
        val entries: @Composable () -> List<AppContextMenuItem> = { menu?.let { gitBranchMenuEntries(branch, isSwitchable, it) }.orEmpty() }
        gitRepoBranchRow(
            name = branch.ref.shortName,
            detail = gitSwitchBranchDetail(branch),
            isCurrent = branch.isCurrent,
            isSelected = isSelected,
            switchAction = onSwitch?.let { GitRepoSwitchAction(branch.ref.shortName, rows.block) { it(branch) } },
            testTag = "$GIT_REPO_BRANCH_ROW_TEST_TAG-${branch.ref.fullName}",
            switchTestTag = "$GIT_REPO_BRANCH_SWITCH_TEST_TAG-${branch.ref.fullName}",
            onClick = { rows.onView(branch) },
            menuEntries = entries.takeIf { menu != null },
            menuTestTag = "$GIT_REPO_BRANCH_MENU_TEST_TAG-${branch.ref.fullName}",
        )
    }
}

/** Switching to the branch named [name]; [block] disables it with its reason. */
private class GitRepoSwitchAction(val name: String, val block: GitWriteBlock?, val onSwitch: () -> Unit)

/**
 * A row of the Branches column. Its [name] is in bold when [isCurrent], and shows whole to the right while it is cut;
 * its [detail] is the "↑2 ↓1" of [gitSwitchBranchDetail]. With a [switchAction], double-clicking the row switches, and
 * so does the Switch icon, which shows on the selected row and on hover. With [menuEntries], a right-click opens the
 * row's menu, and so does its ⋮ button, which shows beside the Switch icon.
 */
@Composable
private fun gitRepoBranchRow(
    name: String,
    detail: String?,
    isCurrent: Boolean,
    isSelected: Boolean,
    switchAction: GitRepoSwitchAction?,
    testTag: String,
    onClick: () -> Unit,
    switchTestTag: String? = null,
    menuEntries: (@Composable () -> List<AppContextMenuItem>)? = null,
    menuTestTag: String? = null,
    nameStyle: TextStyle? = null,
) {
    val rowMenu = remember { GitRowMenu() }
    val menu = rowMenu.takeIf { menuEntries != null }
    gitRowWithMenu(menu, entries = { menuEntries?.invoke().orEmpty() }, modifier = Modifier.fillMaxWidth()) {
        gitRepoBranchRowContent(name, detail, isCurrent, isSelected, switchAction, testTag, onClick, switchTestTag, menu, menuTestTag, nameStyle)
    }
}

@Composable
private fun gitRepoBranchRowContent(
    name: String,
    detail: String?,
    isCurrent: Boolean,
    isSelected: Boolean,
    switchAction: GitRepoSwitchAction?,
    testTag: String,
    onClick: () -> Unit,
    switchTestTag: String?,
    menu: GitRowMenu?,
    menuTestTag: String?,
    nameStyle: TextStyle?,
) {
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    val background = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    // Read when the second press comes, so the detector keeps running while the first click recomposes the row.
    val currentSwitch by rememberUpdatedState(switchAction?.takeIf { it.block == null })
    var isNameCut by remember(name) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .hoverable(interaction)
            .pointerInput(Unit) { detectDoubleClick { currentSwitch?.onSwitch() } }
            .clickable(role = Role.Button, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .testTag(testTag)
            .padding(start = Spacing.small, end = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Box(modifier = Modifier.weight(1f).padding(vertical = Spacing.extraSmall)) {
            themedTooltip(text = if (isNameCut) name else "", placement = TooltipPlacement.RIGHT, modifier = Modifier.keepTextInRow(name)) {
                Text(
                    text = name,
                    style = nameStyle ?: AppTextStyles.body,
                    fontWeight = if (isCurrent) FontWeight.Bold else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { isNameCut = it.hasVisualOverflow },
                )
            }
        }
        detail?.let { Text(text = gitRepoAheadBehindText(it), style = AppTextStyles.hint, maxLines = 1) }
        if (switchAction != null && (isSelected || isHovered)) gitRepoSwitchIcon(switchAction, switchTestTag)
        if (menu != null && (isSelected || isHovered)) gitRowMenuButton(menu, testTag = menuTestTag)
    }
}

@Composable
private fun gitRepoSwitchIcon(action: GitRepoSwitchAction, testTag: String?) {
    val isEnabled = action.block == null
    val label = stringResource("agents.workspace.gitRepo.branches.switch", action.name)
    themedTooltip(text = action.block?.let { stringResource(it.messageKey) } ?: label, placement = TooltipPlacement.RIGHT) {
        IconButton(
            onClick = action.onSwitch,
            enabled = isEnabled,
            modifier = Modifier
                .size(24.dp)
                .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.AltRoute,
                contentDescription = label,
                tint = if (isEnabled) AppColors.categoricalColors(AppColors.CategoricalHue.MAGENTA).fill else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** "↑2 ↓1" with the commits to push (↑) in green and those to pull (↓) in amber. */
@Composable
private fun gitRepoAheadBehindText(detail: String): AnnotatedString {
    val ahead = AppColors.categoricalColors(AppColors.CategoricalHue.GREEN).fill
    val behind = AppColors.categoricalColors(AppColors.CategoricalHue.AMBER).fill
    return buildAnnotatedString {
        detail.split(' ').forEachIndexed { index, count ->
            if (index > 0) append(' ')
            withStyle(SpanStyle(color = if (count.startsWith('↑')) ahead else behind)) { append(count) }
        }
    }
}

/** The Branches column's sections, each told apart by its icon and color. */
private enum class GitRepoBranchesSection(val titleKey: String, val icon: ImageVector, val hue: AppColors.CategoricalHue) {
    LOCAL("agents.workspace.gitRepo.branches.local", Icons.Default.Computer, AppColors.CategoricalHue.GREEN),
    REMOTE("agents.workspace.gitRepo.branches.remote", Icons.Default.Cloud, AppColors.CategoricalHue.INDIGO),
    TAGS("agents.workspace.gitRepo.branches.tags", Icons.Default.LocalOffer, AppColors.CategoricalHue.TEAL),
    STASHES("agents.workspace.gitRepo.branches.stashes", Icons.Default.Inventory2, AppColors.CategoricalHue.OLIVE),
}

/**
 * A [section]'s icon and title in its color; with [onToggle], it opens and closes the section, and [isOpen] turns its
 * chevron.
 */
@Composable
private fun gitRepoSectionHeader(section: GitRepoBranchesSection, isOpen: Boolean?, onToggle: (() -> Unit)?) {
    val clickable = if (onToggle != null) Modifier.clickable(role = Role.Button, onClick = onToggle).pointerHoverIcon(PointerIcon.Hand) else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(clickable)
            .padding(start = Spacing.small, top = Spacing.small, end = Spacing.small, bottom = Spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        val color = AppColors.categoricalColors(section.hue).fill
        Icon(section.icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(
            text = stringResource(section.titleKey),
            style = AppTextStyles.hint.copy(fontWeight = FontWeight.SemiBold),
            color = color,
            modifier = Modifier.weight(1f),
        )
        if (isOpen != null) {
            Icon(
                if (isOpen) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private fun LazyListScope.gitRepoStashSection(
    stashes: VcsRepoResult<List<VcsStash>>?,
    selection: GitRepoBranchSelection,
    browser: GitRepoBrowserState,
    onRetry: () -> Unit,
) {
    when (stashes) {
        null -> item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.stash.loading"), isLoading = true) }

        is VcsRepoResult.Failed -> item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.failed", stashes.message), onRetry = onRetry) }

        VcsRepoResult.Unavailable -> item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.unavailable")) }

        is VcsRepoResult.Ok -> if (stashes.value.isEmpty()) {
            item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.stash.empty")) }
        } else {
            items(stashes.value, key = { it.oid }) { stash ->
                gitRepoStashRow(
                    stash = stash,
                    isSelected = (selection as? GitRepoBranchSelection.Stash)?.let { it.stash.oid == stash.oid } == true,
                    onClick = { browser.selection = GitRepoBranchSelection.Stash(stash) },
                )
            }
        }
    }
}

private fun LazyListScope.gitRepoTagSection(
    tags: VcsRepoResult<List<VcsTag>>?,
    selection: GitRepoBranchSelection,
    browser: GitRepoBrowserState,
    menu: GitBranchMenuContext?,
    onRetry: () -> Unit,
) {
    when (tags) {
        null -> item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.tags.loading"), isLoading = true) }

        is VcsRepoResult.Failed -> item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.failed", tags.message), onRetry = onRetry) }

        VcsRepoResult.Unavailable -> item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.unavailable")) }

        is VcsRepoResult.Ok -> if (tags.value.isEmpty()) {
            item { gitRepoBranchesMessage(stringResource("agents.workspace.gitRepo.tags.empty")) }
        } else {
            items(tags.value, key = { it.fullName }) { tag ->
                gitRepoTagRow(
                    tag = tag,
                    isSelected = (selection as? GitRepoBranchSelection.Tag)?.let { it.tag.fullName == tag.fullName } == true,
                    onClick = { browser.selection = GitRepoBranchSelection.Tag(tag) },
                    menu = menu,
                )
            }
        }
    }
}

@Composable
private fun gitRepoTagRow(tag: VcsTag, isSelected: Boolean, onClick: () -> Unit, menu: GitBranchMenuContext?) {
    val entries: @Composable () -> List<AppContextMenuItem> = { menu?.let { gitTagMenuEntries(tag, it) }.orEmpty() }
    gitRepoBranchRow(
        name = tag.name,
        detail = null,
        isCurrent = false,
        isSelected = isSelected,
        switchAction = null,
        testTag = "$GIT_REPO_TAG_ROW_TEST_TAG-${tag.fullName}",
        onClick = onClick,
        menuEntries = entries.takeIf { menu != null },
        menuTestTag = "$GIT_REPO_TAG_MENU_TEST_TAG-${tag.fullName}",
        nameStyle = AppTextStyles.bodyCompact,
    )
}

/** A stash: its message, whole to the right while it is cut, and its name. */
@Composable
private fun gitRepoStashRow(stash: VcsStash, isSelected: Boolean, onClick: () -> Unit) {
    val background = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    var isMessageCut by remember(stash.message) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .testTag("$GIT_REPO_STASH_ROW_TEST_TAG-${stash.index}")
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
    ) {
        themedTooltip(text = if (isMessageCut) stash.message else "", placement = TooltipPlacement.RIGHT, modifier = Modifier.keepTextInRow(stash.message)) {
            Text(
                text = stash.message,
                style = AppTextStyles.bodyCompact,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { isMessageCut = it.hasVisualOverflow },
            )
        }
        Text(text = gitStashName(stash), style = AppTextStyles.hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Gives a cut [text] back to its row. The tooltip around it keeps its own semantics apart from the row's, so a screen
 * reader would read the row without it.
 */
private fun Modifier.keepTextInRow(text: String) = clearAndSetSemantics { this.text = AnnotatedString(text) }

@Composable
private fun gitRepoBranchesMessage(text: String, isLoading: Boolean = false, onRetry: (() -> Unit)? = null) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.extraSmall)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if (isLoading) AppComponents.loadingSpinner(size = 14.dp)
            Text(text = text, style = AppTextStyles.bodySecondary)
        }
        if (onRetry != null) {
            TextButton(onClick = onRetry, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.retry")) }
        }
    }
}
