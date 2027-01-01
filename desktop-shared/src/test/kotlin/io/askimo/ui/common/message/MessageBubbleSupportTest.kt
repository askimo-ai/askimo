/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallKind
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.ui.common.theme.AppColors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.Locale
import kotlin.time.Instant

class MessageBubbleSupportTest {
    private fun message(id: String?, isUser: Boolean = false, timestamp: Instant? = Instant.fromEpochSeconds(0)) = ChatMessageDTO(id = id, content = "text", isUser = isUser, timestamp = timestamp)

    @Nested
    inner class Bubbles {
        @Test
        fun `user bubbles get narrower relative to wider windows`() {
            assertEquals(200.dp, userBubbleMaxWidth(150.dp))
            assertEquals(450.dp, userBubbleMaxWidth(500.dp))
            assertEquals(560.dp, userBubbleMaxWidth(800.dp))
            assertEquals(700.dp, userBubbleMaxWidth(1_100.dp))
            assertEquals(850.dp, userBubbleMaxWidth(2_000.dp))
        }

        @Test
        fun `a message opens only when saved, timestamped and handled`() {
            val opened = mutableListOf<String>()
            messageClickAction(message("m1")) { id, _ -> opened += id }!!.invoke()
            assertEquals(listOf("m1"), opened)

            assertNull(messageClickAction(message(null)) { _, _ -> })
            assertNull(messageClickAction(message("m1", timestamp = null)) { _, _ -> })
            assertNull(messageClickAction(message("m1"), null))
        }

        @Test
        fun `callbacks are bound only to saved messages`() {
            val calls = mutableListOf<String>()
            bindToMessage("m1") { id: String -> calls += id }!!.invoke()
            assertEquals(listOf("m1"), calls)
            assertNull(bindToMessage(null) { _: String -> })
            assertNull(bindToMessage<String>("m1", null))
        }
    }

    @Nested
    inner class Retry {
        private val messages = listOf(message("u1", isUser = true), message("a1"), message("u2", isUser = true), message("a2"))

        private fun retry(messageId: String?): Pair<List<String>, List<String>> {
            val retried = mutableListOf<String>()
            val confirmed = mutableListOf<String>()
            retryAction(message(messageId), messages, { retried += it }, { confirmed += it })!!.invoke()
            return retried to confirmed
        }

        @Test
        fun `the latest AI message is retried directly`() {
            assertEquals(listOf("a2") to emptyList<String>(), retry("a2"))
        }

        @Test
        fun `an older AI message asks for confirmation first`() {
            assertEquals(emptyList<String>() to listOf("a1"), retry("a1"))
        }

        @Test
        fun `retry isn't offered without a handler and does nothing for an unsaved message`() {
            assertNull(retryAction(message("a2"), messages, null, null))
            assertEquals(emptyList<String>() to emptyList<String>(), retry(null))
        }
    }

    @Nested
    inner class TokenUsage {
        private fun usage(total: Int, input: Int? = null, output: Int? = null, durationMs: Long? = null) = tokenUsageText(
            total = total,
            input = input,
            output = output,
            durationMs = durationMs,
            locale = Locale.US,
            formatNumber = { "%,d".format(Locale.US, it) },
            detailedUsage = { totalText, inputText, outputText -> "$totalText ($inputText in / $outputText out)" },
        )

        @Test
        fun `durations under a second are in milliseconds`() {
            assertEquals("950ms", formatTurnDuration(950, Locale.US))
            assertEquals("1.5s", formatTurnDuration(1_500, Locale.US))
        }

        @Test
        fun `usage shows input and output when both are known`() {
            assertEquals("1,234 (1,000 in / 234 out) · 2.0s", usage(1_234, input = 1_000, output = 234, durationMs = 2_000))
        }

        @Test
        fun `usage falls back to the total and skips an unknown duration`() {
            assertEquals("1,234 tokens", usage(1_234, input = 1_000))
            assertEquals("5 tokens", usage(5, durationMs = -1))
        }
    }

    @Nested
    inner class Timeline {
        private fun done(name: String) = TurnTimelineEntry.Tool(ToolCallInfo(toolName = name, status = ToolCallStatus.DONE))

        @Test
        fun `repeated content gets distinct keys`() {
            val status = TurnTimelineGroup.StatusGroup(listOf(TurnTimelineEntry.Status("Working")))
            val items = timelineItems(listOf(status, TurnTimelineGroup.TokenGroup("hi"), status), isStreaming = false)

            assertEquals(listOf("status:Working", items[1].stableKey, "status:Working#1"), items.map { it.renderKey })
            assertEquals(listOf(false, false, false), items.map { it.isStreamingTail })
        }

        @Test
        fun `only the last group is the streaming tail`() {
            val items = timelineItems(listOf(TurnTimelineGroup.TokenGroup("a"), TurnTimelineGroup.ThinkingGroup("b")), isStreaming = true)

            assertEquals(listOf(false, true), items.map { it.isStreamingTail })
            assertEquals("live:thinking", items.last().renderKey)
        }

        @Test
        fun `processing shows while streaming after the last tool calls finish`() {
            val finished = TurnTimelineGroup.ToolGroup(listOf(done("read")))
            val running = TurnTimelineGroup.ToolGroup(listOf(TurnTimelineEntry.Tool(ToolCallInfo(toolName = "read", status = ToolCallStatus.RUNNING))))

            assertTrue(showsProcessingIndicator(listOf(finished), isStreaming = true))
            assertFalse(showsProcessingIndicator(listOf(finished), isStreaming = false))
            assertFalse(showsProcessingIndicator(listOf(running), isStreaming = true))
            assertFalse(showsProcessingIndicator(listOf(finished, TurnTimelineGroup.TokenGroup("ok")), isStreaming = true))
            assertFalse(showsProcessingIndicator(emptyList(), isStreaming = true))
        }
    }

    @Nested
    inner class ToolCallRows {
        @Test
        fun `a running call has no details yet and a neutral tone`() {
            val state = ToolCallRowState.of(ToolCallInfo(toolName = "grep", status = ToolCallStatus.RUNNING, arguments = "{}"))
            assertTrue(state.hasDetails)
            assertFalse(state.isExpandable)
            assertEquals(AppColors.StatusTone.NEUTRAL, state.tone)
        }

        @Test
        fun `a failed call is expandable and shows its arguments`() {
            val state = ToolCallRowState.of(ToolCallInfo(toolName = "grep", status = ToolCallStatus.DONE, arguments = "{}", hasFailed = true))
            assertTrue(state.isExpandable)
            assertEquals("{}", state.shownArguments)
            assertEquals(AppColors.StatusTone.FAILURE, state.tone)
        }

        @Test
        fun `a skill call's arguments show in the header, not the details`() {
            val state = ToolCallRowState.of(ToolCallInfo(toolName = "skills-pptx", status = ToolCallStatus.DONE, arguments = "pptx"))
            assertTrue(state.isSkillCall)
            assertNull(state.shownArguments)
            assertFalse(state.hasDetails)
            assertEquals(AppColors.StatusTone.SUCCESS, state.tone)
        }

        @Test
        fun `several paths are listed in the details`() {
            val display = ToolCallDisplay(ToolCallKind.EDIT, paths = listOf("a.kt", "b.kt"))
            val state = ToolCallRowState.of(ToolCallInfo(toolName = "edit", status = ToolCallStatus.DONE, display = display))
            assertTrue(state.hasDetails)
            assertEquals(display, state.pathListDisplay)
        }

        @Test
        fun `a display that can't be rendered falls back to the tool name`() {
            val state = ToolCallRowState.of(ToolCallInfo(toolName = "x", status = ToolCallStatus.DONE, display = ToolCallDisplay(ToolCallKind.OTHER)))
            assertNull(state.display)
            assertNull(state.pathListDisplay)
        }
    }
}
