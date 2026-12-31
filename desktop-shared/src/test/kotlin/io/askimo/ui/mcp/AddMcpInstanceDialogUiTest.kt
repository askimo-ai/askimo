/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import dev.langchain4j.agent.tool.ToolSpecification
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.mcp.HttpConfig
import io.askimo.core.mcp.McpClientFactory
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
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pins the behavior of [addMcpInstanceDialog] through its public API: what it shows for a new,
 * templated and edited instance, how its fields feed the stored server definition and how a failed
 * connection test is reported.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AddMcpInstanceDialogUiTest {

    @BeforeEach
    fun startKoinWithRealFactory() {
        startKoin { modules(module { single { McpClientFactory() } }) }
    }

    @AfterEach
    fun stopKoinAgain() {
        stopKoin()
    }

    private fun text(key: String, vararg args: Any): String = LocalizationManager.getString(key, *args)

    private val optionalSuffix get() = text("mcp.instance.template.param.optional")

    private val template = McpServerDefinition(
        id = "tpl-github",
        name = "GitHub",
        description = "GitHub tools",
        transportType = TransportType.STDIO,
        stdioConfig = StdioConfig(
            commandTemplate = listOf("npx", "-y", "github-mcp", "{{token}}"),
            envTemplate = mapOf("LOG_LEVEL" to "{{level}}"),
            workingDirectory = "/work",
        ),
        parameters = listOf(
            Parameter(
                key = "token",
                label = "Access token",
                type = ParameterType.SECRET,
                placeholder = "ghp_xxx",
                description = "A personal access token",
            ),
            Parameter(
                key = "level",
                label = "Log level",
                type = ParameterType.STRING,
                isRequired = false,
                defaultValue = "info",
            ),
        ),
        protocolVersion = "2025-06-18",
    )

    private fun storedStdio(id: String) = McpServerDefinition(
        id = id,
        name = "stored $id",
        description = "stored description",
        transportType = TransportType.STDIO,
        stdioConfig = StdioConfig(
            commandTemplate = listOf("no-such-binary-xyz", "--flag", "value"),
            envTemplate = mapOf("LOG_LEVEL" to "debug"),
            workingDirectory = "/tmp/work",
        ),
        protocolVersion = "2025-11-25",
        tags = listOf("global"),
    ).also(McpServersConfig::add)

    private fun storedHttp(id: String) = McpServerDefinition(
        id = id,
        name = "stored $id",
        description = "remote description",
        transportType = TransportType.HTTP,
        httpConfig = HttpConfig(
            urlTemplate = "http://127.0.0.1:1/mcp",
            headersTemplate = mapOf("X-Trace" to "on"),
            timeoutMs = 15_000,
        ),
        tags = listOf("global"),
    ).also(McpServersConfig::add)

    private fun instanceFor(definition: McpServerDefinition, name: String = definition.name): McpInstance {
        val now = LocalDateTime.now()
        return McpInstance(
            id = "instance-${definition.id}",
            serverId = definition.id,
            name = name,
            parameterValues = emptyMap(),
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun ComposeUiTest.show(
        existingInstance: McpInstance? = null,
        templateDefinition: McpServerDefinition? = null,
        onDismiss: () -> Unit = {},
        onSave: (String, String, Map<String, String>) -> Unit = { _, _, _ -> },
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                addMcpInstanceDialog(
                    existingInstance = existingInstance,
                    templateDefinition = templateDefinition,
                    onDismiss = onDismiss,
                    onSave = onSave,
                )
            }
        }
    }

    private fun ComposeUiTest.showWith(
        gateway: McpConnectionGateway,
        existingInstance: McpInstance? = null,
        templateDefinition: McpServerDefinition? = null,
        onSave: (String, String, Map<String, String>) -> Unit = { _, _, _ -> },
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                mcpInstanceDialog(
                    existingInstance = existingInstance,
                    templateDefinition = templateDefinition,
                    gateway = gateway,
                    onDismiss = {},
                    onSave = onSave,
                )
            }
        }
    }

    private fun ComposeUiTest.field(label: String): SemanticsNodeInteraction = onNode(hasSetTextAction() and hasText(label))

    private fun SemanticsNodeInteraction.value(): String = fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    /** The text the field draws: a secure field keeps its real value in the semantics and masks only what it shows. */
    private fun SemanticsNodeInteraction.shownText(): String {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.joinToString("") { it.layoutInput.text.text }
    }

    private fun ComposeUiTest.button(label: String) = onNode(hasClickAction() and hasText(label))

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.waitForText(text: String) = waitUntil(timeoutMillis = 30_000) { exists(text) }

    private fun ComposeUiTest.testConnectionAndWaitForFailure() {
        button(text("mcp.instance.test.connection")).performClick()
        waitForText(text("mcp.instance.test.failed"))
        waitForIdle()
    }

    // ── titles ───────────────────────────────────────────────────────────────

    @Test
    fun `a new instance shows the add titles`() = runComposeUiTest {
        show()

        onNodeWithText(text("mcp.instance.add.dialog.title")).assertExists()
        onNodeWithText(text("mcp.instance.add.dialog.description")).assertExists()
    }

    @Test
    fun `an existing instance shows the edit titles`() = runComposeUiTest {
        show(existingInstance = instanceFor(storedStdio("titles-1")))

        onNodeWithText(text("mcp.instance.edit.dialog.title")).assertExists()
        onNodeWithText(text("mcp.instance.edit.dialog.description")).assertExists()
        assertTrue(!exists(text("mcp.instance.add.dialog.title")))
    }

    // ── manual mode ──────────────────────────────────────────────────────────

    @Test
    fun `a new manual instance starts with empty STDIO fields and no advanced toggle`() = runComposeUiTest {
        show()

        assertEquals("", field(text("mcp.instance.name")).value())
        assertEquals("", field(text("mcp.instance.field.description")).value())
        assertEquals("", field(text("mcp.instance.field.command")).value())
        assertEquals("", field(text("mcp.instance.field.args")).value())
        assertEquals("", field(text("mcp.instance.field.workingdir")).value())
        assertEquals("", field(text("mcp.instance.env.label")).value())
        assertTrue(!exists(text("mcp.instance.template.advanced.show")))
        assertTrue(!exists(text("mcp.instance.http.url.label")))
        onNodeWithText(text("mcp.instance.protocol.version.auto")).assertExists()
    }

    @Test
    fun `an existing STDIO instance is prefilled from its stored definition`() = runComposeUiTest {
        show(existingInstance = instanceFor(storedStdio("prefill-stdio"), name = "My server"))

        assertEquals("My server", field(text("mcp.instance.name")).value())
        assertEquals("stored description", field(text("mcp.instance.field.description")).value())
        assertEquals("no-such-binary-xyz", field(text("mcp.instance.field.command")).value())
        assertEquals("--flag value", field(text("mcp.instance.field.args")).value())
        assertEquals("/tmp/work", field(text("mcp.instance.field.workingdir")).value())
        assertEquals("LOG_LEVEL=debug", field(text("mcp.instance.env.label")).value())
        onNodeWithText("2025-11-25").assertExists()
    }

    @Test
    fun `an existing HTTP instance opens on the HTTP tab with its stored values`() = runComposeUiTest {
        show(existingInstance = instanceFor(storedHttp("prefill-http")))

        assertEquals("http://127.0.0.1:1/mcp", field(text("mcp.instance.http.url.label")).value())
        assertEquals("X-Trace=on", field(text("mcp.instance.http.headers.label")).value())
        assertEquals("15000", field(text("mcp.instance.http.timeout.label")).value())
        assertTrue(!exists(text("mcp.instance.field.command")))
    }

    @Test
    fun `switching the transport tab swaps the field set`() = runComposeUiTest {
        show()

        onNodeWithText(text("mcp.instance.transport.http")).performClick()
        waitForIdle()
        assertTrue(exists(text("mcp.instance.http.url.label")))
        assertTrue(!exists(text("mcp.instance.field.command")))

        onNodeWithText(text("mcp.instance.transport.stdio")).performClick()
        waitForIdle()
        assertTrue(exists(text("mcp.instance.field.command")))
        assertTrue(!exists(text("mcp.instance.http.url.label")))
    }

    @Test
    fun `typed values show up in the fields`() = runComposeUiTest {
        show()

        field(text("mcp.instance.name")).performTextInput("Files")
        field(text("mcp.instance.field.command")).performTextInput("npx -y server")

        assertEquals("Files", field(text("mcp.instance.name")).value())
        assertEquals("npx -y server", field(text("mcp.instance.field.command")).value())
    }

    @Test
    fun `picking a protocol version shows it in the field`() = runComposeUiTest {
        show()

        onNodeWithText(text("mcp.instance.protocol.version.auto")).performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("2025-06-18").performClick()
        waitForIdle()

        onNodeWithText("2025-06-18").assertExists()
        assertTrue(!exists(text("mcp.instance.protocol.version.auto")))
    }

    // ── template mode ────────────────────────────────────────────────────────

    @Test
    fun `a template shows its parameters with defaults and the advanced toggle`() = runComposeUiTest {
        show(templateDefinition = template)

        assertEquals("GitHub", field(text("mcp.instance.name")).value())
        assertEquals("GitHub tools", field(text("mcp.instance.field.description")).value())
        onNodeWithText(text("mcp.instance.template.config.title")).assertExists()
        onNodeWithText(text("mcp.instance.template.config.description")).assertExists()
        assertEquals("", field("Access token").value())
        assertEquals("info", field("Log level$optionalSuffix").value())
        field("Access token").performClick()
        waitForIdle()
        onNodeWithText("ghp_xxx").assertExists()
        onNodeWithText("A personal access token").assertExists()
        onNodeWithText(text("mcp.instance.template.advanced.show")).assertExists()
        assertTrue(!exists(text("mcp.instance.field.command")))
    }

    @Test
    fun `a template without parameters says no credentials are needed`() = runComposeUiTest {
        show(templateDefinition = template.copy(parameters = emptyList()))

        onNodeWithText(text("mcp.instance.template.no.credentials")).assertExists()
        assertTrue(!exists(text("mcp.instance.template.config.title")))
    }

    @Test
    fun `typing in a template parameter updates only that field`() = runComposeUiTest {
        show(templateDefinition = template)

        field("Access token").performTextInput("abc")
        field("Log level$optionalSuffix").performTextReplacement("debug")

        assertEquals("debug", field("Log level$optionalSuffix").value())
        assertTrue(field("Access token").value().isNotEmpty())
    }

    @Test
    fun `secret parameters are masked until the eye icon is toggled`() = runComposeUiTest {
        show(templateDefinition = template)

        field("Access token").performTextInput("s3cret")
        waitForIdle()
        assertEquals("s3cret", field("Access token").value())
        assertEquals("••••••", field("Access token").shownText(), "the secret must not be shown in clear text")

        onNodeWithContentDescription("Show").performClick()
        waitForIdle()
        assertEquals("s3cret", field("Access token").shownText())

        onNodeWithContentDescription("Hide").performClick()
        waitForIdle()
        assertEquals("••••••", field("Access token").shownText())
    }

    @Test
    fun `only secret parameters get the eye icon`() = runComposeUiTest {
        show(templateDefinition = template)

        assertEquals(1, onAllNodes(hasContentDescription("Show")).fetchSemanticsNodes().size)
    }

    @Test
    fun `the advanced toggle swaps the parameters for the raw template fields and back`() = runComposeUiTest {
        show(templateDefinition = template)

        onNodeWithText(text("mcp.instance.template.advanced.show")).performClick()
        waitForIdle()

        assertTrue(exists(text("mcp.instance.template.advanced.hide")))
        assertTrue(!exists(text("mcp.instance.template.config.title")))
        assertEquals("npx", field(text("mcp.instance.field.command")).value())
        assertEquals("-y github-mcp {{token}}", field(text("mcp.instance.field.args")).value())
        assertEquals("/work", field(text("mcp.instance.field.workingdir")).value())
        assertEquals("LOG_LEVEL={{level}}", field(text("mcp.instance.env.label")).value())
        onNodeWithText("2025-06-18").assertExists()

        onNodeWithText(text("mcp.instance.template.advanced.hide")).performClick()
        waitForIdle()

        assertTrue(exists(text("mcp.instance.template.config.title")))
        assertTrue(!exists(text("mcp.instance.field.command")))
    }

    @Test
    fun `parameter values survive a trip through the advanced section`() = runComposeUiTest {
        show(templateDefinition = template)

        field("Log level$optionalSuffix").performTextReplacement("trace")
        onNodeWithText(text("mcp.instance.template.advanced.show")).performClick()
        waitForIdle()
        onNodeWithText(text("mcp.instance.template.advanced.hide")).performClick()
        waitForIdle()

        assertEquals("trace", field("Log level$optionalSuffix").value())
    }

    // ── buttons ──────────────────────────────────────────────────────────────

    @Test
    fun `cancel dismisses the dialog without saving`() = runComposeUiTest {
        var dismissed = 0
        var saved = 0
        show(onDismiss = { dismissed++ }, onSave = { _, _, _ -> saved++ })

        button(text("dialog.cancel")).performClick()

        assertEquals(1, dismissed)
        assertEquals(0, saved)
    }

    @Test
    fun `both action buttons start enabled and the connection section is explained`() = runComposeUiTest {
        show()

        button(text("mcp.instance.test.connection")).assertIsEnabled()
        button(text("action.save")).assertIsEnabled()
        onNodeWithText(text("mcp.instance.connection.status")).assertExists()
        onNodeWithText(text("mcp.instance.connection.info")).assertExists()
        assertTrue(!exists(text("mcp.instance.test.failed")))
        assertTrue(!exists(text("mcp.instance.test.success")))
    }

    // ── failed connection (real factory, a definition that cannot start) ─────

    @Test
    fun `a failed test shows the failure and re-enables the buttons without saving`() = runComposeUiTest {
        var saved = 0
        show(existingInstance = instanceFor(storedStdio("fail-test-1")), onSave = { _, _, _ -> saved++ })

        testConnectionAndWaitForFailure()

        assertTrue(!exists(text("mcp.instance.test.success")))
        assertTrue(!exists(text("mcp.instance.tools.title")))
        button(text("mcp.instance.test.connection")).assertIsEnabled()
        button(text("action.save")).assertIsEnabled()
        assertEquals(0, saved)
    }

    @Test
    fun `a failed save shows the failure and does not report a save`() = runComposeUiTest {
        var saved = 0
        show(existingInstance = instanceFor(storedStdio("fail-save-1")), onSave = { _, _, _ -> saved++ })

        button(text("action.save")).performClick()
        waitForText(text("mcp.instance.test.failed"))
        waitForIdle()

        assertEquals(0, saved)
        button(text("action.save")).assertIsEnabled()
    }

    @Test
    fun `a new instance that fails its test leaves no definition behind`() = runComposeUiTest {
        show()
        field(text("mcp.instance.name")).performTextInput("Temp")
        field(text("mcp.instance.field.command")).performTextInput("no-such-binary-xyz")

        val before = McpServersConfig.getAll().map { it.id }.toSet()
        testConnectionAndWaitForFailure()

        assertEquals(before, McpServersConfig.getAll().map { it.id }.toSet())
    }

    // ── definition built from the form (observed through an edited instance, which keeps it) ───

    @Test
    fun `the STDIO form is parsed into the stored definition`() = runComposeUiTest {
        show(existingInstance = instanceFor(storedStdio("build-stdio-1")))

        field(text("mcp.instance.name")).performTextReplacement("Renamed")
        field(text("mcp.instance.field.description")).performTextReplacement("New description")
        field(text("mcp.instance.field.command")).performTextReplacement("no-such-binary-xyz \"my script.js\" 'a b'")
        field(text("mcp.instance.field.args")).performTextReplacement("--port   3000")
        field(text("mcp.instance.field.workingdir")).performTextReplacement("   ")
        field(text("mcp.instance.env.label")).performTextReplacement("LOG_LEVEL=info\n# a comment\n\nnot a pair\nURL=http://x?a=b\n  PAD = spaced  ")
        testConnectionAndWaitForFailure()

        assertEquals(
            McpServerDefinition(
                id = "build-stdio-1",
                name = "Renamed",
                description = "New description",
                transportType = TransportType.STDIO,
                stdioConfig = StdioConfig(
                    commandTemplate = listOf("no-such-binary-xyz", "my script.js", "a b", "--port", "3000"),
                    envTemplate = mapOf("LOG_LEVEL" to "info", "URL" to "http://x?a=b", "PAD" to "spaced"),
                    workingDirectory = null,
                ),
                httpConfig = null,
                protocolVersion = "2025-11-25",
                tags = listOf("global"),
            ),
            McpServersConfig.get("build-stdio-1"),
        )
    }

    @Test
    fun `untouched STDIO fields are stored as they were`() = runComposeUiTest {
        show(existingInstance = instanceFor(storedStdio("build-stdio-2")))

        testConnectionAndWaitForFailure()

        val stored = McpServersConfig.get("build-stdio-2")
        assertEquals("/tmp/work", stored?.stdioConfig?.workingDirectory)
        assertEquals(listOf("no-such-binary-xyz", "--flag", "value"), stored?.stdioConfig?.commandTemplate)
        assertEquals(mapOf("LOG_LEVEL" to "debug"), stored?.stdioConfig?.envTemplate)
    }

    @Test
    fun `the HTTP form is parsed into the stored definition`() = runComposeUiTest {
        show(existingInstance = instanceFor(storedHttp("build-http-1")))

        field(text("mcp.instance.http.url.label")).performTextReplacement("http://127.0.0.1:1/other")
        field(text("mcp.instance.http.headers.label")).performTextReplacement("X-Trace=off\nX-Other = two")
        field(text("mcp.instance.http.timeout.label")).performTextReplacement("2500")
        testConnectionAndWaitForFailure()

        assertEquals(
            McpServerDefinition(
                id = "build-http-1",
                name = "stored build-http-1",
                description = "remote description",
                transportType = TransportType.HTTP,
                stdioConfig = null,
                httpConfig = HttpConfig(
                    urlTemplate = "http://127.0.0.1:1/other",
                    headersTemplate = mapOf("X-Trace" to "off", "X-Other" to "two"),
                    timeoutMs = 2_500,
                ),
                protocolVersion = null,
                tags = listOf("global"),
            ),
            McpServersConfig.get("build-http-1"),
        )
    }

    @Test
    fun `an unparsable timeout falls back to one minute`() = runComposeUiTest {
        show(existingInstance = instanceFor(storedHttp("build-http-2")))

        field(text("mcp.instance.http.timeout.label")).performTextReplacement("soon")
        testConnectionAndWaitForFailure()

        assertEquals(60_000L, McpServersConfig.get("build-http-2")?.httpConfig?.timeoutMs)
    }

    @Test
    fun `switching an edited HTTP instance to STDIO stores a STDIO definition`() = runComposeUiTest {
        show(existingInstance = instanceFor(storedHttp("build-switch-1")))

        onNodeWithText(text("mcp.instance.transport.stdio")).performClick()
        waitForIdle()
        field(text("mcp.instance.field.command")).performTextInput("no-such-binary-xyz")
        testConnectionAndWaitForFailure()

        val stored = McpServersConfig.get("build-switch-1")
        assertEquals(TransportType.STDIO, stored?.transportType)
        assertEquals(listOf("no-such-binary-xyz"), stored?.stdioConfig?.commandTemplate)
        assertNull(stored?.httpConfig)
    }

    @Test
    fun `choosing auto-detect clears the stored protocol version`() = runComposeUiTest {
        show(existingInstance = instanceFor(storedStdio("build-version-1")))

        onNodeWithText("2025-11-25").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText(text("mcp.instance.protocol.version.auto")).performClick()
        waitForIdle()
        testConnectionAndWaitForFailure()

        assertNull(McpServersConfig.get("build-version-1")?.protocolVersion)
    }

    // ── connection flow (fake gateway, so a server can succeed) ──────────────

    private val readFile = ToolSpecification.builder().name("read_file").description("Reads a file").build()
    private val writeFile = ToolSpecification.builder().name("write_file").build()

    @Test
    fun `a successful test shows the success and the tools the server offers`() = runComposeUiTest {
        val gateway = FakeGateway().apply { outcome = { Result.success(listOf(readFile, writeFile)) } }
        val saved = CopyOnWriteArrayList<String>()
        showWith(gateway, onSave = { id, _, _ -> saved += id })

        button(text("mcp.instance.test.connection")).performClick()
        waitForText(text("mcp.instance.test.success"))
        waitForIdle()

        assertTrue(!exists(text("mcp.instance.test.failed")))
        onNodeWithText(text("mcp.instance.tools.title")).assertExists()
        onNodeWithText(text("mcp.instance.tools.count", "2")).assertExists()
        onNodeWithText("read_file").assertExists()
        onNodeWithText("Reads a file").assertExists()
        onNodeWithText("write_file").assertExists()
        button(text("mcp.instance.test.connection")).assertIsEnabled()
        button(text("action.save")).assertIsEnabled()
        assertTrue(saved.isEmpty())
        assertTrue(gateway.saved.isEmpty())
    }

    @Test
    fun `a new instance is tested under a temporary global id`() = runComposeUiTest {
        val gateway = FakeGateway()
        showWith(gateway)
        field(text("mcp.instance.name")).performTextInput("Files")

        button(text("mcp.instance.test.connection")).performClick()
        waitForText(text("mcp.instance.test.success"))

        val call = gateway.calls.single()
        assertTrue(call.serverId.startsWith("global-"))
        assertEquals(call.serverId, call.serverDef.id)
        assertEquals("Files", call.instanceName)
        assertTrue(call.isTemporary)
    }

    @Test
    fun `an edited instance is tested under its own id and stays stored`() = runComposeUiTest {
        val gateway = FakeGateway()
        showWith(gateway, existingInstance = instanceFor(storedStdio("flow-edit-1")))

        button(text("mcp.instance.test.connection")).performClick()
        waitForText(text("mcp.instance.test.success"))

        val call = gateway.calls.single()
        assertEquals("flow-edit-1", call.serverId)
        assertEquals("flow-edit-1", call.serverDef.id)
        assertEquals(false, call.isTemporary)
    }

    @Test
    fun `while a test runs only the test button is busy and both buttons are disabled`() = runComposeUiTest {
        val gateway = FakeGateway().apply { gate = CompletableDeferred() }
        showWith(gateway)

        button(text("mcp.instance.test.connection")).performClick()
        waitForIdle()

        button(text("mcp.instance.testing")).assertIsNotEnabled()
        button(text("action.save")).assertIsNotEnabled()
        assertTrue(!exists(text("mcp.instance.saving")))

        gateway.gate?.complete(Unit)
        waitForText(text("mcp.instance.test.success"))
        waitForIdle()

        button(text("mcp.instance.test.connection")).assertIsEnabled()
        button(text("action.save")).assertIsEnabled()
        assertTrue(!exists(text("mcp.instance.testing")))
    }

    @Test
    fun `while saving only the save button is busy and both buttons are disabled`() = runComposeUiTest {
        val gateway = FakeGateway().apply { gate = CompletableDeferred() }
        showWith(gateway)

        button(text("action.save")).performClick()
        waitForIdle()

        button(text("mcp.instance.saving")).assertIsNotEnabled()
        button(text("mcp.instance.test.connection")).assertIsNotEnabled()
        assertTrue(!exists(text("mcp.instance.testing")))

        gateway.gate?.complete(Unit)
        waitUntil(timeoutMillis = 30_000) { gateway.saved.isNotEmpty() }
        waitForIdle()

        button(text("action.save")).assertIsEnabled()
    }

    @Test
    fun `save stores the connected definition and reports its id and name`() = runComposeUiTest {
        val gateway = FakeGateway()
        val reported = CopyOnWriteArrayList<Triple<String, String, Map<String, String>>>()
        showWith(gateway, onSave = { id, name, params -> reported += Triple(id, name, params) })
        field(text("mcp.instance.name")).performTextInput("Files")
        field(text("mcp.instance.field.command")).performTextInput("npx -y server")

        button(text("action.save")).performClick()
        waitUntil(timeoutMillis = 30_000) { reported.isNotEmpty() }
        waitForIdle()

        val serverId = gateway.calls.single().serverId
        assertEquals(listOf(Triple(serverId, "Files", emptyMap<String, String>())), reported.toList())
        val stored = gateway.saved.single()
        assertEquals(serverId, stored.id)
        assertEquals("Files", stored.name)
        assertEquals(listOf("npx", "-y", "server"), stored.stdioConfig?.commandTemplate)
        onNodeWithText(text("mcp.instance.test.success")).assertExists()
    }

    @Test
    fun `a failed connection shows the reason and no tools`() = runComposeUiTest {
        val gateway = FakeGateway().apply { outcome = { Result.failure(IllegalStateException("server refused")) } }
        showWith(gateway)

        button(text("mcp.instance.test.connection")).performClick()
        waitForText(text("mcp.instance.test.failed"))
        waitForIdle()

        onNodeWithText("server refused").assertExists()
        assertTrue(!exists(text("mcp.instance.tools.title")))
        button(text("mcp.instance.test.connection")).assertIsEnabled()
    }

    @Test
    fun `a connection failure without a message shows the generic reason`() = runComposeUiTest {
        val gateway = FakeGateway().apply { outcome = { throw IllegalStateException() } }
        showWith(gateway)

        button(text("mcp.instance.test.connection")).performClick()
        waitForText(text("mcp.instance.test.failed"))
        waitForIdle()

        onNodeWithText("Failed to connect to MCP server. Check your configuration.").assertExists()
    }

    @Test
    fun `a failing save is reported as a failure and not as a save`() = runComposeUiTest {
        val gateway = FakeGateway().apply { saveFailure = IllegalStateException("disk full") }
        val reported = CopyOnWriteArrayList<String>()
        showWith(gateway, onSave = { id, _, _ -> reported += id })

        button(text("action.save")).performClick()
        waitForText("disk full")
        waitForIdle()

        onNodeWithText(text("mcp.instance.test.failed")).assertExists()
        assertTrue(!exists(text("mcp.instance.test.success")))
        assertTrue(reported.isEmpty())
        button(text("action.save")).assertIsEnabled()
    }

    @Test
    fun `a failing save without a message shows the save failure text`() = runComposeUiTest {
        val gateway = FakeGateway().apply { saveFailure = IllegalStateException() }
        showWith(gateway)

        button(text("action.save")).performClick()
        waitForText("Failed to save MCP instance")
    }

    @Test
    fun `testing again clears the previous result, tools and error while it runs`() = runComposeUiTest {
        val gateway = FakeGateway().apply { outcome = { Result.success(listOf(readFile)) } }
        showWith(gateway)
        button(text("mcp.instance.test.connection")).performClick()
        waitForText(text("mcp.instance.test.success"))
        waitForIdle()
        onNodeWithText("read_file").assertExists()

        gateway.gate = CompletableDeferred()
        gateway.outcome = { Result.failure(IllegalStateException("second failure")) }
        button(text("mcp.instance.test.connection")).performClick()
        waitForIdle()

        assertTrue(!exists(text("mcp.instance.test.success")))
        assertTrue(!exists(text("mcp.instance.tools.title")))
        assertTrue(!exists("read_file"))

        gateway.gate?.complete(Unit)
        waitForText("second failure")
        waitForIdle()

        gateway.gate = CompletableDeferred()
        gateway.outcome = { Result.success(emptyList()) }
        button(text("mcp.instance.test.connection")).performClick()
        waitForIdle()

        assertTrue(!exists("second failure"))
        assertTrue(!exists(text("mcp.instance.test.failed")))

        gateway.gate?.complete(Unit)
        waitForText(text("mcp.instance.test.success"))
    }

    @Test
    fun `a template with filled parameters is resolved before it is tested`() = runComposeUiTest {
        val gateway = FakeGateway()
        showWith(gateway, templateDefinition = template)
        field("Access token").performTextInput("abc123")

        button(text("mcp.instance.test.connection")).performClick()
        waitForText(text("mcp.instance.test.success"))

        val definition = gateway.calls.single().serverDef
        assertEquals("GitHub", definition.name)
        assertEquals("GitHub tools", definition.description)
        assertEquals(listOf("npx", "-y", "github-mcp", "abc123"), definition.stdioConfig?.commandTemplate)
        assertEquals(mapOf("LOG_LEVEL" to "info"), definition.stdioConfig?.envTemplate)
        assertEquals("/work", definition.stdioConfig?.workingDirectory)
        assertEquals("2025-06-18", definition.protocolVersion)
    }

    @Test
    fun `a template in advanced mode is tested from its raw fields`() = runComposeUiTest {
        val gateway = FakeGateway()
        showWith(gateway, templateDefinition = template)
        field("Access token").performTextInput("abc123")
        onNodeWithText(text("mcp.instance.template.advanced.show")).performClick()
        waitForIdle()
        field(text("mcp.instance.field.command")).performTextReplacement("custom-server")
        field(text("mcp.instance.field.args")).performTextReplacement("--port 80")

        button(text("mcp.instance.test.connection")).performClick()
        waitForText(text("mcp.instance.test.success"))

        val definition = gateway.calls.single().serverDef
        assertEquals(listOf("custom-server", "--port", "80"), definition.stdioConfig?.commandTemplate)
        assertEquals(listOf("global"), definition.tags)
    }
}

private class FakeGateway : McpConnectionGateway {
    class Call(
        val serverId: String,
        val serverDef: McpServerDefinition,
        val instanceName: String,
        val isTemporary: Boolean,
    )

    val calls = CopyOnWriteArrayList<Call>()
    val saved = CopyOnWriteArrayList<McpServerDefinition>()

    @Volatile var gate: CompletableDeferred<Unit>? = null

    @Volatile var outcome: () -> Result<List<ToolSpecification>> = { Result.success(emptyList()) }

    @Volatile var saveFailure: Exception? = null

    override suspend fun listTools(
        serverId: String,
        serverDef: McpServerDefinition,
        instanceName: String,
        isTemporary: Boolean,
    ): Result<List<ToolSpecification>> {
        calls += Call(serverId, serverDef, instanceName, isTemporary)
        gate?.await()
        return outcome()
    }

    override fun save(serverDef: McpServerDefinition) {
        saveFailure?.let { throw it }
        saved += serverDef
    }
}
