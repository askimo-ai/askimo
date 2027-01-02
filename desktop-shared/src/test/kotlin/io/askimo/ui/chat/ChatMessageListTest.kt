/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.grouped
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Instant

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ChatMessageListTest {
    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun ComposeUiTest.show(content: @Composable () -> Unit) {
        setContent { askimoTheme(lightColorScheme(), FontSettings()) { content() } }
    }

    private fun message(id: String?, content: String, isUser: Boolean, timestamp: Instant? = null, isOutdated: Boolean = false) = ChatMessageDTO(id = id, content = content, isUser = isUser, timestamp = timestamp, isOutdated = isOutdated)

    private fun timeline(name: String): List<TurnTimelineEntry> = listOf(
        TurnTimelineEntry.Tool(ToolCallInfo(toolName = "$name tool", status = ToolCallStatus.DONE)),
        TurnTimelineEntry.Token("$name timeline"),
    )

    @Test
    fun `live cached and persisted timelines have the expected precedence`() = runComposeUiTest {
        val messages = listOf(
            message("a1", "first", false).copy(contentBlocks = timeline("old")),
            message("a2", "second", false).copy(contentBlocks = timeline("persisted")),
            message("a3", "third", false).copy(contentBlocks = timeline("last persisted")),
        )
        val cached = mapOf(
            "a1" to timeline("cached").grouped(),
            "a3" to timeline("last cached").grouped(),
        )
        show { chatMessageList(messages, activeTimeline = timeline("live"), completedGroupsByMessageId = cached) }

        onNodeWithText("cached timeline").assertExists()
        onNodeWithText("persisted timeline").assertExists()
        onNodeWithText("live timeline").assertExists()
        onNodeWithText("old timeline").assertDoesNotExist()
        onNodeWithText("last cached timeline").assertDoesNotExist()
        onNodeWithText("last persisted timeline").assertDoesNotExist()
    }

    @Test
    fun `streaming and finalized last messages use the live timeline and an empty cache wins over persisted`() = runComposeUiTest {
        var streaming by mutableStateOf(true)
        val cached = message("a1", "Plain response", false).copy(contentBlocks = timeline("persisted"))
        show {
            val last = message(if (streaming) null else "a2", "Last response", false)
            chatMessageList(
                listOf(cached, last),
                activeTimeline = timeline("live"),
                completedGroupsByMessageId = mapOf("a1" to emptyList()),
            )
        }
        onNodeWithText("Plain response").assertExists()
        onNodeWithText("persisted timeline").assertDoesNotExist()
        onNodeWithText("live timeline").assertExists()
        runOnIdle { streaming = false }
        onNodeWithText("live timeline").assertExists()
    }

    @Test
    fun `thinking without tools uses the regular message body`() = runComposeUiTest {
        val response = message("a1", "Plain response", false)
        val timeline = listOf(TurnTimelineEntry.Thinking("Reasoning"), TurnTimelineEntry.Token("Ignored token"))
        show { chatMessageList(listOf(response), activeTimeline = timeline) }

        onNodeWithText("Plain response").assertExists()
        onNodeWithText(text("message.thinking.section.done")).performClick()
        onNodeWithText("Reasoning").assertExists()
        onNodeWithText("Ignored token").assertDoesNotExist()
    }

    @Test
    fun `autoplay only plays new completed streaming turns once when enabled`() = runComposeUiTest {
        val played = mutableListOf<Pair<String, String>>()
        var messages by mutableStateOf(listOf(message("history", "Old response", false)))
        var voiceEnabled by mutableStateOf(true)
        var autoplayEnabled by mutableStateOf(true)
        setContent {
            autoPlayCompletedResponse(messages, { voiceEnabled }, { autoplayEnabled }) { id, content -> played += id to content }
        }

        fun update(id: String?, content: String) {
            runOnIdle { messages = listOf(message(id, content, false)) }
        }

        waitForIdle()
        assertEquals(emptyList<Pair<String, String>>(), played)
        update(null, "Streaming")
        update(null, "Streaming more")
        update("a1", "Finished")
        waitForIdle()
        assertEquals(listOf("a1" to "Finished"), played)
        update(null, "Retry")
        update("a1", "Same id")
        update(null, "Blank")
        update("a2", " ")
        runOnIdle { voiceEnabled = false }
        update(null, "Voice disabled")
        update("a3", "Muted")
        runOnIdle { voiceEnabled = true }
        runOnIdle { autoplayEnabled = false }
        update(null, "Autoplay disabled")
        update("a4", "Not played")
        runOnIdle { autoplayEnabled = true }
        update(null, "Next response")
        update("a5", "Played next")
        update("a5", "Updated after completion")
        waitForIdle()
        assertEquals(listOf("a1" to "Finished", "a5" to "Played next"), played)
    }

    @Test
    fun `outdated branches preserve search indexes and day separators`() = runComposeUiTest {
        val firstTime = Instant.fromEpochSeconds(0)
        val secondTime = Instant.fromEpochSeconds(86_400 * 4)
        val messages = listOf(
            message("u1", "find first", true, firstTime),
            message("o1", "old first", true, secondTime, true),
            message("o2", "old second", true, secondTime, true),
            message("u2", "find last", true, secondTime),
        )
        var index by mutableStateOf(3)
        show { chatMessageList(messages, searchQuery = "find", currentSearchResultIndex = index) }

        fun highlight(content: String) = onNodeWithText(content).fetchSemanticsNode()
            .config[SemanticsProperties.Text].single().spanStyles.single().item.background

        val lastActiveColor = highlight("find last")
        val firstInactiveColor = highlight("find first")
        assertNotEquals(firstInactiveColor, lastActiveColor)
        runOnIdle { index = 0 }
        assertEquals(lastActiveColor, highlight("find first"))
        assertEquals(firstInactiveColor, highlight("find last"))

        val today = LocalDate.now(ZoneId.systemDefault())
        val firstLabel = "${LocalizationManager.formatDayLabel(firstTime, today)} · ${LocalizationManager.formatMessageTime(firstTime)}"
        val secondLabel = "${LocalizationManager.formatDayLabel(secondTime, today)} · ${LocalizationManager.formatMessageTime(secondTime)}"
        onNodeWithText(firstLabel).assertExists()
        onNodeWithText(secondLabel).assertExists()
        onNodeWithText("old first").assertDoesNotExist()
        onNodeWithText(text("outdated.branch.header", 2)).performClick()
        onNodeWithText("old first").assertExists()
        onNodeWithText("old second").assertExists()
    }

    @Test
    fun `outdated and undated messages do not reset the last day separator`() = runComposeUiTest {
        val firstTime = Instant.fromEpochSeconds(0)
        val laterTime = Instant.fromEpochSeconds(86_400 * 4)
        val messages = listOf(
            message("u1", "First", true, firstTime),
            message("o1", "Old", true, laterTime, true),
            message("u2", "Same day", true, firstTime),
            message("u3", "No date", true),
            message("u4", "Later", true, laterTime),
        )
        show { chatMessageList(messages) }

        val today = LocalDate.now(ZoneId.systemDefault())
        val firstLabel = "${LocalizationManager.formatDayLabel(firstTime, today)} · ${LocalizationManager.formatMessageTime(firstTime)}"
        val laterLabel = "${LocalizationManager.formatDayLabel(laterTime, today)} · ${LocalizationManager.formatMessageTime(laterTime)}"
        assertEquals(1, onAllNodesWithText(firstLabel).fetchSemanticsNodes().size)
        assertEquals(1, onAllNodesWithText(laterLabel).fetchSemanticsNodes().size)
    }

    @Test
    fun `retry confirmation cancels or invokes the selected older message`() = runComposeUiTest {
        val retried = mutableListOf<String>()
        val messages = listOf(message("a1", "First answer", false), message("a2", "Second answer", false))
        show { chatMessageList(messages, onRetryMessage = { retried += it }) }

        fun requestRetry() = onAllNodesWithContentDescription(text("message.ai.try.again.description"))[0].performClick()
        requestRetry()
        onNodeWithText(text("message.ai.try.again.confirm.title")).assertExists()
        onNodeWithText(text("message.ai.try.again.confirm.cancel")).performClick()
        assertEquals(emptyList<String>(), retried)
        requestRetry()
        onNodeWithText(text("message.ai.try.again.confirm.confirm")).performClick()
        assertEquals(listOf("a1"), retried)
        onNodeWithText(text("message.ai.try.again.confirm.title")).assertDoesNotExist()
    }

    @Test
    fun `delete confirmation cancels or invokes the selected user message`() = runComposeUiTest {
        val deleted = mutableListOf<String>()
        show { chatMessageList(listOf(message("u1", "Question", true)), onDeleteMessage = { deleted += it }) }

        fun requestDelete() {
            onNodeWithText("Question").performMouseInput { moveTo(center) }
            onNodeWithContentDescription(text("message.delete.description")).performClick()
        }
        requestDelete()
        onNodeWithText(text("message.delete.confirm.title")).assertExists()
        onNodeWithText(text("message.delete.confirm.cancel")).performClick()
        assertEquals(emptyList<String>(), deleted)
        requestDelete()
        onNodeWithText(text("message.delete.confirm.confirm")).performClick()
        assertEquals(listOf("u1"), deleted)
        onNodeWithText(text("message.delete.confirm.title")).assertDoesNotExist()
    }

    @Test
    fun `loading and thinking indicators track their flags`() = runComposeUiTest {
        var loading by mutableStateOf(true)
        var thinking by mutableStateOf(true)
        show { chatMessageList(emptyList(), isLoadingPrevious = loading, isThinking = thinking, thinkingElapsedSeconds = 4, spinnerFrame = "*") }
        onNodeWithText(text("message.loading.previous")).assertExists()
        onNodeWithText("* ${text("message.thinking", 4)}").assertExists()
        runOnIdle {
            loading = false
            thinking = false
        }
        onNodeWithText(text("message.loading.previous")).assertDoesNotExist()
        onNodeWithText("* ${text("message.thinking", 4)}").assertDoesNotExist()
    }
}
