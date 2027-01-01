/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.ChatDirective
import io.askimo.core.chat.domain.ResourceCollection
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ReasoningEffort
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import kotlin.time.Clock

/** Pins the behavior of the pieces [chatInputField] is built from, through their UI. */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ChatInputComponentsUiTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    private fun ComposeUiTest.show(content: @Composable () -> Unit) {
        setContent { askimoTheme(lightColorScheme(), FontSettings()) { content() } }
    }

    @Test
    fun `edit banner cancels the edit`() = runComposeUiTest {
        var isCancelled = false
        show { editModeBanner(ChatMessageDTO(id = "m", content = "hi", isUser = true, timestamp = null), onCancelEdit = { isCancelled = true }) }

        onNodeWithContentDescription(text("message.cancel.edit")).performClick()

        assertTrue(isCancelled)
    }

    @Test
    fun `send is disabled without text`() = runComposeUiTest {
        show { sendOrStopButton(isBusy = false, isEditing = false, canSend = false, onSend = {}, onStop = {}) }

        onNodeWithContentDescription(text("message.send")).assertIsNotEnabled()
    }

    @Test
    fun `send button sends, or updates when editing`() = runComposeUiTest {
        var sends = 0
        show { sendOrStopButton(isBusy = false, isEditing = true, canSend = true, onSend = { sends++ }, onStop = {}) }

        onNodeWithContentDescription(text("message.update.regenerate")).performClick()

        assertEquals(1, sends)
    }

    @Test
    fun `stop replaces send while the AI is busy`() = runComposeUiTest {
        var isStopped = false
        show { sendOrStopButton(isBusy = true, isEditing = false, canSend = true, onSend = {}, onStop = { isStopped = true }) }

        onNodeWithContentDescription("Chat stop").performClick()

        assertTrue(isStopped)
        assertTrue(onAllNodesWithText(text("message.send")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `reasoning chip offers every effort and reports the pick`() = runComposeUiTest {
        var picked: ReasoningEffort? = null
        show { reasoningEffortChip(effort = ReasoningEffort.MEDIUM, isLoading = false, onEffortSelected = { picked = it }) }

        onNodeWithText("Medium").performClick()
        onNodeWithText(text("chat.reasoning.effort.low")).performClick()

        assertEquals(ReasoningEffort.LOW, picked)
    }

    @Test
    fun `image mode chip goes back to chat mode`() = runComposeUiTest {
        var isCancelled = false
        show { imageModeChip(onCancel = { isCancelled = true }) }

        onNodeWithContentDescription(text("chat.create.image.mode.cancel")).performClick()

        assertTrue(isCancelled)
    }

    @Test
    fun `attachment can be removed`() = runComposeUiTest {
        var isRemoved = false
        val attachment = FileAttachmentDTO(id = "a", fileName = "photo.png", mimeType = "png", size = 10, createdAt = Clock.System.now())
        show { fileAttachmentItem(attachment, onRemove = { isRemoved = true }) }

        onNodeWithText("photo.png").assertExists()
        onNodeWithContentDescription(text("chat.attachment.remove")).performClick()

        assertTrue(isRemoved)
    }

    private fun directives(): ChatInputDirectives {
        val service = mock<ChatDirectiveService> {
            on { listAllDirectives() } doReturn listOf(
                ChatDirective(id = "formal", name = "Formal", content = "Be formal"),
                ChatDirective(id = "short", name = "Short", content = "Be brief"),
            )
        }
        return ChatInputDirectives(service).apply { load() }
    }

    @Test
    fun `picking a directive applies it`() = runComposeUiTest {
        var toggled: String? = "none"
        show { directiveChip(directives(), selectedDirective = null, isLoading = false, onToggleDirective = { toggled = it }) }

        onNodeWithContentDescription(text("chat.directive")).performClick()
        onNodeWithText("Short").performClick()

        assertEquals("short", toggled)
    }

    @Test
    fun `unchecking the applied directive clears it`() = runComposeUiTest {
        var toggled: String? = "none"
        show { directiveChip(directives(), selectedDirective = "formal", isLoading = false, onToggleDirective = { toggled = it }) }

        // The chip shows the applied directive's name.
        onNodeWithText("Formal").performClick()
        onNode(isToggleable() and isOn()).performClick()

        assertNull(toggled)
    }

    @Test
    fun `picking a resource collection reports it`() = runComposeUiTest {
        val collections = ChatInputResourceCollections().apply {
            available = listOf(ResourceCollection(id = "hr", name = "HR Handbook"), ResourceCollection(id = "tech", name = "Tech Docs"))
        }
        var toggled: String? = null
        show {
            resourceCollectionsChip(collections, activeCollectionIds = listOf("hr"), isLoading = false, onToggleCollection = { toggled = it })
        }

        // The chip shows the active collection.
        onNodeWithText("HR Handbook").performClick()
        onNodeWithText("Tech Docs").performClick()

        assertEquals("tech", toggled)
    }
}
