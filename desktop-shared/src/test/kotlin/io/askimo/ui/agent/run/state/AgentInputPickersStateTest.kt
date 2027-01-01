/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource
import io.askimo.ui.agent.run.model.AgentMentionItem
import io.askimo.ui.agent.run.model.AgentMentionKind
import io.askimo.ui.agent.run.model.AgentMentionProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentInputPickersStateTest {

    private val draft = mutableStateOf(TextFieldValue(""))
    private val entries = mutableStateOf(listOf(entry("review"), entry("plan"), entry("test")))
    private val provider = FakeMentionProvider()
    private val pickers = AgentInputPickersState(
        draft = { draft.value },
        onDraftChange = { draft.value = it },
        slashEntries = { entries.value },
        mentionProviders = { listOf(provider) },
    )

    @Test
    fun `a slash at the cursor opens the picker with the matching entries`() {
        type("/re")

        assertTrue(pickers.isSlashPickerExpanded)
        assertEquals(listOf("review"), pickers.slashMatches.map { it.name })
        assertFalse(pickers.isMentionPickerExpanded)
    }

    @Test
    fun `arrow keys move one row per press and stop at the ends`() {
        type("/")

        repeat(4) { pressAndRelease(AgentPickerKey.NEXT) }
        assertEquals(2, pickers.slashSelectedIndex)

        pressAndRelease(AgentPickerKey.PREVIOUS)
        assertEquals(1, pickers.slashSelectedIndex)

        repeat(3) { pressAndRelease(AgentPickerKey.PREVIOUS) }
        assertEquals(0, pickers.slashSelectedIndex)
    }

    @Test
    fun `accepting inserts the selected entry and closes the picker`() {
        type("/")
        pressAndRelease(AgentPickerKey.NEXT)

        press(AgentPickerKey.ACCEPT)

        assertEquals(TextFieldValue("/review ", selection = TextRange(8)), draft.value)
        assertFalse(pickers.isSlashPickerExpanded)
    }

    @Test
    fun `an entry that cannot be invoked is not inserted`() {
        entries.value = listOf(entry("plan", isInvocable = false))
        type("/")

        assertTrue(pickers.onKey(AgentPickerKey.ACCEPT, isKeyDown = true))

        assertEquals("/", draft.value.text)
        assertTrue(pickers.isSlashPickerExpanded)
    }

    @Test
    fun `dismissing hides the slash picker until the query changes`() {
        type("/")

        press(AgentPickerKey.DISMISS)
        assertFalse(pickers.isSlashPickerExpanded)

        type("/p")
        assertTrue(pickers.isSlashPickerExpanded)
    }

    @Test
    fun `a new query starts the slash selection at the top`() {
        type("/")
        pressAndRelease(AgentPickerKey.NEXT)

        pickers.resetSlashSelection()

        assertEquals(0, pickers.slashSelectedIndex)
    }

    @Test
    fun `a trigger character opens the mention picker and accepting selects the item and removes the token`() {
        type("see #ma")
        pickers.resetMentionSelection()

        assertTrue(pickers.isMentionPickerExpanded)
        assertEquals("ma", provider.queries.last())
        assertEquals(1, pickers.mentionSelectedIndex, "the first enabled row is selected")

        press(AgentPickerKey.ACCEPT)

        assertEquals(listOf("main"), provider.selected.map { it.id })
        assertEquals("see", draft.value.text)
    }

    @Test
    fun `dismissing hides the mention picker for that token`() {
        type("#")

        press(AgentPickerKey.DISMISS)

        assertFalse(pickers.isMentionPickerExpanded)
        assertFalse(pickers.onKey(AgentPickerKey.ACCEPT, isKeyDown = true), "keys go to the input when no picker is open")
    }

    @Test
    fun `clicking a row selects it`() {
        type("/")

        pickers.selectSlashEntry(2, pickers.slashMatches[2])

        assertEquals(2, pickers.slashSelectedIndex)
        assertEquals("/test ", draft.value.text)
    }

    private fun type(text: String) {
        draft.value = TextFieldValue(text, selection = TextRange(text.length))
    }

    private fun press(key: AgentPickerKey) = assertTrue(pickers.onKey(key, isKeyDown = true))

    private fun pressAndRelease(key: AgentPickerKey) {
        press(key)
        assertTrue(pickers.onKey(key, isKeyDown = false), "the release of a picker key is consumed without acting again")
    }

    private fun entry(name: String, isInvocable: Boolean = true) = AgentSlashEntry(name = name, source = AgentSlashSource.AGENT_PROJECT, isInvocable = isInvocable)

    private class FakeMentionProvider : AgentMentionProvider {
        override val trigger = '#'
        val queries = mutableListOf<String>()
        val selected = mutableListOf<AgentMentionItem>()

        override fun items(query: String): List<AgentMentionItem> {
            queries += query
            return listOf(
                AgentMentionItem(id = "full", kind = AgentMentionKind.FILE, label = "Full.kt", isEnabled = false),
                AgentMentionItem(id = "main", kind = AgentMentionKind.FILE, label = "Main.kt"),
            )
        }

        override fun select(item: AgentMentionItem) {
            selected += item
        }
    }
}
