/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class ChatWelcomeLinksTest {

    @Test
    fun `links open their destination and hide when navigation is missing`() {
        val opened = mutableListOf<String>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    chatWelcomeLinks(
                        onNavigateToPlans = { opened += "plans" },
                        onNavigateToAgents = null,
                        onNavigateToDiscover = { opened += "discover" },
                    )
                }
            }

            onNodeWithText("Run a step-by-step workflow with Plans").performClick()
            onNodeWithText("Explore more").performClick()
            onAllNodesWithText("Hand off coding tasks to Agents").assertCountEquals(0)

            val plansBounds = onNodeWithText("Run a step-by-step workflow with Plans").getUnclippedBoundsInRoot()
            val exploreBounds = onNodeWithText("Explore more").getUnclippedBoundsInRoot()
            assertTrue(exploreBounds.top >= plansBounds.bottom)
        }

        assertEquals(listOf("plans", "discover"), opened)
    }
}
