/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.askimo.core.i18n.LocalizationManager
import io.askimo.tools.chart.MermaidChartData
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.service.MermaidCliNotAvailableException
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pins the Mermaid chart through its UI, with a fake CLI, cache and AI model. */
@OptIn(ExperimentalTestApi::class)
class MermaidChartRendererUiTest {
    private class RecordingClipboard : ClipboardManager {
        var copied: AnnotatedString? = null

        override fun setText(annotatedString: AnnotatedString) {
            copied = annotatedString
        }

        override fun getText(): AnnotatedString? = copied
    }

    private val backend = FakeMermaidChartBackend()
    private val clipboard = RecordingClipboard()

    @Test
    fun `the CLI check is shown until it finishes`() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        backend.cliCheckGate = gate
        show()

        onNodeWithText("Checking Mermaid CLI...").assertExists()

        gate.complete(Unit)
        awaitDiagram()
    }

    @Test
    fun `a rendered diagram is shown and cached`() = runComposeUiTest {
        show()

        awaitDiagram()
        assertEquals(listOf(DIAGRAM), backend.renders)
        assertEquals(1, backend.cache.size)
    }

    @Test
    fun `a cached diagram is shown without the CLI`() = runComposeUiTest {
        backend.cachedForAnyKey = pngImage()
        show()

        awaitDiagram()
        assertEquals(0, backend.cliChecks)
        assertTrue(backend.renders.isEmpty())
    }

    @Test
    fun `a failed render is fixed by the AI, and the fix is shown and reported`() = runComposeUiTest {
        backend.renderer = { diagram -> if (diagram == DIAGRAM) error("Parse error on line 2") else pngImage() }
        backend.fixer = { "```mermaid\nflowchart TD\nA-->C\n```" }
        show()

        awaitDiagram()
        assertEquals(listOf(DIAGRAM, "flowchart TD\nA-->C"), backend.renders)
        assertTrue(backend.prompts.single().contains("Parse error on line 2"))
        assertEquals(listOf(Triple("m1", DIAGRAM, "flowchart TD\nA-->C")), backend.fixReports)
    }

    @Test
    fun `a fix is not reported without an entity id`() = runComposeUiTest {
        backend.renderer = { diagram -> if (diagram == DIAGRAM) error("Parse error") else pngImage() }
        backend.fixer = { "fixed" }
        show(entityId = null)

        awaitDiagram()
        assertTrue(backend.fixReports.isEmpty())
    }

    @Test
    fun `after three failed fixes the error card shows the last error, and each prompt has every earlier attempt`() = runComposeUiTest {
        failEveryRender()
        show()

        awaitText(text("mermaid.error.rendering.title"))
        onNodeWithText("error in fix3").assertExists()
        assertEquals(listOf(DIAGRAM, "fix1", "fix2", "fix3"), backend.renders)
        assertEquals(3, backend.prompts.size)
        val lastPrompt = backend.prompts.last()
        listOf(DIAGRAM, "fix1", "fix2", "error in $DIAGRAM", "error in fix1", "error in fix2").forEach { part ->
            assertTrue(lastPrompt.contains(part), "the last prompt misses $part")
        }
    }

    @Test
    fun `Retry starts over from the original diagram with three fixes`() = runComposeUiTest {
        failEveryRender()
        show()
        awaitText(text("mermaid.error.rendering.title"))

        onNodeWithText(text("mermaid.button.retry")).performClick()

        waitUntil(timeoutMillis = 5_000) { backend.renders.size == 8 }
        assertEquals(listOf(DIAGRAM, "fix4", "fix5", "fix6"), backend.renders.drop(4))
        awaitText(text("mermaid.error.rendering.title"))
    }

    @Test
    fun `the error card shows and copies the diagram that failed`() = runComposeUiTest {
        failEveryRender()
        show()
        awaitText(text("mermaid.error.rendering.title"))

        onNodeWithText(text("mermaid.error.code.show")).performClick()
        onNodeWithText("fix3").assertExists()
        onNodeWithContentDescription(text("mermaid.button.copy.code")).performClick()

        assertEquals("fix3", clipboard.copied?.text)
        onNodeWithText(text("mermaid.error.code.hide")).performClick()
        onNodeWithText("fix3").assertDoesNotExist()
    }

    @Test
    fun `the CLI going missing during a render shows the setup card`() = runComposeUiTest {
        backend.renderer = { throw MermaidCliNotAvailableException("mmdc not found") }
        show()

        awaitText(text("mermaid.setup.required.title"))
    }

    @Test
    fun `without the CLI, Install installs it and then renders the diagram`() = runComposeUiTest {
        backend.isCliInstalled = false
        backend.installer = { onOutput ->
            onOutput("added 1 package")
            backend.isCliInstalled = true
            true
        }
        show()
        awaitText(text("mermaid.setup.required.title"))
        onNodeWithText(text("mermaid.setup.node.required")).assertDoesNotExist()

        onNodeWithText(text("mermaid.setup.button.install")).performClick()

        awaitDiagram()
        assertEquals(1, backend.cliResets)
    }

    @Test
    fun `a failed install shows the failure and the install output`() = runComposeUiTest {
        backend.isCliInstalled = false
        backend.installer = { onOutput ->
            onOutput("npm ERR! boom")
            false
        }
        show()
        awaitText(text("mermaid.setup.required.title"))

        onNodeWithText(text("mermaid.setup.button.install")).performClick()

        awaitText(text("mermaid.setup.install.failed"))
        onNodeWithText("npm ERR! boom", substring = true).assertExists()
        assertEquals(0, backend.cliResets)
    }

    @Test
    fun `without npm the setup card links to Node_js and to the guide`() = runComposeUiTest {
        backend.isCliInstalled = false
        backend.isNpmInstalled = false
        show()
        awaitText(text("mermaid.setup.node.required"))
        onNodeWithText(text("mermaid.setup.button.install")).assertDoesNotExist()

        onNodeWithText(text("mermaid.setup.button.download.node")).performClick()
        onNodeWithText(text("mermaid.setup.button.open.guide")).performClick()

        assertEquals(
            listOf(text("mermaid.setup.node.link"), text("mermaid.setup.instructions.link")),
            backend.openedUrls,
        )
    }

    @Test
    fun `Check Again checks the CLI again`() = runComposeUiTest {
        backend.isCliInstalled = false
        show()
        awaitText(text("mermaid.setup.required.title"))

        backend.isCliInstalled = true
        onNodeWithText(text("mermaid.setup.button.check.again")).performClick()

        awaitDiagram()
        assertEquals(1, backend.cliResets)
        assertEquals(2, backend.cliChecks)
    }

    @Test
    fun `the zoom buttons resize the diagram, never below half size`() = runComposeUiTest {
        show()
        awaitDiagram()
        val image = onNodeWithContentDescription("Mermaid Diagram")
        image.assertWidthIsEqualTo(50.dp)

        onNodeWithContentDescription(text("mermaid.button.zoom.out")).performClick()
        image.assertWidthIsEqualTo(50.dp)

        onNodeWithContentDescription(text("mermaid.button.zoom.in")).performClick()
        image.assertWidthIsEqualTo(60.dp)

        onNodeWithContentDescription(text("mermaid.button.reset.zoom")).performClick()
        image.assertWidthIsEqualTo(100.dp)
    }

    @Test
    fun `the zoom is kept while a changed diagram renders`() = runComposeUiTest {
        var diagram by mutableStateOf(DIAGRAM)
        show(diagram = { diagram })
        awaitDiagram()
        onNodeWithContentDescription(text("mermaid.button.zoom.in")).performClick()

        val gate = CompletableDeferred<Unit>()
        backend.cliCheckGate = gate
        diagram = "flowchart TD\nA-->C"
        awaitText(text("mermaid.rendering.progress"))
        gate.complete(Unit)

        awaitDiagram()
        onNodeWithContentDescription("Mermaid Diagram").assertWidthIsEqualTo(60.dp)
    }

    @Test
    fun `Copy Code copies the diagram that is shown, which is the AI fix once one rendered`() = runComposeUiTest {
        backend.renderer = { diagram -> if (diagram == DIAGRAM) error("Parse error") else pngImage() }
        backend.fixer = { "fixed" }
        show()
        awaitDiagram()

        onNodeWithContentDescription(text("mermaid.button.copy.code")).performClick()

        assertEquals("fixed", clipboard.copied?.text)
        onNodeWithText(text("mermaid.feedback.copied")).assertExists()
    }

    @Test
    fun `an AI fix equal to the one that just failed is still rendered`() = runComposeUiTest {
        backend.renderer = { diagram -> error("error in $diagram") }
        backend.fixer = { "same fix" }
        show()

        awaitText(text("mermaid.error.rendering.title"))
        assertEquals(listOf(DIAGRAM, "same fix", "same fix", "same fix"), backend.renders)
    }

    private fun failEveryRender() {
        backend.renderer = { diagram -> error("error in $diagram") }
        backend.fixer = { "fix${backend.prompts.size}" }
    }

    private fun ComposeUiTest.show(entityId: String? = "m1", diagram: () -> String = { DIAGRAM }) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                    Box(Modifier.size(800.dp, 600.dp)) {
                        mermaidChart(MermaidChartData(title = "", diagram = diagram()), backend, entityId = entityId)
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.awaitDiagram() {
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasContentDescription("Mermaid Diagram")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.awaitText(text: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun text(key: String): String = LocalizationManager.getString(key)

    private companion object {
        const val DIAGRAM = "flowchart TD\nA-->B"
    }
}
