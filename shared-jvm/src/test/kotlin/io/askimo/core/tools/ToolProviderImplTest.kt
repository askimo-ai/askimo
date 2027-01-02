/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.tools

import dev.langchain4j.agent.tool.ToolSpecification
import dev.langchain4j.mcp.client.DefaultMcpClient
import dev.langchain4j.service.tool.ToolProviderRequest
import io.askimo.core.context.ChatContext
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolSource
import io.askimo.core.intent.ToolStrategy
import io.askimo.core.mcp.McpInstanceService
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

object TestProviderTools {
    fun invoke(input: String): String = input
}

class ToolProviderImplTest {
    private val service: McpInstanceService = mock()
    private val provider = ToolProviderImpl(service)
    private val request: ToolProviderRequest = mock()

    @AfterEach
    fun clearContext() = ChatContext.clear()

    @Test
    fun `null requests do not load tools`() {
        assertNull(provider.provideTools(null))
        verifyNoInteractions(service)
    }

    @Test
    fun `failed global load retains enabled built in tools`() {
        runBlocking { whenever(service.getGlobalTools()).thenReturn(Result.failure(IllegalStateException("offline"))) }
        ChatContext.setEnabledServers(setOf("builtin"))
        val tools = provider.provideTools(request)!!.tools()
        assertTrue(tools.isNotEmpty())
    }

    @Test
    fun `selected tools from enabled servers survive individual failures`() {
        val builtin = tool("valid", ToolSource.ASKIMO_BUILTIN, mapOf("className" to TestProviderTools::class.java.name, "methodName" to "invoke"))
        val missing = tool("missing", ToolSource.ASKIMO_BUILTIN)
        val badClass = tool("bad-class", ToolSource.ASKIMO_BUILTIN, mapOf("className" to "does.not.Exist", "methodName" to "invoke"))
        val badMethod = tool("bad-method", ToolSource.ASKIMO_BUILTIN, mapOf("className" to TestProviderTools::class.java.name, "methodName" to "missing"))
        val external = tool("external", ToolSource.MCP_EXTERNAL)
        val absent = tool("absent", ToolSource.MCP_EXTERNAL)
        val unselected = tool("unselected", ToolSource.MCP_EXTERNAL).copy(isSelected = false)
        val disabledServer = tool("disabled-server", ToolSource.MCP_EXTERNAL).copy(serverId = "other")
        val client: DefaultMcpClient = mock()
        runBlocking {
            whenever(service.getGlobalTools()).thenReturn(Result.success(listOf(builtin, missing, badClass, badMethod, external, absent, unselected, disabledServer)))
        }
        whenever(service.getMcpClientForTool("external")).thenReturn(client)
        ChatContext.setEnabledServers(setOf("test"))

        val result = provider.provideTools(request)!!
        assertEquals(setOf("valid", "external"), result.tools().keys.map { it.name() }.toSet())
        assertNotNull(result.toolExecutorByName("valid"))
        assertNotNull(result.toolExecutorByName("external"))
        verify(service).getMcpClientForTool("absent")
        verify(service, never()).getMcpClientForTool("unselected")
        verify(service, never()).getMcpClientForTool("disabled-server")
    }

    private fun tool(name: String, source: ToolSource, metadata: Map<String, Any> = emptyMap()) = ToolConfig(
        specification = ToolSpecification.builder().name(name).metadata(metadata).build(),
        category = ToolCategory.OTHER,
        strategy = ToolStrategy.INTENT_BASED,
        source = source,
        serverId = "test",
    )
}
