/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.system.UpdateAvailableEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.LlamaModelDownloadCancelledEvent
import io.askimo.core.event.user.LlamaModelDownloadCompletedEvent
import io.askimo.core.event.user.LlamaModelDownloadStartedEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.preferences.AccountPreferences
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAskimoWindowId
import io.askimo.ui.shell.state.AgentWindowController
import io.askimo.ui.shell.state.LocalAgentWindowController
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.spy
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class NotificationFlowUiTest {
    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun ComposeUiTest.emit(event: Event) {
        runBlocking { EventBus.emit(event) }
        waitForIdle()
    }

    private fun ComposeUiTest.awaitText(value: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `download updates replace one card and cancellation removes it without clearing unread`() = runComposeUiTest {
        setContent { askimoTheme(lightColorScheme(), FontSettings()) { notificationIcon {} } }
        onNodeWithContentDescription("Events").performClick()
        emit(LlamaModelDownloadStartedEvent("model", "Model"))
        awaitText(text("event.llama_download.model.started"))
        onNodeWithText(text("event.notification.title", 1)).assertExists()
        emit(LlamaModelDownloadCompletedEvent("model", "Model"))
        awaitText(text("event.llama_download.model.completed"))
        onNodeWithText(text("event.notification.title", 1)).assertExists()
        onNodeWithText(text("event.llama_download.model.started")).assertDoesNotExist()
        emit(LlamaModelDownloadCancelledEvent("model"))
        awaitText(text("event.notification.empty"))
        onNodeWithText("1").assertExists()
    }

    @Test
    fun `indexing failures open the popup and clearing removes events and unread count`() = runComposeUiTest {
        setContent { askimoTheme(lightColorScheme(), FontSettings()) { notificationIcon {} } }
        emit(IndexingFailedEvent("id", "Docs", IndexingContainerType.PROJECT, "failure"))
        awaitText(text("event.indexing.failed"))
        onNodeWithText(text("event.notification.clear.all")).performClick()
        onNodeWithText(text("event.notification.empty")).assertExists()
        onNodeWithText("1").assertDoesNotExist()
    }

    @Test
    fun `closing update popup persists the version and suppresses reopening`() = runComposeUiTest {
        val update = UpdateAvailableEvent("1", "update-test-version", "", "https://example.com")
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Box(Modifier.size(900.dp)) {
                    Box(Modifier.align(Alignment.BottomEnd)) { notificationIcon {} }
                    Box(Modifier.size(40.dp).testTag("outside"))
                }
            }
        }
        emit(update)
        awaitText(text("event.update.available"))
        onNodeWithTag("outside").performTouchInput { click() }
        waitForIdle()
        onNodeWithText(text("event.update.available")).assertDoesNotExist()
        runOnIdle { assertEquals(update.latestVersion, AccountPreferences.device().getDismissedUpdateVersion()) }
        emit(update)
        onNodeWithText(text("event.update.available")).assertDoesNotExist()
        onNodeWithText("2").assertExists()
    }

    @Test
    fun `global events are not shown in an agent window`() = runComposeUiTest {
        val controller = spy(AgentWindowController())
        val event = IndexingFailedEvent("id", "Docs", IndexingContainerType.PROJECT, "failure")
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                CompositionLocalProvider(
                    LocalAskimoWindowId provides AskimoWindowId.Agent(),
                    LocalAgentWindowController provides controller,
                ) { notificationIcon {} }
            }
        }
        emit(event)
        verify(controller, timeout(5_000)).presents(any(), eq(event))
        onNodeWithText(text("event.indexing.failed")).assertDoesNotExist()
        onNodeWithText("1").assertDoesNotExist()
    }

    @Test
    fun `popup groups updates before other events and clears all`() = runComposeUiTest {
        val items = mutableStateListOf(
            NotificationEventItem("error", IndexingFailedEvent("id", "Docs", IndexingContainerType.PROJECT, "failure")),
            NotificationEventItem("update", UpdateAvailableEvent("1", "2", "", "https://example.com")),
        )
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                notificationPopup(items, {}, {}, { items.remove(it) }, { items.clear() })
            }
        }
        onNodeWithText(text("event.update.available")).assertExists()
        onNodeWithText(text("event.notification.group.errors")).assertExists()
        onNodeWithText(text("event.indexing.failed")).assertExists()
        val updateTop = onNodeWithText(text("event.update.available")).getUnclippedBoundsInRoot().top
        val dividerTop = onNodeWithText(text("event.notification.group.errors")).getUnclippedBoundsInRoot().top
        val errorTop = onNodeWithText(text("event.indexing.failed")).getUnclippedBoundsInRoot().top
        assertTrue(updateTop < dividerTop && dividerTop < errorTop)
        onNodeWithText(text("event.notification.clear.all")).performClick()
        onNodeWithText(text("event.notification.empty")).assertExists()
    }
}
