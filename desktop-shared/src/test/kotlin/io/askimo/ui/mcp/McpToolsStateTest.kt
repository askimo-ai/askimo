/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class McpToolsStateTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gateway = FakeMcpToolsGateway()
    private val state = McpToolsState(gateway, scope)

    @AfterEach
    fun stopScope() {
        scope.cancel()
    }

    private fun load(instanceId: String = "inst") = runBlocking { state.load(instanceId) }

    private fun awaitUntil(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out waiting for $message" }
            Thread.sleep(10)
        }
    }

    private fun tool(name: String): ToolConfig = state.tools.orEmpty().single { it.specification.name() == name }

    private fun loaded(vararg tools: ToolConfig) {
        gateway.onList = { Result.success(tools.toList()) }
        load()
    }

    // ── load ─────────────────────────────────────────────────────────────────

    @Test
    fun `starts out loading with nothing to show`() {
        assertTrue(state.isLoading)
        assertNull(state.tools)
        assertNull(state.loadError)
        assertNull(state.exportResult)
        assertEquals("", state.searchQuery)
        assertFalse(state.hasTools)
        assertEquals(emptyList<ToolConfig>(), state.filteredTools)
    }

    @Test
    fun `loading the tools of an instance makes them available`() {
        val a = toolConfig("a")
        val b = toolConfig("b")
        loaded(a, b)

        assertEquals(listOf("inst"), gateway.listCalls.toList())
        assertEquals(listOf(a, b), state.tools)
        assertEquals(listOf(a, b), state.filteredTools)
        assertTrue(state.hasTools)
        assertFalse(state.isLoading)
        assertNull(state.loadError)
    }

    @Test
    fun `an instance without tools has none to show`() {
        loaded()

        assertEquals(emptyList<ToolConfig>(), state.tools)
        assertFalse(state.hasTools)
        assertFalse(state.isLoading)
    }

    @Test
    fun `is loading with no error while the gateway answers`() = runBlocking {
        val reply = CompletableDeferred<Result<List<ToolConfig>>>()
        val requested = CompletableDeferred<Unit>()
        gateway.onList = {
            requested.complete(Unit)
            reply.await()
        }

        val job = launch(Dispatchers.Default) { state.load("inst") }
        requested.await()

        assertTrue(state.isLoading)
        assertNull(state.loadError)
        reply.complete(Result.success(listOf(toolConfig("a"))))
        job.join()
        assertFalse(state.isLoading)
    }

    @Test
    fun `a failed load records the message and leaves no tools`() {
        gateway.onList = { Result.failure(IllegalStateException("server exploded")) }
        load()

        assertEquals("server exploded", state.loadError)
        assertNull(state.tools)
        assertFalse(state.isLoading)
    }

    @Test
    fun `a timed out load records the friendly message`() {
        gateway.onList = { Result.failure(TimeoutException("slow")) }
        load()
        assertEquals(TOOLS_TIMEOUT_MESSAGE, state.loadError)
    }

    @Test
    fun `a failure without a message records the generic one`() {
        gateway.onList = { Result.failure(IllegalStateException()) }
        load()
        assertEquals(TOOLS_LOAD_FAILED_MESSAGE, state.loadError)
    }

    @Test
    fun `an exception thrown by the gateway is recorded like a failure`() {
        gateway.onList = { throw IllegalStateException("boom") }
        load()

        assertEquals("boom", state.loadError)
        assertFalse(state.isLoading)
    }

    @Test
    fun `an exception without a message records the generic one`() {
        gateway.onList = { throw IllegalStateException() }
        load()
        assertEquals(TOOLS_LOAD_FAILED_MESSAGE, state.loadError)
    }

    @Test
    fun `a thrown timeout is recorded with its own message`() {
        gateway.onList = { throw TimeoutException("slow") }
        load()
        assertEquals("slow", state.loadError)
    }

    @Test
    fun `cancelling a load stops loading and records no error`() = runBlocking {
        val requested = CompletableDeferred<Unit>()
        gateway.onList = {
            requested.complete(Unit)
            awaitCancellation()
        }

        val job = launch(Dispatchers.Default) { state.load("inst") }
        requested.await()
        assertTrue(state.isLoading)
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertFalse(state.isLoading)
        assertNull(state.loadError)
    }

    @Test
    fun `a successful reload clears the earlier error`() {
        gateway.onList = { Result.failure(IllegalStateException("down")) }
        load()
        assertEquals("down", state.loadError)

        gateway.onList = { Result.success(listOf(toolConfig("a"))) }
        load()

        assertNull(state.loadError)
        assertEquals(listOf("a"), state.tools.orEmpty().map { it.specification.name() })
    }

    @Test
    fun `a failed reload keeps the tools loaded before`() {
        loaded(toolConfig("a"))

        gateway.onList = { Result.failure(IllegalStateException("down")) }
        load("other")

        assertEquals("down", state.loadError)
        assertTrue(state.hasTools)
        assertEquals(listOf("inst", "other"), gateway.listCalls.toList())
    }

    // ── search ───────────────────────────────────────────────────────────────

    @Test
    fun `the search query narrows the filtered tools`() {
        loaded(toolConfig("read_file", "Reads a file"), toolConfig("send_email", "Sends an email"))

        state.searchQuery = "EMAIL"
        assertEquals(listOf("send_email"), state.filteredTools.map { it.specification.name() })

        state.searchQuery = ""
        assertEquals(2, state.filteredTools.size)
    }

    @Test
    fun `the filtered tools follow changes to the tools`() {
        loaded(toolConfig("read_file", "Reads a file"))
        state.searchQuery = "file"
        assertEquals(1, state.filteredTools.size)

        loaded(toolConfig("send_email", "Sends an email"))
        assertEquals(emptyList<ToolConfig>(), state.filteredTools)
    }

    // ── enabling ─────────────────────────────────────────────────────────────

    @Test
    fun `enabling a tool is reflected before it is persisted`() {
        loaded(toolConfig("a", isEnabled = false, isSelected = false), toolConfig("b", isEnabled = false, isSelected = false))
        val release = CountDownLatch(1)
        gateway.beforePersist = { release.await(30, TimeUnit.SECONDS) }

        state.setToolEnabled("inst", "a", true)

        assertTrue(tool("a").isEnabled)
        assertTrue(tool("a").isSelected)
        assertFalse(tool("b").isEnabled)
        assertTrue(gateway.enabledCalls.isEmpty())

        release.countDown()
        awaitUntil("the persisted change") { gateway.enabledCalls.isNotEmpty() }
        assertEquals(listOf(EnabledCall("inst", "a", true)), gateway.enabledCalls.toList())
    }

    @Test
    fun `disabling a tool keeps it selected and persists the choice`() {
        loaded(toolConfig("a"))

        state.setToolEnabled("inst-2", "a", false)

        assertFalse(tool("a").isEnabled)
        assertTrue(tool("a").isSelected)
        awaitUntil("the persisted change") { gateway.enabledCalls.isNotEmpty() }
        assertEquals(EnabledCall("inst-2", "a", false), gateway.enabledCalls[0])
    }

    @Test
    fun `enabling before anything is loaded changes nothing locally but still persists`() {
        state.setToolEnabled("inst", "a", true)

        assertNull(state.tools)
        awaitUntil("the persisted change") { gateway.enabledCalls.isNotEmpty() }
    }

    // ── approval ─────────────────────────────────────────────────────────────

    @Test
    fun `an approval policy is persisted before it is reflected`() {
        loaded(toolConfig("a"), toolConfig("b"))
        val release = CountDownLatch(1)
        gateway.beforePersist = { release.await(30, TimeUnit.SECONDS) }

        state.setToolApproval("inst", "a", ToolApprovalPolicy.ALWAYS_AUTO)

        assertEquals(ToolApprovalPolicy.DEFAULT, tool("a").approvalPolicy)
        release.countDown()
        awaitUntil("the policy to be reflected") { tool("a").approvalPolicy == ToolApprovalPolicy.ALWAYS_AUTO }
        assertEquals(ToolApprovalPolicy.DEFAULT, tool("b").approvalPolicy)
        assertEquals(listOf(ApprovalCall("inst", "a", ToolApprovalPolicy.ALWAYS_AUTO)), gateway.approvalCalls.toList())
    }

    // ── export ───────────────────────────────────────────────────────────────

    @Test
    fun `exporting without tools does nothing`() {
        state.export("My Server", "Export")
        loaded()
        state.export("My Server", "Export")

        Thread.sleep(200)
        assertTrue(gateway.pickCalls.isEmpty())
        assertNull(state.exportResult)
    }

    @Test
    fun `exporting writes the tools to the chosen file`(@TempDir dir: File) {
        val target = File(dir, "tools.json")
        gateway.exportTarget = target
        loaded(toolConfig("a", "first"))

        state.export("My Server", "Export Tools")
        awaitUntil("the export") { state.exportResult != null }

        assertEquals(McpToolsExportResult.Saved(target.absolutePath), state.exportResult)
        assertEquals(listOf(PickCall("My_Server_tools", "Export Tools")), gateway.pickCalls.toList())
        assertEquals(toolsToJson(state.tools.orEmpty()), target.readText())
    }

    @Test
    fun `cancelling the file dialog is a failed export`() {
        gateway.exportTarget = null
        loaded(toolConfig("a"))

        state.export("x", "t")
        awaitUntil("the export") { state.exportResult != null }

        assertEquals(McpToolsExportResult.Failed("Export cancelled"), state.exportResult)
    }

    @Test
    fun `a file that cannot be written is a failed export with the reason`(@TempDir dir: File) {
        gateway.exportTarget = dir
        loaded(toolConfig("a"))

        state.export("x", "t")
        awaitUntil("the export") { state.exportResult != null }

        val failed = state.exportResult as McpToolsExportResult.Failed
        assertTrue(failed.reason.isNotBlank())
    }

    @Test
    fun `a failure without a message is reported as unknown`() {
        gateway.pickFailure = IllegalStateException()
        loaded(toolConfig("a"))

        state.export("x", "t")
        awaitUntil("the export") { state.exportResult != null }

        assertEquals(McpToolsExportResult.Failed("Unknown error"), state.exportResult)
    }

    @Test
    fun `a failure carries its message`() {
        gateway.pickFailure = IllegalStateException("no permission")
        loaded(toolConfig("a"))

        state.export("x", "t")
        awaitUntil("the export") { state.exportResult != null }

        assertEquals(McpToolsExportResult.Failed("no permission"), state.exportResult)
    }

    @Test
    fun `the latest export outcome replaces the earlier one`(@TempDir dir: File) {
        loaded(toolConfig("a"))
        gateway.exportTarget = null
        state.export("x", "t")
        awaitUntil("the first export") { state.exportResult is McpToolsExportResult.Failed }

        val target = File(dir, "again.json")
        gateway.exportTarget = target
        state.export("x", "t")
        awaitUntil("the second export") { state.exportResult is McpToolsExportResult.Saved }

        assertEquals(McpToolsExportResult.Saved(target.absolutePath), state.exportResult)
    }
}
