/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import dev.langchain4j.agent.tool.ToolSpecification
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolSource
import io.askimo.core.mcp.McpServerInfo
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Locale

@AskimoTestHome
class ChatInputSupportTest {

    @Nested
    inner class PopupPositions {
        private val window = IntSize(1000, 800)
        private val popup = IntSize(300, 200)

        @Test
        fun `submenu opens to the right of the row when it fits`() {
            val offset = sideSubmenuPosition(IntRect(100, 300, 400, 340), window, popup)
            assertEquals(408, offset.x)
            assertEquals(292, offset.y)
        }

        @Test
        fun `submenu flips to the left when the right side has no room`() {
            val offset = sideSubmenuPosition(IntRect(500, 300, 800, 340), window, popup)
            assertEquals(192, offset.x)
        }

        @Test
        fun `submenu is clamped inside the window when neither side fits`() {
            val offset = sideSubmenuPosition(IntRect(100, 700, 900, 740), window, popup)
            assertEquals(700, offset.x)
            assertEquals(600, offset.y)
        }
    }

    @Nested
    inner class MemoryChip {
        private val texts = MemoryChipTexts("compressing", "unknown", "normal", "warning", "critical")

        private fun tooltip(
            utilization: Float = 0.5f,
            pressure: MemoryPressureLevel = MemoryPressureLevel.NORMAL,
            isCompressing: Boolean = false,
            isLearned: Boolean = true,
            used: Int = 0,
            budget: Int = 0,
        ) = memoryChipTooltip(texts, utilization, pressure, isCompressing, isLearned, used, budget, Locale.US)

        @Test
        fun `token counts are compact`() {
            assertEquals("950", formatTokenCount(950, Locale.US))
            assertEquals("1.5K", formatTokenCount(1_500, Locale.US))
            assertEquals("3.2M", formatTokenCount(3_200_000, Locale.US))
        }

        @Test
        fun `tooltip reports compression first`() {
            assertEquals("compressing", tooltip(isCompressing = true, isLearned = false, used = 10))
        }

        @Test
        fun `tooltip shows tokens used while the context size is unknown`() {
            assertEquals("1.2K tokens used — unknown", tooltip(isLearned = false, used = 1_200))
            assertEquals("unknown", tooltip(isLearned = false, used = 0))
        }

        @Test
        fun `tooltip shows usage against the budget with the hint for the pressure level`() {
            assertEquals(
                "6.0K / 8.0K tokens (75%) — warning",
                tooltip(utilization = 0.75f, pressure = MemoryPressureLevel.WARNING, used = 6_000, budget = 8_000),
            )
            assertEquals("50% normal", tooltip(budget = 0))
        }

        @Test
        fun `compression is offered only under pressure once the context size is known`() {
            assertTrue(isMemoryChipClickable(MemoryPressureLevel.CRITICAL, isCompressing = false, isContextSizeLearned = true, canCompress = true))
            assertFalse(isMemoryChipClickable(MemoryPressureLevel.NORMAL, isCompressing = false, isContextSizeLearned = true, canCompress = true))
            assertFalse(isMemoryChipClickable(MemoryPressureLevel.WARNING, isCompressing = true, isContextSizeLearned = true, canCompress = true))
            assertFalse(isMemoryChipClickable(MemoryPressureLevel.WARNING, isCompressing = false, isContextSizeLearned = false, canCompress = true))
            assertFalse(isMemoryChipClickable(MemoryPressureLevel.WARNING, isCompressing = false, isContextSizeLearned = true, canCompress = false))
        }
    }

    @Nested
    inner class Attachments {
        @TempDir
        lateinit var dir: File

        @Test
        fun `preview shows the whole of a short file`() {
            val file = File(dir, "a.txt").apply { writeText("one\ntwo") }
            assertEquals("one\ntwo", loadAttachmentPreview(file))
        }

        @Test
        fun `preview is cut after the line limit`() {
            val file = File(dir, "long.txt").apply { writeText((1..ATTACHMENT_PREVIEW_MAX_LINES + 5).joinToString("\n")) }
            val preview = loadAttachmentPreview(file)
            assertTrue(preview.startsWith((1..ATTACHMENT_PREVIEW_MAX_LINES).joinToString("\n") + "\n… ("))
            assertFalse(preview.contains("\n${ATTACHMENT_PREVIEW_MAX_LINES + 1}\n"))
        }

        @Test
        fun `preview explains a missing or oversized file`() {
            val missing = loadAttachmentPreview(File(dir, "missing.txt"))
            val big = File(dir, "big.txt").apply { writeBytes(ByteArray(ATTACHMENT_PREVIEW_MAX_BYTES + 1) { 'a'.code.toByte() }) }
            assertTrue(missing.isNotBlank())
            assertTrue(loadAttachmentPreview(big).isNotBlank())
            assertTrue(loadAttachmentPreview(big) != missing)
        }

        @Test
        fun `picked files become attachments when all are within the limit`() {
            val file = File(dir, "notes.md").apply { writeText("hello") }
            val result = assertInstanceOf(PickedFiles.Accepted::class.java, checkPickedFiles(listOf(file), maxFileSizeBytes = 100))
            val attachment = result.attachments.single()
            assertEquals("notes.md", attachment.fileName)
            assertEquals("md", attachment.mimeType)
            assertEquals(5, attachment.size)
            assertEquals(file.absolutePath, attachment.filePath)
        }

        @Test
        fun `the whole pick is rejected when any file is too large`() {
            val small = File(dir, "small.txt").apply { writeText("x") }
            val large = File(dir, "large.txt").apply { writeText("x".repeat(200)) }
            val result = assertInstanceOf(PickedFiles.TooLarge::class.java, checkPickedFiles(listOf(small, large), maxFileSizeBytes = 100))
            assertEquals(large, result.file)
        }
    }

    @Nested
    inner class TextInput {
        private fun action(isTab: Boolean = false, isEscape: Boolean = false, isKeyDown: Boolean = true, hasSuggestion: Boolean = true, shortcut: AppShortcut? = null) = chatInputKeyAction(isTab, isEscape, isKeyDown, hasSuggestion, shortcut)

        @Test
        fun `tab and escape act on a suggestion only on key down`() {
            assertEquals(ChatInputKeyAction.ACCEPT_SUGGESTION, action(isTab = true))
            assertEquals(ChatInputKeyAction.DISMISS_SUGGESTION, action(isEscape = true))
            assertEquals(ChatInputKeyAction.NONE, action(isTab = true, isKeyDown = false))
            assertEquals(ChatInputKeyAction.NONE, action(isEscape = true, hasSuggestion = false))
        }

        @Test
        fun `new line and send come from the shortcuts`() {
            assertEquals(ChatInputKeyAction.NEW_LINE, action(shortcut = AppShortcut.NEW_LINE))
            assertEquals(ChatInputKeyAction.SEND, action(shortcut = AppShortcut.SEND_MESSAGE))
            assertEquals(ChatInputKeyAction.NONE, action(shortcut = AppShortcut.ATTACH_FILE))
        }

        @Test
        fun `transcripts are appended with a space unless the text is blank`() {
            assertEquals("hello world", appendTranscript("hello", "world"))
            assertEquals("world", appendTranscript("  ", "world"))
        }
    }

    @Nested
    inner class Selections {
        @Test
        fun `image button enters and leaves image mode`() {
            assertEquals(ImageToggleResult(CreationMode.Image, isImageModelMissing = false), toggleImageMode(CreationMode.Chat, hasConfiguredImageModel = true))
            assertEquals(ImageToggleResult(CreationMode.Chat, isImageModelMissing = false), toggleImageMode(CreationMode.Image, hasConfiguredImageModel = false))
        }

        @Test
        fun `image mode stays off and reports when no image model is configured`() {
            assertEquals(ImageToggleResult(CreationMode.Chat, isImageModelMissing = true), toggleImageMode(CreationMode.Chat, hasConfiguredImageModel = false))
        }

        @Test
        fun `at most one resource collection is active`() {
            assertEquals(listOf("b"), toggleSingleSelection(listOf("a"), "b"))
            assertEquals(emptyList<String>(), toggleSingleSelection(listOf("a"), "a"))
        }

        @Test
        fun `server ids toggle in and out of the set`() {
            assertEquals(setOf("a", "b"), setOf("a").toggled("b"))
            assertEquals(setOf("a"), setOf("a", "b").toggled("b"))
        }
    }

    @Nested
    inner class McpTools {
        private fun tool(name: String, isSelected: Boolean = true) = ToolConfig(
            specification = ToolSpecification.builder().name(name).description("$name tool").build(),
            category = ToolCategory.entries.first(),
            strategy = 0,
            source = ToolSource.MCP_EXTERNAL,
            isSelected = isSelected,
        )

        private fun server(id: String, vararg tools: ToolConfig, isBuiltIn: Boolean = false) = McpServerInfo(name = id, id = id, isGlobal = true, isBuiltIn = isBuiltIn, tools = tools.toList())

        private fun List<McpServerInfo>.isSelected(serverId: String, toolName: String) = first { it.id == serverId }.tools.first { it.specification.name() == toolName }.isSelected

        @Test
        fun `a pending toggle overrides a reload that doesn't show it yet`() {
            val pending = mutableMapOf(toolSelectionKey("s", "read") to false)
            val servers = overlayPendingToolSelections(listOf(server("s", tool("read", isSelected = true))), pending)
            assertFalse(servers.isSelected("s", "read"))
            assertEquals(1, pending.size)
        }

        @Test
        fun `a pending toggle is dropped once a reload confirms it`() {
            val pending = mutableMapOf(toolSelectionKey("s", "read") to false)
            val servers = overlayPendingToolSelections(listOf(server("s", tool("read", isSelected = false))), pending)
            assertFalse(servers.isSelected("s", "read"))
            assertTrue(pending.isEmpty())
        }

        @Test
        fun `built-in servers ignore pending toggles`() {
            val pending = mutableMapOf(toolSelectionKey("builtin", "read") to false)
            val servers = overlayPendingToolSelections(listOf(server("builtin", tool("read"), isBuiltIn = true)), pending)
            assertTrue(servers.isSelected("builtin", "read"))
        }

        @Test
        fun `enabled ids of deleted servers are dropped`() {
            assertEquals(setOf("a"), reconcileEnabledServerIds(setOf("a", "gone"), listOf(server("a"), server("b")), isCatalogLoaded = true))
        }

        @Test
        fun `nothing changes when every enabled server still exists`() {
            assertNull(reconcileEnabledServerIds(setOf("a"), listOf(server("a")), isCatalogLoaded = true))
        }

        @Test
        fun `a failed load keeps the enabled ids`() {
            assertNull(reconcileEnabledServerIds(setOf("a"), emptyList(), isCatalogLoaded = false))
        }

        @Test
        fun `selecting a tool changes only that tool of that server`() {
            val servers = listOf(server("s", tool("read"), tool("write")), server("t", tool("read")))
            val updated = withToolSelected(servers, "s", "read", selected = false)
            assertFalse(updated.isSelected("s", "read"))
            assertTrue(updated.isSelected("s", "write"))
            assertTrue(updated.isSelected("t", "read"))
        }
    }
}
