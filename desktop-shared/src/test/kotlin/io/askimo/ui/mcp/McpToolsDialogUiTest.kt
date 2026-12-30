/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolStrategy
import io.askimo.core.mcp.McpInstance
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.core.mcp.Parameter
import io.askimo.core.mcp.ParameterType
import io.askimo.core.mcp.StdioConfig
import io.askimo.core.mcp.TransportType
import io.askimo.core.mcp.config.McpServersConfig
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.TimeoutException

/**
 * Pins the behavior of [mcpToolsDialogWithGateway] through its UI: the instance information card,
 * the loading / failed / empty / loaded states, the search, the per-tool controls and the JSON export.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class McpToolsDialogUiTest {

    private fun text(key: String, vararg args: Any): String = LocalizationManager.getString(key, *args)

    private val maskedValue = "••••••••"

    private fun instance(
        id: String = "instance-1",
        name: String = "My Server",
        serverId: String = "unknown-server",
        parameters: Map<String, String> = emptyMap(),
    ): McpInstance {
        val now = LocalDateTime.now()
        return McpInstance(
            id = id,
            serverId = serverId,
            name = name,
            parameterValues = parameters,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun ComposeUiTest.show(
        gateway: FakeMcpToolsGateway,
        instance: McpInstance = instance(),
        onDismiss: () -> Unit = {},
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                mcpToolsDialogWithGateway(instance, gateway, onDismiss)
            }
        }
    }

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.waitForText(text: String) = waitUntil(timeoutMillis = 30_000) { exists(text) }

    private fun ComposeUiTest.button(label: String) = onNode(hasClickAction() and hasText(label))

    private fun ComposeUiTest.switches() = onAllNodes(isToggleable())

    private fun ComposeUiTest.searchField(): SemanticsNodeInteraction = onNode(hasSetTextAction())

    private fun ComposeUiTest.hasSearchField() = onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    private fun gatewayWith(vararg tools: ToolConfig) = FakeMcpToolsGateway().apply {
        onList = { Result.success(tools.toList()) }
    }

    private fun threeTools() = gatewayWith(
        toolConfig("read_file", "Reads a file from disk", ToolCategory.FILE_READ),
        toolConfig("send_email", "Send an Email message", ToolCategory.COMMUNICATION),
        toolConfig("list_dir", null, ToolCategory.FILE_READ),
    )

    // ── header and instance information ──────────────────────────────────────

    @Test
    fun `title carries the instance name and the info card shows the server id`() = runComposeUiTest {
        show(gatewayWith(toolConfig("a")), instance(name = "Acme", serverId = "acme-srv"))

        waitForText(text("mcp.tools.dialog.title", "Acme"))
        assertTrue(exists(text("mcp.tools.dialog.instance.info")))
        assertTrue(exists(text("mcp.instance.field.serverId")))
        assertTrue(exists("acme-srv"))
    }

    @Test
    fun `the parameters section only appears when the instance has parameters`() = runComposeUiTest {
        show(gatewayWith(toolConfig("a")))
        waitForText(text("mcp.tools.dialog.count", 1))
        assertFalse(exists(text("mcp.tools.dialog.parameters")))
    }

    @Test
    fun `parameters are listed and conventionally named secrets are masked until revealed`() = runComposeUiTest {
        show(
            gatewayWith(toolConfig("a")),
            instance(parameters = mapOf("region" to "eu-west", "API_KEY" to "s3cr3t")),
        )
        waitForText(text("mcp.tools.dialog.count", 1))

        assertTrue(exists(text("mcp.tools.dialog.parameters")))
        assertTrue(exists("region"))
        assertTrue(exists("eu-west"))
        assertTrue(exists("API_KEY"))
        assertFalse(exists("s3cr3t"))
        assertTrue(exists(maskedValue))
        assertEquals(1, onAllNodesWithContentDescription(text("mcp.instance.password.show")).fetchSemanticsNodes().size)

        onNodeWithContentDescription(text("mcp.instance.password.show")).performClick()
        waitForIdle()
        assertTrue(exists("s3cr3t"))
        assertFalse(exists(maskedValue))

        onNodeWithContentDescription(text("mcp.instance.password.hide")).performClick()
        waitForIdle()
        assertFalse(exists("s3cr3t"))
        assertTrue(exists(maskedValue))
    }

    @Test
    fun `revealing one secret leaves the others masked`() = runComposeUiTest {
        show(
            gatewayWith(toolConfig("a")),
            instance(parameters = mapOf("API_KEY" to "first-secret", "ACCESS_TOKEN" to "second-secret")),
        )
        waitForText(text("mcp.tools.dialog.count", 1))
        assertEquals(2, onAllNodesWithText(maskedValue).fetchSemanticsNodes().size)

        onAllNodesWithContentDescription(text("mcp.instance.password.show"))[0].performClick()
        waitForIdle()

        assertEquals(1, onAllNodesWithText(maskedValue).fetchSemanticsNodes().size)
        assertEquals(1, onAllNodesWithContentDescription(text("mcp.instance.password.hide")).fetchSemanticsNodes().size)
        assertEquals(1, onAllNodesWithContentDescription(text("mcp.instance.password.show")).fetchSemanticsNodes().size)
    }

    @Test
    fun `the server definition decides which parameters are secret`() = runComposeUiTest {
        McpServersConfig.add(
            McpServerDefinition(
                id = "defined-srv",
                name = "Defined",
                description = "d",
                transportType = TransportType.STDIO,
                stdioConfig = StdioConfig(commandTemplate = listOf("npx", "{{region}}", "{{API_KEY}}")),
                parameters = listOf(
                    Parameter(key = "region", label = "Region", type = ParameterType.SECRET),
                    Parameter(key = "API_KEY", label = "Key", type = ParameterType.STRING),
                ),
            ),
        )
        show(
            gatewayWith(toolConfig("a")),
            instance(serverId = "defined-srv", parameters = mapOf("region" to "eu-west", "API_KEY" to "plain-key")),
        )
        waitForText(text("mcp.tools.dialog.count", 1))

        assertFalse(exists("eu-west"))
        assertTrue(exists("plain-key"))
        assertEquals(1, onAllNodesWithContentDescription(text("mcp.instance.password.show")).fetchSemanticsNodes().size)
    }

    // ── load states ──────────────────────────────────────────────────────────

    @Test
    fun `shows a spinner message and no search or export while loading`() = runComposeUiTest {
        val gate = CompletableDeferred<Result<List<ToolConfig>>>()
        val gateway = FakeMcpToolsGateway().apply { onList = { gate.await() } }
        show(gateway)

        waitForIdle()
        assertTrue(exists(text("mcp.tools.dialog.loading")))
        assertFalse(hasSearchField())
        assertFalse(exists(text("mcp.tools.dialog.export")))

        gate.complete(Result.success(listOf(toolConfig("a"), toolConfig("b"))))
        waitForText(text("mcp.tools.dialog.count", 2))
        assertFalse(exists(text("mcp.tools.dialog.loading")))
        assertTrue(hasSearchField())
        assertTrue(exists(text("mcp.tools.dialog.export")))
    }

    @Test
    fun `loads the tools of the instance once`() = runComposeUiTest {
        val gateway = gatewayWith(toolConfig("a"))
        show(gateway, instance(id = "inst-9"))
        waitForText(text("mcp.tools.dialog.count", 1))
        assertEquals(listOf("inst-9"), gateway.listCalls.toList())
    }

    @Test
    fun `reloads when the instance changes`() = runComposeUiTest {
        val gateway = gatewayWith(toolConfig("a"))
        var current by mutableStateOf(instance(id = "first"))
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                mcpToolsDialogWithGateway(current, gateway) {}
            }
        }
        waitUntil(timeoutMillis = 30_000) { gateway.listCalls.size == 1 }

        current = instance(id = "second")
        waitUntil(timeoutMillis = 30_000) { gateway.listCalls.size == 2 }
        assertEquals(listOf("first", "second"), gateway.listCalls.toList())
    }

    @Test
    fun `a failure carries its message and hides the tool list`() = runComposeUiTest {
        val gateway = FakeMcpToolsGateway().apply { onList = { Result.failure(IllegalStateException("server exploded")) } }
        show(gateway)

        waitForText("server exploded")
        assertFalse(exists(text("mcp.tools.dialog.loading")))
        assertFalse(exists(text("mcp.tools.dialog.empty")))
        assertFalse(hasSearchField())
    }

    @Test
    fun `a failure without a message falls back to a generic one`() = runComposeUiTest {
        val gateway = FakeMcpToolsGateway().apply { onList = { Result.failure(IllegalStateException()) } }
        show(gateway)
        waitForText("Failed to load tools")
    }

    @Test
    fun `timeouts are reported with a friendly message however they surface`() {
        val timeouts = listOf<() -> Throwable>(
            { TimeoutException("slow") },
            { RuntimeException("wrapped", TimeoutException("slow")) },
            { RuntimeException("java.util.concurrent.TimeoutException: slow") },
            { RuntimeException("something TIMEOUTEXCEPTION happened") },
        )
        timeouts.forEach { make ->
            runComposeUiTest {
                val gateway = FakeMcpToolsGateway().apply { onList = { Result.failure(make()) } }
                show(gateway)
                waitForText(timeoutMessage)
            }
        }
    }

    @Test
    fun `other failures are not mistaken for timeouts`() = runComposeUiTest {
        val gateway = FakeMcpToolsGateway().apply { onList = { Result.failure(RuntimeException("connection refused")) } }
        show(gateway)
        waitForText("connection refused")
        assertFalse(exists(timeoutMessage))
    }

    @Test
    fun `an exception thrown by the gateway is reported like a failure`() = runComposeUiTest {
        val gateway = FakeMcpToolsGateway().apply { onList = { throw IllegalStateException("boom") } }
        show(gateway)
        waitForText("boom")
        assertFalse(exists(text("mcp.tools.dialog.loading")))
    }

    @Test
    fun `an exception without a message falls back to a generic one`() = runComposeUiTest {
        val gateway = FakeMcpToolsGateway().apply { onList = { throw IllegalStateException() } }
        show(gateway)
        waitForText("Failed to load tools")
    }

    @Test
    fun `tools loaded earlier stay available for search and export when a reload fails`() = runComposeUiTest {
        val gateway = FakeMcpToolsGateway().apply { onList = { id -> if (id == "first") Result.success(listOf(toolConfig("a"))) else Result.failure(IllegalStateException("gone")) } }
        var current by mutableStateOf(instance(id = "first"))
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                mcpToolsDialogWithGateway(current, gateway) {}
            }
        }
        waitForText(text("mcp.tools.dialog.count", 1))

        current = instance(id = "second")
        waitForText("gone")
        assertFalse(exists(text("mcp.tools.dialog.count", 1)))
        assertTrue(hasSearchField())
        assertTrue(exists(text("mcp.tools.dialog.export")))
    }

    @Test
    fun `an instance without tools says so and offers no search or export`() = runComposeUiTest {
        show(gatewayWith())

        waitForText(text("mcp.tools.dialog.empty"))
        assertFalse(hasSearchField())
        assertFalse(exists(text("mcp.tools.dialog.export")))
        assertTrue(exists(text("dialog.close")))
    }

    // ── loaded list ──────────────────────────────────────────────────────────

    @Test
    fun `lists every tool with its description category and strategy`() = runComposeUiTest {
        show(
            gatewayWith(
                toolConfig("intent_tool", "Intent description", ToolCategory.DATABASE, ToolStrategy.INTENT_BASED),
                toolConfig("followup_tool", null, ToolCategory.WEATHER, ToolStrategy.FOLLOW_UP_BASED),
                toolConfig("both_tool", "Both description", ToolCategory.SEARCH, ToolStrategy.BOTH),
                toolConfig("weird_tool", null, ToolCategory.OTHER, 0),
            ),
        )

        waitForText(text("mcp.tools.dialog.count", 4))
        listOf("intent_tool", "followup_tool", "both_tool", "weird_tool").forEach { assertTrue(exists(it), it) }
        assertTrue(exists("Intent description"))
        assertTrue(exists("Both description"))
        assertTrue(exists(text("mcp.tool.category.DATABASE.desc")))
        assertTrue(exists(text("mcp.tool.category.WEATHER.desc")))
        assertTrue(exists(text("mcp.tool.category.SEARCH.desc")))
        assertTrue(exists(text("mcp.tool.category.OTHER.desc")))
        assertTrue(exists(text("mcp.instance.tool.strategy.intent")))
        assertTrue(exists(text("mcp.instance.tool.strategy.followup")))
        assertTrue(exists(text("mcp.instance.tool.strategy.both")))
        assertTrue(exists(text("mcp.instance.tool.strategy.unknown")))
        assertEquals(4, onAllNodesWithText(text("mcp.tool.enabled.label")).fetchSemanticsNodes().size)
        assertEquals(4, onAllNodesWithText(text("mcp.tool.approval.label")).fetchSemanticsNodes().size)
    }

    // ── search ───────────────────────────────────────────────────────────────

    @Test
    fun `search matches names and descriptions ignoring case and surrounding blanks`() = runComposeUiTest {
        show(threeTools())
        waitForText(text("mcp.tools.dialog.count", 3))

        searchField().performTextInput("EMAIL")
        waitForText(text("mcp.tools.dialog.search.count", 1, 3))
        assertTrue(exists("send_email"))
        assertFalse(exists("read_file"))
        assertFalse(exists("list_dir"))
    }

    @Test
    fun `search by name keeps tools without a description reachable`() = runComposeUiTest {
        show(threeTools())
        waitForText(text("mcp.tools.dialog.count", 3))

        searchField().performTextInput("  LIST_d ")
        waitForText(text("mcp.tools.dialog.search.count", 1, 3))
        assertTrue(exists("list_dir"))
        assertFalse(exists("read_file"))
    }

    @Test
    fun `search without a match says so`() = runComposeUiTest {
        show(threeTools())
        waitForText(text("mcp.tools.dialog.count", 3))

        searchField().performTextInput("zzz")
        waitForText(text("mcp.tools.dialog.search.empty"))
        assertTrue(exists(text("mcp.tools.dialog.search.count", 0, 3)))
        assertFalse(exists("read_file"))
        assertFalse(exists("send_email"))
    }

    @Test
    fun `a blank search shows every tool and the plain count`() = runComposeUiTest {
        show(threeTools())
        waitForText(text("mcp.tools.dialog.count", 3))

        searchField().performTextInput("   ")
        waitForIdle()
        assertTrue(exists(text("mcp.tools.dialog.count", 3)))
        assertTrue(exists("read_file"))
        assertTrue(exists("send_email"))
        assertTrue(exists("list_dir"))
    }

    // ── enabled switch ───────────────────────────────────────────────────────

    @Test
    fun `the switches reflect each tool's enabled state`() = runComposeUiTest {
        show(gatewayWith(toolConfig("on_tool"), toolConfig("off_tool", isEnabled = false)))
        waitForText(text("mcp.tools.dialog.count", 2))

        switches()[0].assertIsOn()
        switches()[1].assertIsOff()
    }

    @Test
    fun `toggling a switch updates the row and persists the choice`() = runComposeUiTest {
        val gateway = gatewayWith(toolConfig("first"), toolConfig("second"))
        show(gateway, instance(id = "inst-7"))
        waitForText(text("mcp.tools.dialog.count", 2))

        switches()[1].performScrollTo().performClick()
        waitUntil(timeoutMillis = 30_000) { gateway.enabledCalls.size == 1 }
        switches()[0].assertIsOn()
        switches()[1].assertIsOff()
        assertEquals(listOf(EnabledCall("inst-7", "second", false)), gateway.enabledCalls.toList())

        switches()[1].performScrollTo().performClick()
        waitUntil(timeoutMillis = 30_000) { gateway.enabledCalls.size == 2 }
        switches()[1].assertIsOn()
        assertEquals(EnabledCall("inst-7", "second", true), gateway.enabledCalls[1])
    }

    // ── approval policy ──────────────────────────────────────────────────────

    @Test
    fun `a category that needs approval offers to switch to always auto and back`() = runComposeUiTest {
        val gateway = gatewayWith(toolConfig("writer", category = ToolCategory.FILE_WRITE))
        show(gateway, instance(id = "inst-3"))
        waitForText(text("mcp.tools.dialog.count", 1))

        val require = text("mcp.tool.approval.require_approval")
        val auto = text("mcp.tool.approval.always_auto")

        button(require).performScrollTo().performClick()
        waitForIdle()
        assertTrue(gateway.approvalCalls.isEmpty())

        button(auto).performScrollTo().performClick()
        waitUntil(timeoutMillis = 30_000) { gateway.approvalCalls.size == 1 }
        assertEquals(ApprovalCall("inst-3", "writer", ToolApprovalPolicy.ALWAYS_AUTO), gateway.approvalCalls[0])

        // the row reflects the change straight away, so "always auto" is now the selected choice
        waitForIdle()
        button(auto).performScrollTo().performClick()
        waitForIdle()
        assertEquals(1, gateway.approvalCalls.size)

        button(require).performScrollTo().performClick()
        waitUntil(timeoutMillis = 30_000) { gateway.approvalCalls.size == 2 }
        assertEquals(ApprovalCall("inst-3", "writer", ToolApprovalPolicy.REQUIRE_APPROVAL), gateway.approvalCalls[1])
    }

    @Test
    fun `a safe category runs automatically until the user requires approval`() = runComposeUiTest {
        val gateway = gatewayWith(toolConfig("reader", category = ToolCategory.FILE_READ))
        show(gateway)
        waitForText(text("mcp.tools.dialog.count", 1))

        button(text("mcp.tool.approval.always_auto")).performScrollTo().performClick()
        waitForIdle()
        assertTrue(gateway.approvalCalls.isEmpty())

        button(text("mcp.tool.approval.require_approval")).performScrollTo().performClick()
        waitUntil(timeoutMillis = 30_000) { gateway.approvalCalls.size == 1 }
        assertEquals(ToolApprovalPolicy.REQUIRE_APPROVAL, gateway.approvalCalls[0].policy)
    }

    @Test
    fun `an explicit policy wins over the category default`() = runComposeUiTest {
        val gateway = gatewayWith(
            toolConfig("explicit_auto", category = ToolCategory.EXECUTE, approvalPolicy = ToolApprovalPolicy.ALWAYS_AUTO),
        )
        show(gateway)
        waitForText(text("mcp.tools.dialog.count", 1))

        button(text("mcp.tool.approval.always_auto")).performScrollTo().performClick()
        waitForIdle()
        assertTrue(gateway.approvalCalls.isEmpty())

        button(text("mcp.tool.approval.require_approval")).performScrollTo().performClick()
        waitUntil(timeoutMillis = 30_000) { gateway.approvalCalls.size == 1 }
    }

    @Test
    fun `a policy change only touches the tool it was made on`() = runComposeUiTest {
        val gateway = gatewayWith(
            toolConfig("writer_a", category = ToolCategory.FILE_WRITE),
            toolConfig("writer_b", category = ToolCategory.FILE_WRITE),
        )
        show(gateway)
        waitForText(text("mcp.tools.dialog.count", 2))

        onAllNodes(hasClickAction() and hasText(text("mcp.tool.approval.always_auto")))[0].performScrollTo().performClick()
        waitUntil(timeoutMillis = 30_000) { gateway.approvalCalls.size == 1 }
        waitForIdle()

        // the second tool is still on "require approval", so choosing it again does nothing
        onAllNodes(hasClickAction() and hasText(text("mcp.tool.approval.require_approval")))[1].performScrollTo().performClick()
        waitForIdle()
        assertEquals(1, gateway.approvalCalls.size)
        assertEquals("writer_a", gateway.approvalCalls[0].toolName)
    }

    // ── actions ──────────────────────────────────────────────────────────────

    @Test
    fun `the close button dismisses the dialog`() = runComposeUiTest {
        var dismissed = 0
        show(gatewayWith(toolConfig("a")), onDismiss = { dismissed++ })
        waitForText(text("mcp.tools.dialog.count", 1))

        button(text("dialog.close")).performClick()
        assertEquals(1, dismissed)
    }

    // ── export ───────────────────────────────────────────────────────────────

    @Test
    fun `export writes the tools as JSON and reports the path`(@TempDir dir: File) = runComposeUiTest {
        val target = File(dir, "out.json")
        val gateway = gatewayWith(
            toolConfig("alpha", "Say \"hi\"\nnow", ToolCategory.DATABASE, ToolStrategy.INTENT_BASED),
            toolConfig("beta", null, ToolCategory.EXECUTE, ToolStrategy.BOTH),
        ).apply { exportTarget = target }
        show(gateway, instance(name = "My Server"))
        waitForText(text("mcp.tools.dialog.count", 2))

        button(text("mcp.tools.dialog.export")).performClick()
        waitForText(text("mcp.tools.dialog.export.success").replace("{0}", target.absolutePath))

        assertEquals(listOf(PickCall("My_Server_tools", text("mcp.tools.dialog.export"))), gateway.pickCalls.toList())
        val expected = listOf(
            "[",
            "  {",
            "    \"name\": \"alpha\",",
            "    \"description\": \"Say \\\"hi\\\"\\nnow\",",
            "    \"category\": \"DATABASE\",",
            "    \"strategy\": 1",
            "  },",
            "  {",
            "    \"name\": \"beta\",",
            "    \"description\": null,",
            "    \"category\": \"EXECUTE\",",
            "    \"strategy\": 3",
            "  }",
            "]",
        ).joinToString("\n")
        assertEquals(expected, target.readText())
    }

    @Test
    fun `export escapes backslashes tabs and carriage returns`(@TempDir dir: File) = runComposeUiTest {
        val target = File(dir, "escapes.json")
        val gateway = gatewayWith(toolConfig("a\\b", "tab\there\rcr")).apply { exportTarget = target }
        show(gateway)
        waitForText(text("mcp.tools.dialog.count", 1))

        button(text("mcp.tools.dialog.export")).performClick()
        waitForText(text("mcp.tools.dialog.export.success").replace("{0}", target.absolutePath))

        val json = target.readText()
        assertTrue(json.contains("\"name\": \"a\\\\b\","), json)
        assertTrue(json.contains("\"description\": \"tab\\there\\rcr\","), json)
    }

    @Test
    fun `cancelling the file dialog is reported as a failed export`() = runComposeUiTest {
        val gateway = gatewayWith(toolConfig("a")).apply { exportTarget = null }
        show(gateway)
        waitForText(text("mcp.tools.dialog.count", 1))

        button(text("mcp.tools.dialog.export")).performClick()
        waitForText(text("mcp.tools.dialog.export.failed").replace("{0}", "Export cancelled"))
    }

    @Test
    fun `a file that cannot be written is reported as a failed export`(@TempDir dir: File) = runComposeUiTest {
        val gateway = gatewayWith(toolConfig("a")).apply { exportTarget = dir }
        show(gateway)
        waitForText(text("mcp.tools.dialog.count", 1))

        button(text("mcp.tools.dialog.export")).performClick()
        val failurePrefix = text("mcp.tools.dialog.export.failed").substringBefore("{0}")
        val successPrefix = text("mcp.tools.dialog.export.success").substringBefore("{0}")
        waitUntil(timeoutMillis = 30_000) {
            onAllNodes(hasText(failurePrefix, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse(onAllNodes(hasText(successPrefix, substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `a later export replaces the earlier message`(@TempDir dir: File) = runComposeUiTest {
        val target = File(dir, "later.json")
        val gateway = gatewayWith(toolConfig("a"))
        show(gateway)
        waitForText(text("mcp.tools.dialog.count", 1))

        button(text("mcp.tools.dialog.export")).performClick()
        waitForText(text("mcp.tools.dialog.export.failed").replace("{0}", "Export cancelled"))

        gateway.exportTarget = target
        button(text("mcp.tools.dialog.export")).performClick()
        waitForText(text("mcp.tools.dialog.export.success").replace("{0}", target.absolutePath))
        assertFalse(exists(text("mcp.tools.dialog.export.failed").replace("{0}", "Export cancelled")))
    }

    private val timeoutMessage =
        "Connection timeout: Unable to connect to MCP server. Please check if the server is running and accessible."
}
