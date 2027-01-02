/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.window.AgentWindowLauncher
import io.askimo.ui.common.window.LocalAgentWindowLauncher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class AgentRunPanelHeaderTest {

    @Test
    fun `new agent window stays available when new chat is disabled`() = runComposeUiTest {
        val openedWorkspaces = mutableListOf<Workspace?>()

        setContent {
            CompositionLocalProvider(
                LocalAgentWindowLauncher provides AgentWindowLauncher { openedWorkspaces += it },
            ) {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentRunPanelHeader(
                        hasActiveConversation = false,
                        isChatMaximized = false,
                        onNewChat = {},
                        onToggleChatMaximized = {},
                        onCollapse = {},
                    )
                }
            }
        }

        onNodeWithText(string("chat.new")).assertIsNotEnabled()
        onNodeWithContentDescription(string("menu.new.agent.window")).performClick()
        onNodeWithText(string("menu.new.agent.window")).performClick()

        assertEquals(1, openedWorkspaces.size)
        assertNull(openedWorkspaces.single())
    }

    private fun string(key: String) = LocalizationManager.getString(key)
}
