/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.settings

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.mcp.McpInstance
import io.askimo.core.mcp.McpInstanceService
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.LocalDateTime

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class McpServerManagementSectionUiTest {
    private val service = mock<McpInstanceService>()
    private val instance = McpInstance(
        id = "instance",
        serverId = "test-server",
        name = "Test server",
        parameterValues = emptyMap(),
        createdAt = LocalDateTime.now(),
        updatedAt = LocalDateTime.now(),
    )

    @BeforeEach
    fun setUp() {
        startKoin { modules(module { single { service } }) }
    }

    @AfterEach
    fun tearDown() {
        stopKoin()
    }

    private fun text(key: String) = LocalizationManager.getString(key)

    @Test
    fun `toggle and delete refresh the instance list`() = runComposeUiTest {
        val disabled = instance.copy(isEnabled = false)
        whenever(service.getInstances()).thenReturn(listOf(instance), listOf(disabled), emptyList())
        whenever(service.updateInstance(instance.id, enabled = false)).thenReturn(Result.success(disabled))
        whenever(service.deleteInstance(instance.id)).thenReturn(Result.success(Unit))
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                mcpServerTemplatesSection()
            }
        }
        onNodeWithText("Test server").assertExists()
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).performClick()
        waitUntil(timeoutMillis = 5_000) {
            try {
                verify(service).updateInstance(instance.id, enabled = false)
                true
            } catch (_: AssertionError) {
                false
            }
        }
        onNodeWithContentDescription(text("mcp.instance.delete.tooltip")).performClick()
        onNodeWithText(text("mcp.instance.delete.confirm.title")).assertExists()
        onNodeWithText(text("action.delete")).performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(androidx.compose.ui.test.hasText(text("mcp.instances.empty"))).fetchSemanticsNodes().isNotEmpty()
        }
        verify(service).deleteInstance(instance.id)
    }
}
