/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Instant

/** Pins the behavior of [messageBubble] and [turnTimelineView] through their UI. */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class MessageBubbleUiTest {
    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun ComposeUiTest.show(content: @Composable () -> Unit) {
        setContent { askimoTheme(lightColorScheme(), FontSettings()) { content() } }
    }

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.hasDescription(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun message(id: String?, content: String, isUser: Boolean, isFailed: Boolean = false) = ChatMessageDTO(id = id, content = content, isUser = isUser, timestamp = Instant.fromEpochSeconds(0), isFailed = isFailed)

    private val conversation = listOf(
        message("u1", "First question", isUser = true),
        message("a1", "First answer", isUser = false),
        message("u2", "Second question", isUser = true),
        message("a2", "Second answer", isUser = false),
    )

    @Test
    fun `hovering a user message shows its actions, and copying confirms`() = runComposeUiTest {
        val edited = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        show {
            messageBubble(
                message = conversation[0],
                onEditMessage = { edited += it.content },
                onDeleteMessage = { deleted += it },
                showAvatars = false,
            )
        }
        assertTrue(!hasDescription(text("message.copy.description")))

        onNodeWithText("First question").performMouseInput { moveTo(center) }
        onNodeWithContentDescription(text("message.edit.description")).performClick()
        onNodeWithContentDescription(text("message.delete.description")).performClick()
        onNodeWithContentDescription(text("message.copy.description")).performClick()

        assertEquals(listOf("First question"), edited)
        assertEquals(listOf("u1"), deleted)
        assertTrue(exists(text("mermaid.feedback.copied")))
    }

    @Test
    fun `an unsaved user message offers no delete`() = runComposeUiTest {
        show { messageBubble(message = message(null, "Draft", isUser = true), onDeleteMessage = {}, showAvatars = false) }

        onNodeWithText("Draft").performMouseInput { moveTo(center) }

        assertTrue(hasDescription(text("message.copy.description")))
        assertTrue(!hasDescription(text("message.delete.description")))
    }

    @Test
    fun `retrying the latest AI message regenerates it directly`() = runComposeUiTest {
        val retried = mutableListOf<String>()
        val confirmed = mutableListOf<String>()
        show {
            messageBubble(
                message = conversation[3],
                allMessages = conversation,
                onRetryMessage = { retried += it },
                onShowRetryConfirmDialog = { confirmed += it },
                showAvatars = false,
            )
        }

        onNodeWithContentDescription(text("message.ai.try.again.description")).performClick()

        assertEquals(listOf("a2"), retried)
        assertTrue(confirmed.isEmpty())
    }

    @Test
    fun `retrying an older AI message asks first`() = runComposeUiTest {
        val confirmed = mutableListOf<String>()
        show {
            messageBubble(
                message = conversation[1],
                allMessages = conversation,
                onRetryMessage = {},
                onShowRetryConfirmDialog = { confirmed += it },
                showAvatars = false,
            )
        }

        onNodeWithContentDescription(text("message.ai.try.again.description")).performClick()

        assertEquals(listOf("a1"), confirmed)
    }

    @Test
    fun `fork is offered once streaming ends`() = runComposeUiTest {
        val forked = mutableListOf<String>()
        var isStreaming by mutableStateOf(true)
        show { messageBubble(message = conversation[3], isStreaming = isStreaming, onForkFromMessage = { forked += it }, showAvatars = false) }
        assertTrue(!hasDescription(text("message.ai.fork.description")))

        isStreaming = false
        waitForIdle()
        onNodeWithContentDescription(text("message.ai.fork.description")).performClick()

        assertEquals(listOf("a2"), forked)
    }

    @Test
    fun `a failed AI message offers a retry icon and a bookmarked one shows a badge`() = runComposeUiTest {
        val retried = mutableListOf<String>()
        show {
            messageBubble(
                message = message("a9", "Partial", isUser = false, isFailed = true),
                onRetryMessage = { retried += it },
                bookmarkedMessageIds = setOf("a9"),
                showAvatars = false,
            )
        }

        assertTrue(hasDescription(text("message.bookmark.description")))
        onNodeWithContentDescription(text("action.retry")).performClick()

        assertEquals(listOf("a9"), retried)
    }

    @Test
    fun `the streaming status ticks and a blank thinking group is hidden`() = runComposeUiTest {
        show {
            turnTimelineView(
                groups = listOf(TurnTimelineGroup.ThinkingGroup("  "), TurnTimelineGroup.StatusGroup(listOf(TurnTimelineEntry.Status("Searching")))),
                isStreaming = true,
            )
        }

        assertTrue(exists(text("message.status.elapsed", "Searching", 0)))
        assertTrue(!exists(text("message.thinking.section.streaming")))
        assertTrue(!exists(text("message.thinking.section.done")))
    }

    @Test
    fun `processing shows after the last tool calls finish`() = runComposeUiTest {
        val tools = TurnTimelineGroup.ToolGroup(listOf(TurnTimelineEntry.Tool(ToolCallInfo(toolName = "weather_lookup", status = ToolCallStatus.DONE))))
        show { turnTimelineView(groups = listOf(tools), isStreaming = true) }

        assertTrue(exists(text("message.processing", 0)))
        // Still the streaming tail, so the group stays expanded.
        onNodeWithText("weather_lookup").assertExists()
    }

    @Test
    fun `a finished tool group starts collapsed and expands on click`() = runComposeUiTest {
        val tools = TurnTimelineGroup.ToolGroup(listOf(TurnTimelineEntry.Tool(ToolCallInfo(toolName = "weather_lookup", status = ToolCallStatus.DONE))))
        show { turnTimelineView(groups = listOf(tools, TurnTimelineGroup.TokenGroup("Sunny")), isStreaming = false) }

        assertTrue(!exists("weather_lookup"))
        assertTrue(!exists(text("message.processing", 0)))

        onNodeWithText(text("tool.call.header.done", 1)).performClick()
        onNodeWithText("weather_lookup").assertExists()
    }
}
