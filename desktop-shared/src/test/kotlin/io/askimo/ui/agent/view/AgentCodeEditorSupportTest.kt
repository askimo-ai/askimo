/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.ui.text.TextRange
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.VcsBlameLine
import io.askimo.core.vcs.diff.LineChange
import io.askimo.core.vcs.diff.LineChangeType
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class AgentCodeEditorSupportTest {

    private class FakeTarget(
        override var isSearchVisible: Boolean = false,
        override val isSearchFieldFocused: Boolean = false,
        override val isReplaceVisible: Boolean = false,
        override val isReplaceFieldFocused: Boolean = false,
        override val hasSearchMatches: Boolean = false,
        private val canFormat: Boolean = true,
    ) : EditorShortcutTarget {
        val calls = mutableListOf<String>()
        override var shouldSwallowTypedFormatKey: Boolean = false

        override fun openSearch(replace: Boolean) {
            calls += "openSearch(replace=$replace)"
        }

        override fun closeSearch() {
            calls += "closeSearch"
            isSearchVisible = false
        }

        override fun navigateSearch(direction: Int) {
            calls += "navigateSearch($direction)"
        }

        override fun replaceCurrentMatch() {
            calls += "replaceCurrentMatch"
        }

        override fun navigate(action: AgentEditorNavigationAction): Boolean {
            calls += "navigate($action)"
            return true
        }

        override fun formatEditorText(): Boolean {
            calls += "format"
            return canFormat
        }

        override fun runAtCaret(): Boolean {
            calls += "runAtCaret"
            return true
        }
    }

    private fun handle(
        target: FakeTarget,
        shortcut: AppShortcut? = null,
        isEnter: Boolean = false,
        isShiftPressed: Boolean = false,
    ) = handleEditorShortcut(shortcut, isEnter, isShiftPressed, target)

    @Test
    fun `formatting remembers to swallow the typed character only when it formats`() {
        val formats = FakeTarget()
        assertTrue(handle(formats, AppShortcut.FORMAT_DOCUMENT))
        assertTrue(formats.shouldSwallowTypedFormatKey)

        val cannotFormat = FakeTarget(canFormat = false)
        assertFalse(handle(cannotFormat, AppShortcut.FORMAT_DOCUMENT))
        assertFalse(cannotFormat.shouldSwallowTypedFormatKey)
    }

    @Test
    fun `editor selection is retained on blur but cleared by a focused caret`() {
        val selected = TextRange(4, 8)

        assertEquals(selected, retainEditorSelection(retained = null, current = selected, isTextFieldFocused = true))
        assertEquals(selected, retainEditorSelection(retained = selected, current = TextRange(8), isTextFieldFocused = false))
        assertEquals(null, retainEditorSelection(retained = selected, current = TextRange(8), isTextFieldFocused = true))
    }

    @Test
    fun `code actions are skipped while a find bar field has focus`() {
        val target = FakeTarget(isSearchVisible = true, isSearchFieldFocused = true)

        assertFalse(handle(target, AppShortcut.GO_TO_DEFINITION))
        assertFalse(handle(target, AppShortcut.FIND_USAGES))
        assertFalse(handle(target, AppShortcut.RUN_AT_CARET))
        assertFalse(handle(target, AppShortcut.FORMAT_DOCUMENT))
        assertFalse(target.shouldSwallowTypedFormatKey)
        assertEquals(emptyList<String>(), target.calls)
    }

    @Test
    fun `code actions run from the text`() {
        val target = FakeTarget()

        assertTrue(handle(target, AppShortcut.GO_TO_DEFINITION))
        assertTrue(handle(target, AppShortcut.RUN_AT_CARET))
        assertTrue(handle(target, AppShortcut.REPLACE_IN_EDITOR))
        assertEquals(
            listOf("navigate(GO_TO_DEFINITION)", "runAtCaret", "openSearch(replace=true)"),
            target.calls,
        )
    }

    @Test
    fun `enter in the find field steps forward and shift enter steps back`() {
        val target = FakeTarget(isSearchVisible = true, isSearchFieldFocused = true, hasSearchMatches = true)

        assertTrue(handle(target, isEnter = true))
        assertTrue(handle(target, isEnter = true, isShiftPressed = true))
        assertEquals(listOf("navigateSearch(1)", "navigateSearch(-1)"), target.calls)
    }

    @Test
    fun `enter in the replace field replaces the current match`() {
        val target = FakeTarget(
            isSearchVisible = true,
            isReplaceVisible = true,
            isReplaceFieldFocused = true,
            hasSearchMatches = true,
        )

        assertTrue(handle(target, isEnter = true))
        assertEquals(listOf("replaceCurrentMatch"), target.calls)
    }

    @Test
    fun `close search hides a visible find bar and uses the key`() {
        val target = FakeTarget(isSearchVisible = true)

        assertTrue(handle(target, AppShortcut.CLOSE_SEARCH))
        assertEquals(listOf("closeSearch"), target.calls)
    }

    @Test
    fun `next and previous step through matches only when there are some`() {
        val target = FakeTarget(isSearchVisible = true, hasSearchMatches = true)

        assertTrue(handle(target, AppShortcut.NEXT_SEARCH_RESULT))
        assertTrue(handle(target, AppShortcut.PREVIOUS_SEARCH_RESULT))
        assertFalse(handle(FakeTarget(isSearchVisible = true), AppShortcut.NEXT_SEARCH_RESULT))
        assertEquals(listOf("navigateSearch(1)", "navigateSearch(-1)"), target.calls)
    }

    @Test
    fun `enter in the text and close search without a find bar are not used`() {
        val target = FakeTarget()

        assertFalse(handle(target, isEnter = true))
        assertFalse(handle(target, AppShortcut.CLOSE_SEARCH))
        assertFalse(handle(target, AppShortcut.NEXT_SEARCH_RESULT))
        assertEquals(emptyList<String>(), target.calls)
    }

    @Test
    fun `line markers cover changed lines and pin deletions inside the document`() {
        val markers = editorLineMarkers(
            lineChanges = listOf(
                LineChange(LineChangeType.ADDED, 0, 2),
                LineChange(LineChangeType.MODIFIED, 3, 4),
                LineChange(LineChangeType.DELETED, 10, 10),
            ),
            lineCount = 5,
        )

        assertEquals(
            mapOf(
                0 to LineChangeType.ADDED,
                1 to LineChangeType.ADDED,
                3 to LineChangeType.MODIFIED,
                4 to LineChangeType.DELETED,
            ),
            markers,
        )
    }

    @Test
    fun `blame lines are keyed by 0-based line and untracked files are uncommitted`() {
        val line = VcsBlameLine(2, "abc", "Ada", 0L, "Initial", isUncommitted = false)
        assertEquals(mapOf(1 to line), editorBlameLines(VcsBlame.Lines(Path.of("."), listOf(line)), lineCount = 3))

        val untracked = editorBlameLines(VcsBlame.NotTracked, lineCount = 2)
        assertEquals(setOf(0, 1), untracked.keys)
        assertTrue(untracked.values.all { it.isUncommitted })

        assertEquals(emptyMap<Int, VcsBlameLine>(), editorBlameLines(VcsBlame.TooLarge, lineCount = 3))
        assertEquals(emptyMap<Int, VcsBlameLine>(), editorBlameLines(null, lineCount = 3))
    }

    @Test
    fun `blame texts show the date and author or the uncommitted label`() {
        val time = 1_700_000_000L
        val texts = editorBlameDisplayTexts(
            blameLines = mapOf(
                0 to VcsBlameLine(1, "abc", "Ada", time, "Initial", isUncommitted = false),
                1 to VcsBlameLine(2, null, "", 0L, "", isUncommitted = true),
            ),
            uncommittedLabel = "Uncommitted",
        )

        val date = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(time))
        assertEquals(mapOf(0 to "$date Ada", 1 to "Uncommitted"), texts)
    }
}
