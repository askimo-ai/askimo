/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFilesKnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.FilePreviewRequestEvent
import io.askimo.core.event.internal.IndexRemovalEvent
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.event.internal.ProjectRefreshEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexStateManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.preferences.PanelLayoutPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * Pins the project side panel (header, indexing status, "more" menu, re-index and add-material flows, the knowledge
 * source tree with its file viewer, and the resize handles) through its UI, against a real database and the real
 * event bus, so the panel can be split into smaller composables safely.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ProjectSidePanelUiTest {
    private companion object {
        const val WINDOW_HEIGHT = 768
        const val DEFAULT_WIDTH = 400
        const val COLLAPSED_WIDTH = 56
        const val DEFAULT_VIEWER_RATIO_PERCENT = 50
        const val ICON_AREA_WIDTH_PX = 30
        const val STATUS_ICON_SOLID_ALPHA = 0.95f
        const val COLOR_TOLERANCE = 0.08f
        const val BACKGROUND_TOLERANCE = 0.02f

        // header: top padding + 32dp icon button, then spacer + divider + spacer, so the content area starts here
        const val CONTENT_TOP = 16 + 32 + 12 + 1 + 4
        const val HANDLE_HEIGHT = 6
    }

    @TempDir
    lateinit var tmp: Path

    private val events = CopyOnWriteArrayList<Event>()
    private val collector = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @BeforeEach
    fun setUp() {
        // The panel writes through the singleton. Migrate a fresh in-memory database before Compose starts.
        DatabaseManager.reset()
        DatabaseManager.initializeWithDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))

        // undispatched, so the subscription exists before the first event is posted
        collector.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.collect { events += it }
        }
    }

    @AfterEach
    fun tearDown() {
        collector.cancel()
        DatabaseManager.reset()
    }

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private class Calls {
        val expanded = mutableListOf<Boolean>()
        val chatAdds = mutableListOf<List<String>>()
        var setProject: (Project?) -> Unit = {}
    }

    private class StatusColors {
        var error = Color.Unspecified
        var onSurface = Color.Unspecified
        var tertiary = Color.Unspecified
    }

    private val colors = StatusColors()

    private fun createProject(sources: List<KnowledgeSourceConfig> = emptyList(), name: String = "Demo"): Project = DatabaseManager.getInstance().getProjectRepository().createProject(
        Project(id = "", name = name, description = "about demo", knowledgeSources = sources),
    )

    private fun storedSources(project: Project) = DatabaseManager.getInstance().getProjectRepository().getProject(project.id)!!.knowledgeSources

    private inline fun <reified T : Event> eventsOf(): List<T> = events.filterIsInstance<T>()

    // Creating a project also posts sync events of its own, so only the events the panel sends are compared.
    private fun panelEvents() = events.filter { it is ReIndexEvent || it is IndexRemovalEvent || it is IndexingRequestedEvent || it is ProjectRefreshEvent }

    private fun ComposeUiTest.awaitEvent(condition: () -> Boolean) = waitUntil(timeoutMillis = 15_000) { condition() }

    private fun ComposeUiTest.show(
        project: Project?,
        status: String? = null,
        percentage: Int? = null,
        indexedPaths: Set<String> = emptySet(),
        expanded: Boolean = true,
    ): Calls {
        val calls = Calls()
        var isExpanded by mutableStateOf(expanded)
        var shownProject by mutableStateOf(project)
        calls.setProject = { shownProject = it }
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                colors.error = MaterialTheme.colorScheme.error
                colors.onSurface = MaterialTheme.colorScheme.onSurface
                colors.tertiary = AppColors.tertiaryIconColor()
                Box(Modifier.fillMaxSize()) {
                    communityProjectSidePanel(
                        project = shownProject,
                        ragIndexingStatus = status,
                        ragIndexingPercentage = percentage,
                        indexedPaths = indexedPaths,
                        isExpanded = isExpanded,
                        onExpandedChange = {
                            calls.expanded += it
                            isExpanded = it
                        },
                        onAddToChat = { calls.chatAdds += it },
                        modifier = Modifier.testTag("panel"),
                    )
                }
            }
        }
        waitForIdle()
        return calls
    }

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.hasDescription(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.panelWidth() = onNodeWithTag("panel").fetchSemanticsNode().size.width

    private fun ComposeUiTest.openMenu() {
        onNodeWithContentDescription(text("panel.context.menu")).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.chooseMenuItem(key: String) {
        openMenu()
        onNodeWithText(text(key)).performClick()
        waitForIdle()
    }

    // A hovered row opens a tooltip that covers the rows below it, so the pointer leaves before the next click.
    private fun ComposeUiTest.movePointerAway() {
        onAllNodes(isRoot())[0].performMouseInput { moveTo(Offset(1f, 1f)) }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    // Files also react to a double click, so their single click only lands after its timeout.
    private fun ComposeUiTest.clickFirst(text: String) {
        movePointerAway()
        onAllNodesWithText(text).onFirst().performMouseInput { click() }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    private fun ComposeUiTest.rightClickFirst(text: String) {
        movePointerAway()
        onAllNodesWithText(text).onFirst().performMouseInput { rightClick() }
        waitForIdle()
    }

    private fun fileSource(name: String, content: String = "hello\nworld"): LocalFilesKnowledgeSourceConfig {
        val file = File(tmp.toFile(), name).apply { writeText(content) }
        return LocalFilesKnowledgeSourceConfig(resourceIdentifier = file.absolutePath)
    }

    private fun ComposeUiTest.isViewerShowing() = hasDescription(text("file.viewer.close"))

    private fun ComposeUiTest.isPromptShowing() = exists(text("file.viewer.select.prompt"))

    // The icon is 14dp of one tint over the card, so the most common color that differs from the card is its tint.
    private fun ComposeUiTest.tintOf(description: String): Color {
        val pixels = onNodeWithContentDescription(description).captureToImage().toPixelMap()
        val background = pixels[0, 0]
        val tinted = (0 until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y] } }
            .filter { it.alpha > STATUS_ICON_SOLID_ALPHA && !isClose(it, background, BACKGROUND_TOLERANCE) }
        assertTrue(tinted.isNotEmpty(), "status icon has no tinted pixels")
        return tinted.groupBy { Triple((it.red * 100).toInt(), (it.green * 100).toInt(), (it.blue * 100).toInt()) }
            .maxByOrNull { it.value.size }!!.value.first()
    }

    private fun ComposeUiTest.cardBackground(description: String) = onNodeWithContentDescription(description).captureToImage().toPixelMap()[0, 0]

    private fun isClose(a: Color, b: Color, tolerance: Float = COLOR_TOLERANCE) = abs(a.red - b.red) < tolerance &&
        abs(a.green - b.green) < tolerance &&
        abs(a.blue - b.blue) < tolerance

    private fun ComposeUiTest.hoverStatusSpinner() {
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    // ── layout ───────────────────────────────────────────────────────────────

    @Test
    fun `expanded panel shows the title, the menu and the collapse buttons`() = runComposeUiTest {
        show(createProject())

        assertTrue(exists(text("panel.tab.rag.sources")))
        assertTrue(hasDescription(text("panel.context.menu")))
        assertTrue(hasDescription(text("panel.collapse")))
        assertEquals(DEFAULT_WIDTH, panelWidth())
    }

    @Test
    fun `collapsed panel only shows the tab icon bar`() = runComposeUiTest {
        show(createProject(), expanded = false)

        assertFalse(exists(text("panel.tab.rag.sources")))
        assertFalse(hasDescription(text("panel.context.menu")))
        assertFalse(hasDescription(text("panel.collapse")))
        assertTrue(hasDescription(text("panel.tab.rag.sources")))
        assertEquals(COLLAPSED_WIDTH, panelWidth())
    }

    @Test
    fun `the expanded width comes from the saved preference`() = runComposeUiTest {
        PanelLayoutPreferences.setProjectSidePanelWidth(320)
        show(createProject())

        assertEquals(320, panelWidth())
    }

    @Test
    fun `the collapse button collapses the panel`() = runComposeUiTest {
        val calls = show(createProject())

        onNodeWithContentDescription(text("panel.collapse")).performClick()
        waitForIdle()

        assertEquals(listOf(false), calls.expanded)
        assertEquals(COLLAPSED_WIDTH, panelWidth())
        assertFalse(hasDescription(text("panel.collapse")))
    }

    @Test
    fun `clicking the tab icon of a collapsed panel expands it`() = runComposeUiTest {
        val calls = show(createProject(), expanded = false)

        onNodeWithContentDescription(text("panel.tab.rag.sources")).performClick()
        waitForIdle()

        assertEquals(listOf(true), calls.expanded)
        assertEquals(DEFAULT_WIDTH, panelWidth())
        assertTrue(hasDescription(text("panel.collapse")))
    }

    @Test
    fun `the tab icon of the selected tab is highlighted`() = runComposeUiTest {
        show(createProject())

        // the rail starts 56 dp from the right edge; the tab box sits 8 dp inside it, so x = 2 dp is bare rail
        val rail = onNodeWithTag("panel").captureToImage().toPixelMap()
        val bareRail = rail[rail.width - COLLAPSED_WIDTH + 2, 30]
        val tab = cardBackground(text("panel.tab.rag.sources"))
        assertFalse(isClose(tab, bareRail, 0.01f), "the selected tab $tab looks like the bare rail $bareRail")
    }

    @Test
    fun `clicking the tab icon of an expanded panel keeps it open`() = runComposeUiTest {
        val calls = show(createProject())

        onNodeWithContentDescription(text("panel.tab.rag.sources")).performClick()
        waitForIdle()

        assertEquals(emptyList<Boolean>(), calls.expanded)
        assertEquals(DEFAULT_WIDTH, panelWidth())
    }

    // ── indexing status ──────────────────────────────────────────────────────

    @Test
    fun `status icon names the state of a project that has sources`() {
        val project = createProject(listOf(fileSource("a.txt")))
        val expected = mapOf(
            "completed" to text("rag.status.ready"),
            "failed" to text("rag.status.failed"),
            null to text("rag.status.not.indexed"),
            "idle" to text("rag.status.not.indexed"),
        )

        expected.forEach { (status, description) ->
            runComposeUiTest {
                show(project, status = status)
                assertTrue(hasDescription(description), "status $status")
            }
        }
    }

    @Test
    fun `status icon is tinted by the state`() {
        val project = createProject(listOf(fileSource("a.txt")))

        runComposeUiTest {
            show(project, status = "completed")
            val tint = tintOf(text("rag.status.ready"))
            assertTrue(isClose(tint, colors.onSurface), "completed: $tint vs ${colors.onSurface}")
        }
        runComposeUiTest {
            show(project, status = "failed")
            val tint = tintOf(text("rag.status.failed"))
            assertTrue(isClose(tint, colors.error), "failed: $tint vs ${colors.error}")
        }
        runComposeUiTest {
            show(project, status = null)
            val tint = tintOf(text("rag.status.not.indexed"))
            val expected = colors.tertiary.compositeOver(cardBackground(text("rag.status.not.indexed")))
            assertTrue(isClose(tint, expected), "not indexed: $tint vs $expected")
        }
    }

    @Test
    fun `status icon is hidden without a project or without sources`() {
        runComposeUiTest {
            show(null, status = "completed")
            assertFalse(hasDescription(text("rag.status.ready")))
        }
        runComposeUiTest {
            show(createProject(), status = "completed")
            assertFalse(hasDescription(text("rag.status.ready")))
        }
    }

    @Test
    fun `an active indexing run shows a spinner instead of an icon`() {
        val project = createProject(listOf(fileSource("a.txt")))
        listOf("inprogress", "started", "queued").forEach { status ->
            runComposeUiTest {
                show(project, status = status, percentage = 10)
                assertEquals(
                    1,
                    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes().size,
                    "status $status",
                )
            }
        }
        listOf("completed", "failed", null).forEach { status ->
            runComposeUiTest {
                show(project, status = status)
                assertEquals(
                    0,
                    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes().size,
                    "status $status",
                )
            }
        }
    }

    @Test
    fun `the spinner tooltip tells the indexing progress`() {
        val project = createProject(listOf(fileSource("a.txt")))
        val expected = listOf(
            Triple("started", null, text("rag.status.started")),
            Triple("inprogress", 42, text("rag.status.inprogress", 42)),
            Triple("inprogress", null, text("rag.status.inprogress.unknown")),
            Triple("queued", 7, text("rag.status.queued")),
        )

        expected.forEach { (status, percentage, tooltip) ->
            runComposeUiTest {
                show(project, status = status, percentage = percentage)
                hoverStatusSpinner()
                assertTrue(exists(tooltip), "$status $percentage")
            }
        }
    }

    // ── "more" menu: re-index ────────────────────────────────────────────────

    @Test
    fun `the menu offers adding material and re-indexing`() = runComposeUiTest {
        show(createProject())

        openMenu()

        assertTrue(exists(text("panel.context.add.material")))
        assertTrue(exists(text("panel.context.reindex")))
    }

    @Test
    fun `re-index posts an event right away when nothing is being indexed`() {
        listOf(null, "completed", "failed", "queued").forEach { status ->
            events.clear()
            runComposeUiTest {
                val project = createProject(name = "P-$status")
                show(project, status = status)

                chooseMenuItem("panel.context.reindex")
                awaitEvent { eventsOf<ReIndexEvent>().isNotEmpty() }

                val event = eventsOf<ReIndexEvent>().single()
                assertEquals(project.id, event.containerId)
                assertEquals(IndexingContainerType.PROJECT, event.containerType)
                assertEquals("Manual re-index from side panel", event.reason)
                assertFalse(exists(text("panel.reindex.confirm.title")), "status $status")
            }
        }
    }

    @Test
    fun `re-index asks for confirmation while indexing is running`() {
        listOf("started", "inprogress").forEach { status ->
            events.clear()
            runComposeUiTest {
                show(createProject(name = "Busy-$status"), status = status, percentage = 5)

                chooseMenuItem("panel.context.reindex")

                assertTrue(exists(text("panel.reindex.confirm.title")), "status $status")
                assertTrue(exists(text("panel.reindex.confirm.message", "Busy-$status")))
                Thread.sleep(300)
                assertEquals(emptyList<ReIndexEvent>(), eventsOf<ReIndexEvent>())
            }
        }
    }

    @Test
    fun `cancelling the re-index confirmation changes nothing`() = runComposeUiTest {
        show(createProject(), status = "inprogress", percentage = 5)
        chooseMenuItem("panel.context.reindex")

        onNodeWithText(text("panel.reindex.confirm.cancel")).performClick()
        waitForIdle()

        assertFalse(exists(text("panel.reindex.confirm.title")))
        Thread.sleep(300)
        assertEquals(emptyList<ReIndexEvent>(), eventsOf<ReIndexEvent>())
    }

    @Test
    fun `confirming the re-index posts the event and closes the dialog`() = runComposeUiTest {
        val project = createProject()
        show(project, status = "started")
        chooseMenuItem("panel.context.reindex")

        onNodeWithText(text("panel.reindex.confirm.button")).performClick()
        awaitEvent { eventsOf<ReIndexEvent>().isNotEmpty() }
        waitForIdle()

        val event = eventsOf<ReIndexEvent>().single()
        assertEquals(project.id, event.containerId)
        assertEquals(IndexingContainerType.PROJECT, event.containerType)
        assertEquals("Manual re-index confirmed by user from side panel", event.reason)
        assertFalse(exists(text("panel.reindex.confirm.title")))
    }

    @Test
    fun `without a project the menu items do nothing`() = runComposeUiTest {
        show(null, status = "inprogress", percentage = 5)

        chooseMenuItem("panel.context.reindex")
        chooseMenuItem("panel.context.add.material")

        Thread.sleep(300)
        assertEquals(emptyList<Event>(), panelEvents())
        assertFalse(exists(text("panel.reindex.confirm.title")))
        assertFalse(exists(text("projects.sources.add.dialog.title")))
    }

    @Test
    fun `an add request made without a project is forgotten when a project arrives`() = runComposeUiTest {
        val calls = show(null)
        chooseMenuItem("panel.context.add.material")

        calls.setProject(createProject())
        waitForIdle()

        assertFalse(exists(text("projects.sources.add.dialog.title")))
    }

    // ── add reference material ───────────────────────────────────────────────

    @Test
    fun `the menu opens the add material dialog and cancel closes it`() = runComposeUiTest {
        show(createProject())

        chooseMenuItem("panel.context.add.material")
        assertTrue(exists(text("projects.sources.add.dialog.title")))

        onNodeWithText(text("project.new.dialog.button.cancel")).performClick()
        waitForIdle()

        assertFalse(exists(text("projects.sources.add.dialog.title")))
        Thread.sleep(300)
        assertEquals(emptyList<Event>(), panelEvents())
    }

    @Test
    fun `the empty state add button opens the add material dialog`() = runComposeUiTest {
        show(createProject())

        onNodeWithText(text("rag.empty.button.add")).performClick()
        waitForIdle()

        assertTrue(exists(text("projects.sources.add.dialog.title")))
    }

    private fun ComposeUiTest.addUrlThroughDialog(url: String) {
        onNode(hasText(text("projects.sources.add.button")).and(hasClickAction())).performClick()
        waitForIdle()
        onNodeWithText(text("knowledge.source.type.url")).performClick()
        waitForIdle()
        onNode(hasSetTextAction().and(hasText(text("knowledgesource.dialog.url.label")))).performTextInput(url)
        onNodeWithText(text("knowledgesource.dialog.url.button.add")).performClick()
        waitUntil(timeoutMillis = 15_000) { !exists(text("knowledgesource.dialog.url.title")) }
        waitForIdle()
        onNodeWithText(text("projects.sources.add.dialog.button.add")).performClick()
        awaitEvent { eventsOf<ProjectRefreshEvent>().isNotEmpty() && eventsOf<IndexingRequestedEvent>().isNotEmpty() }
        waitForIdle()
    }

    private inline fun withServer(block: (url: String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        server.createContext("/doc") { exchange ->
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
        try {
            block("http://localhost:${server.address.port}/doc")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `adding a url stores it, requests indexing and refreshes the project`() = runComposeUiTest {
        withServer { url ->
            val project = createProject()
            show(project)
            chooseMenuItem("panel.context.add.material")

            addUrlThroughDialog(url)

            assertEquals(listOf(url), storedSources(project).map { it.resourceIdentifier })
            val requested = eventsOf<IndexingRequestedEvent>().single()
            assertEquals(project.id, requested.containerId)
            assertEquals(IndexingContainerType.PROJECT, requested.containerType)
            assertEquals(listOf(url), requested.knowledgeSources!!.map { it.resourceIdentifier })
            assertTrue(requested.shouldWatchForChanges)
            val refresh = eventsOf<ProjectRefreshEvent>().single()
            assertEquals(project.id, refresh.projectId)
            assertEquals("Knowledge sources added via dialog", refresh.reason)
            assertFalse(exists(text("projects.sources.add.dialog.title")))
        }
    }

    @Test
    fun `added sources are merged with the existing ones without duplicates`() = runComposeUiTest {
        withServer { url ->
            val existing = UrlKnowledgeSourceConfig(resourceIdentifier = "https://example.com/existing")
            val project = createProject(listOf(existing, UrlKnowledgeSourceConfig(resourceIdentifier = url)))
            show(project)
            chooseMenuItem("panel.context.add.material")

            addUrlThroughDialog(url)

            assertEquals(
                listOf("https://example.com/existing", url).sorted(),
                storedSources(project).map { it.resourceIdentifier },
            )
            assertEquals(listOf(url), eventsOf<IndexingRequestedEvent>().single().knowledgeSources!!.map { it.resourceIdentifier })
        }
    }

    // ── tree and viewer ──────────────────────────────────────────────────────

    @Test
    fun `without sources the empty state is shown and the button depends on the project`() {
        runComposeUiTest {
            show(createProject())
            assertTrue(exists(text("rag.empty.title")))
            assertTrue(exists(text("rag.empty.description")))
            onNodeWithText(text("rag.empty.button.add")).assertIsEnabled()
        }
        runComposeUiTest {
            show(null)
            assertTrue(exists(text("rag.empty.title")))
            onNodeWithText(text("rag.empty.button.add")).assertIsNotEnabled()
        }
    }

    @Test
    fun `with sources the tree is shown instead of the empty state`() = runComposeUiTest {
        show(createProject(listOf(fileSource("notes.txt"))))

        assertTrue(exists("notes.txt"))
        assertFalse(exists(text("rag.empty.title")))
        assertTrue(isPromptShowing())
        assertFalse(isViewerShowing())
    }

    @Test
    fun `the indexed paths reach the tree`() {
        val source = fileSource("notes.txt")
        fun ComposeUiTest.iconPixels(): List<Color> {
            val pixels = onAllNodesWithText("notes.txt").onFirst().captureToImage().toPixelMap()
            return (pixels.width - ICON_AREA_WIDTH_PX until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y] } }
        }
        var indexed = emptyList<Color>()
        var notIndexed = emptyList<Color>()
        runComposeUiTest {
            show(createProject(listOf(source)), indexedPaths = setOf(IndexStateManager.normalizePathKey(source.resourceIdentifier)))
            indexed = iconPixels()
        }
        runComposeUiTest {
            show(createProject(listOf(source)))
            notIndexed = iconPixels()
        }

        assertNotEquals(indexed, notIndexed)
    }

    @Test
    fun `clicking a file previews it and clicking it again closes the preview`() = runComposeUiTest {
        show(createProject(listOf(fileSource("notes.txt"))))

        clickFirst("notes.txt")
        assertTrue(isViewerShowing())
        assertFalse(isPromptShowing())
        waitUntil(timeoutMillis = 15_000) { exists(text("file.viewer.lines", 2)) }

        clickFirst("notes.txt")
        assertFalse(isViewerShowing())
        assertTrue(isPromptShowing())
    }

    @Test
    fun `the close button of the viewer returns to the prompt`() = runComposeUiTest {
        show(createProject(listOf(fileSource("notes.txt"))))
        clickFirst("notes.txt")

        onNodeWithContentDescription(text("file.viewer.close")).performClick()
        waitForIdle()

        assertFalse(isViewerShowing())
        assertTrue(isPromptShowing())
    }

    @Test
    fun `selecting another file switches the preview`() = runComposeUiTest {
        show(createProject(listOf(fileSource("a.txt", "one"), fileSource("b.txt", "one\ntwo\nthree"))))

        clickFirst("a.txt")
        waitUntil(timeoutMillis = 15_000) { exists(text("file.viewer.lines", 1)) }
        clickFirst("b.txt")

        waitUntil(timeoutMillis = 15_000) { exists(text("file.viewer.lines", 3)) }
        assertFalse(exists(text("file.viewer.lines", 1)))
    }

    @Test
    fun `selecting a folder leaves the prompt in place`() = runComposeUiTest {
        val docs = File(tmp.toFile(), "docs").apply { mkdirs() }
        File(docs, "x.txt").writeText("x")
        show(createProject(listOf(LocalFoldersKnowledgeSourceConfig(resourceIdentifier = docs.absolutePath))))

        clickFirst("docs")

        assertTrue(exists("x.txt"))
        assertFalse(isViewerShowing())
        assertTrue(isPromptShowing())
    }

    @Test
    fun `selecting a folder after a file closes the preview`() = runComposeUiTest {
        val docs = File(tmp.toFile(), "docs").apply { mkdirs() }
        val notes = fileSource("notes.txt")
        show(createProject(listOf(LocalFoldersKnowledgeSourceConfig(resourceIdentifier = docs.absolutePath), notes)))

        clickFirst("notes.txt")
        assertTrue(isViewerShowing())
        clickFirst("docs")

        assertFalse(isViewerShowing())
        assertTrue(isPromptShowing())
    }

    @Test
    fun `adding files to chat passes their paths on`() = runComposeUiTest {
        val source = fileSource("notes.txt")
        val calls = show(createProject(listOf(source)))

        onNodeWithContentDescription(text("rag.tree.chat.select")).performClick()
        waitForIdle()
        onNodeWithText(text("rag.tree.chat.add")).performClick()
        waitForIdle()

        assertEquals(listOf(listOf(source.resourceIdentifier)), calls.chatAdds)
    }

    // ── removing a source ────────────────────────────────────────────────────

    @Test
    fun `removing a source updates the project and tells the indexer`() = runComposeUiTest {
        val keep = fileSource("keep.txt")
        val drop = fileSource("drop.txt")
        val project = createProject(listOf(keep, drop))
        show(project)

        rightClickFirst("drop.txt")
        onNodeWithText(text("rag.tree.remove")).performClick()
        awaitEvent { eventsOf<ProjectRefreshEvent>().isNotEmpty() && eventsOf<IndexRemovalEvent>().isNotEmpty() }

        assertEquals(listOf(keep.resourceIdentifier), storedSources(project).map { it.resourceIdentifier })
        val removal = eventsOf<IndexRemovalEvent>().single()
        assertEquals(project.id, removal.containerId)
        assertEquals(IndexingContainerType.PROJECT, removal.containerType)
        assertEquals(drop.resourceIdentifier, removal.knowledgeSource.resourceIdentifier)
        assertEquals("Removed by user from side panel", removal.reason)
        val refresh = eventsOf<ProjectRefreshEvent>().single()
        assertEquals(project.id, refresh.projectId)
        assertEquals("Knowledge source removed", refresh.reason)
    }

    @Test
    fun `removing the previewed file closes the preview`() = runComposeUiTest {
        val project = createProject(listOf(fileSource("keep.txt"), fileSource("drop.txt")))
        show(project)
        clickFirst("drop.txt")
        assertTrue(isViewerShowing())

        rightClickFirst("drop.txt")
        onNodeWithText(text("rag.tree.remove")).performClick()
        waitForIdle()

        assertFalse(isViewerShowing())
        assertTrue(isPromptShowing())
    }

    @Test
    fun `removing another file keeps the preview`() = runComposeUiTest {
        val project = createProject(listOf(fileSource("keep.txt"), fileSource("drop.txt")))
        show(project)
        clickFirst("keep.txt")
        assertTrue(isViewerShowing())

        rightClickFirst("drop.txt")
        onNodeWithText(text("rag.tree.remove")).performClick()
        waitForIdle()

        assertTrue(isViewerShowing())
        assertFalse(isPromptShowing())
    }

    // ── file links from chat messages ────────────────────────────────────────

    @Test
    fun `a file preview request opens the file in the viewer`() = runComposeUiTest {
        val source = fileSource("linked.txt")
        show(createProject(listOf(fileSource("other.txt"))))

        EventBus.post(FilePreviewRequestEvent(filePath = source.resourceIdentifier))

        waitUntil(timeoutMillis = 15_000) { isViewerShowing() }
        assertFalse(isPromptShowing())
        assertTrue(exists("linked.txt"))
    }

    @Test
    fun `a preview request for a missing file or a folder is ignored`() = runComposeUiTest {
        show(createProject(listOf(fileSource("other.txt"))))

        EventBus.emit(FilePreviewRequestEvent(filePath = File(tmp.toFile(), "gone.txt").absolutePath))
        EventBus.emit(FilePreviewRequestEvent(filePath = tmp.toFile().absolutePath))
        awaitEvent { eventsOf<FilePreviewRequestEvent>().size == 2 }
        mainClock.advanceTimeByFrame()
        waitForIdle()

        assertFalse(isViewerShowing())
        assertTrue(isPromptShowing())
    }

    // ── resizing ─────────────────────────────────────────────────────────────

    private fun ComposeUiTest.dragPanelEdge(vararg moves: Float) {
        onNodeWithTag("panel").performTouchInput {
            down(Offset(2f, 300f))
            moves.forEach { moveBy(Offset(it, 0f)) }
            up()
        }
        waitForIdle()
    }

    @Test
    fun `dragging the edge to the left widens the panel and saves the width`() = runComposeUiTest {
        show(createProject())

        dragPanelEdge(-40f, -30f)

        val width = panelWidth()
        assertTrue(width > DEFAULT_WIDTH && width < 600, "width $width")
        assertEquals(width, PanelLayoutPreferences.getProjectSidePanelWidth())
    }

    @Test
    fun `dragging the edge to the right narrows the panel`() = runComposeUiTest {
        show(createProject())

        dragPanelEdge(40f, 30f)

        val width = panelWidth()
        assertTrue(width < DEFAULT_WIDTH && width > 250, "width $width")
        assertEquals(width, PanelLayoutPreferences.getProjectSidePanelWidth())
    }

    @Test
    fun `the panel width stays between 250 and 600`() {
        runComposeUiTest {
            show(createProject())
            dragPanelEdge(-400f, -400f)
            assertEquals(600, panelWidth())
            assertEquals(600, PanelLayoutPreferences.getProjectSidePanelWidth())
        }
        runComposeUiTest {
            show(createProject())
            dragPanelEdge(900f, 900f)
            assertEquals(250, panelWidth())
            assertEquals(250, PanelLayoutPreferences.getProjectSidePanelWidth())
        }
    }

    // The handle between the tree and the viewer sits where the tree ends: below the header, at (1 - ratio) of the rest.
    private fun ComposeUiTest.dragViewerHandle(vararg moves: Float) {
        val total = (WINDOW_HEIGHT - CONTENT_TOP).toFloat()
        val ratio = PanelLayoutPreferences.getFileViewerHeightRatio()
        val handleY = CONTENT_TOP + (1f - ratio) * (total - HANDLE_HEIGHT) + HANDLE_HEIGHT / 2f
        onNodeWithTag("panel").performTouchInput {
            down(Offset(200f, handleY))
            moves.forEach { moveBy(Offset(0f, it)) }
            up()
        }
        waitForIdle()
    }

    @Test
    fun `dragging the viewer handle up enlarges the viewer and saves the ratio`() = runComposeUiTest {
        show(createProject())
        val before = onNodeWithText(text("file.viewer.select.prompt")).fetchSemanticsNode().boundsInRoot.top

        dragViewerHandle(-40f, -60f)

        val after = onNodeWithText(text("file.viewer.select.prompt")).fetchSemanticsNode().boundsInRoot.top
        assertTrue(after < before, "prompt moved from $before to $after")
        val saved = (PanelLayoutPreferences.getFileViewerHeightRatio() * 100).toInt()
        assertTrue(saved > DEFAULT_VIEWER_RATIO_PERCENT && saved < 80, "saved $saved")
    }

    @Test
    fun `the viewer ratio stays between 20 and 80 percent`() {
        runComposeUiTest {
            show(createProject())
            dragViewerHandle(-1000f, -1000f)
            assertEquals(80, (PanelLayoutPreferences.getFileViewerHeightRatio() * 100).toInt())
        }
        runComposeUiTest {
            show(createProject())
            dragViewerHandle(1000f, 1000f)
            assertEquals(20, (PanelLayoutPreferences.getFileViewerHeightRatio() * 100).toInt())
        }
    }

    @Test
    fun `the viewer ratio comes from the saved preference`() {
        fun promptTop(ratio: Float): Float {
            PanelLayoutPreferences.setFileViewerHeightRatio(ratio)
            var top = 0f
            runComposeUiTest {
                show(createProject())
                top = onNodeWithText(text("file.viewer.select.prompt")).fetchSemanticsNode().boundsInRoot.top
            }
            return top
        }

        val tall = promptTop(0.8f)
        val short = promptTop(0.2f)

        assertTrue(tall < short, "ratio 0.8 puts the prompt at $tall, ratio 0.2 at $short")
    }
}
