/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import dev.langchain4j.agent.tool.ToolSpecification
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolRegistry
import io.askimo.core.intent.ToolSource
import io.askimo.core.mcp.McpInstanceService
import io.askimo.core.mcp.McpServerInfo
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.timeout
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@AskimoTestHome
class McpToolsStateTest {
    private val tool = ToolConfig(
        specification = ToolSpecification.builder().name("read").description("Reads").build(),
        category = ToolCategory.entries.first(),
        strategy = 0,
        source = ToolSource.MCP_EXTERNAL,
    )
    private val server = McpServerInfo(name = "Files", id = "files", isGlobal = true, tools = listOf(tool))

    private fun serviceReturning(result: Result<List<McpServerInfo>>): McpInstanceService = mock<McpInstanceService>().also {
        whenever { it.listActiveMcpServers() } doReturn result
    }

    private fun McpToolsState.externalServers() = servers.filterNot { it.id == ToolRegistry.BUILTIN_SERVER_ID }

    private fun McpToolsState.loadWith(enabled: Set<String>): Set<String>? {
        var changed: Set<String>? = null
        runBlocking { load({ enabled }, { changed = it }) }
        return changed
    }

    @Test
    fun `loaded servers are listed after the built-in tools`() {
        val state = McpToolsState(serviceReturning(Result.success(listOf(server))))
        state.loadWith(emptySet())

        assertEquals(listOf(server), state.externalServers())
        assertFalse(state.isLoading)
        if (ToolRegistry.getIntentBased().isNotEmpty()) {
            assertEquals(ToolRegistry.BUILTIN_SERVER_ID, state.servers.first().id)
            assertTrue(state.servers.first().isBuiltIn)
        }
    }

    @Test
    fun `enabled ids of deleted servers are dropped and saved`() {
        val state = McpToolsState(serviceReturning(Result.success(listOf(server))))
        assertEquals(setOf("files"), state.loadWith(setOf("files", "deleted")))
    }

    @Test
    fun `a failed load keeps the enabled ids`() {
        val state = McpToolsState(serviceReturning(Result.failure(IllegalStateException("offline"))))
        assertNull(state.loadWith(setOf("files")))
        assertTrue(state.externalServers().isEmpty())
    }

    @Test
    fun `a tool toggle shows at once, is saved, and survives a reload that doesn't reflect it yet`() {
        val service = serviceReturning(Result.success(listOf(server)))
        val state = McpToolsState(service)
        state.loadWith(emptySet())

        state.setToolSelected(server, "read", selected = false, scope = CoroutineScope(Dispatchers.Unconfined))
        assertFalse(state.externalServers().single().tools.single().isSelected)
        verify(service, timeout(1_000)).setToolSelected("files", "read", false)

        state.loadWith(emptySet())
        assertFalse(state.externalServers().single().tools.single().isSelected)
    }

    @Test
    fun `built-in tools can't be toggled`() {
        val service = serviceReturning(Result.success(emptyList()))
        val state = McpToolsState(service)
        val builtIn = server.copy(id = ToolRegistry.BUILTIN_SERVER_ID, isBuiltIn = true)

        state.setToolSelected(builtIn, "read", selected = false, scope = CoroutineScope(Dispatchers.Unconfined))

        verify(service, never()).setToolSelected(any(), any(), any())
    }
}
