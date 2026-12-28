/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.discover

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.db.DatabaseManager
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.PlanExecutionStatus
import io.askimo.core.plan.repository.PlanDefRepository
import io.askimo.core.telemetry.TelemetryCollector
import io.askimo.core.util.AskimoHome
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

@OptIn(ExperimentalTestApi::class)
class DiscoverViewTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var homeScope: AskimoHome.TestBaseScope
    private lateinit var db: DatabaseManager
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val savedFilters = mutableListOf<String>()
    private val now = Clock.System.now()

    private val chat = ChatSession(id = "c1", title = "Chat about tests", updatedAt = now.minus(2.hours))

    @BeforeEach
    fun setUp() {
        homeScope = AskimoHome.withTestBase(tempDir.resolve("home"))
        db = DatabaseManager.getInMemoryTestInstance(this)
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        db.close()
        homeScope.close()
    }

    private fun viewModel(mcpInstances: Int = 0) = DiscoverViewModel(
        scope = scope,
        chatSessionRepository = db.getChatSessionRepository(),
        projectRepository = db.getProjectRepository(),
        planDefRepository = PlanDefRepository(),
        agentRunHistoryRepository = db.getAgentRunHistoryRepository(),
        resourceCollectionRepository = db.getResourceCollectionRepository(),
        planExecutionRepository = db.getPlanExecutionRepository(),
        workspaceRepository = db.getWorkspaceRepository(),
        countMcpInstances = { mcpInstances },
        loadRecentFilter = { null },
        saveRecentFilter = { savedFilters += it },
        ioContext = Dispatchers.Unconfined,
    )

    /** Adds an agent turn one hour ago in a workspace folder named [folderName]; returns the folder path. */
    private fun seedAgentConversation(conversationId: String, folderName: String, folderExists: Boolean = true): String {
        val folder = tempDir.resolve(folderName).toFile().apply { mkdirs() }
        val workspace = db.getWorkspaceRepository().upsertByPath(folder)
        if (!folderExists) folder.deleteRecursively()
        db.getAgentRunHistoryRepository().save(
            AgentRunRecord(
                workspaceId = workspace.id,
                conversationId = conversationId,
                title = "Agent $conversationId",
                userInput = "",
                response = "",
                error = null,
                activityLog = emptyList(),
                createdAt = now.minus(1.hours),
            ),
        )
        return workspace.path
    }

    /** Adds a completed run of the built-in blog-post plan, timestamped now (the newest activity). */
    private fun seedPlanRun(): PlanExecution = db.getPlanExecutionRepository().create(
        PlanExecution(id = "e1", planId = "blog-post", planName = "Blog Post", status = PlanExecutionStatus.COMPLETED),
    )

    /**
     * Runs [block] in a Compose UI test. Composition and the view model's loads run on the UI thread,
     * so the AskimoHome test base (thread-local) is set there too.
     */
    private fun runDiscoverTest(block: ComposeUiTest.() -> Unit) = runComposeUiTest {
        val uiHomeScope = runOnUiThread { AskimoHome.withTestBase(tempDir.resolve("home")) }
        try {
            block()
        } finally {
            runOnUiThread { uiHomeScope.close() }
        }
    }

    private fun ComposeUiTest.showDiscover(
        viewModel: DiscoverViewModel,
        onResumeSession: (String) -> Unit = {},
        onNewAgentTask: ((String?) -> Unit)? = {},
        onOpenAgentConversation: (String, String) -> Unit = { _, _ -> },
        onOpenPlanRun: (String, String) -> Unit = { _, _ -> },
        colorScheme: ColorScheme = lightColorScheme(),
    ) {
        setContent {
            askimoTheme(colorScheme, FontSettings()) {
                discoverView(
                    userProfile = null,
                    recentSessions = listOf(chat),
                    viewModel = viewModel,
                    onNewChat = {},
                    onResumeSession = onResumeSession,
                    onNavigateToSessions = {},
                    onNavigateToProjects = {},
                    onNavigateToPlans = {},
                    onNavigateToSkills = {},
                    showTokenUsageCard = false,
                    onToggleTokenUsageCard = {},
                    onOpenSystemDiagnostics = {},
                    telemetry = TelemetryCollector(db.getLlmUsageRepository()),
                    onNewAgentTask = onNewAgentTask,
                    onOpenAgentConversation = onOpenAgentConversation,
                    onOpenPlanRun = { plan, execution -> onOpenPlanRun(plan.id, execution.id) },
                )
            }
        }
        waitUntil { viewModel.isLoaded }
    }

    private fun ComposeUiTest.clickRecent(key: String) = onNodeWithTag("discover.recent.$key", useUnmergedTree = true).performScrollTo().performClick()

    @Test
    fun `recent mixes every kind and opens each one, except agent rows whose folder is gone`() {
        val workspacePath = seedAgentConversation("conv1", "project")
        seedAgentConversation("gone", "deleted-project", folderExists = false)
        seedPlanRun()
        val opened = mutableListOf<String>()

        runDiscoverTest {
            showDiscover(
                viewModel(),
                onResumeSession = { opened += "chat:$it" },
                onOpenAgentConversation = { path, id -> opened += "agent:$path:$id" },
                onOpenPlanRun = { planId, executionId -> opened += "plan:$planId:$executionId" },
            )

            clickRecent("chat:c1")
            clickRecent("agent:conv1")
            clickRecent("agent:gone")
            clickRecent("plan:e1")
        }

        assertEquals(listOf("chat:c1", "agent:$workspacePath:conv1", "plan:blog-post:e1"), opened)
    }

    @Test
    fun `a filter tab narrows the recent list and is saved`() {
        seedAgentConversation("conv1", "project")
        seedPlanRun()

        runDiscoverTest {
            showDiscover(viewModel())

            onNodeWithTag(recentFilterTag(RecentFilter.PLANS)).performScrollTo().performClick()

            onAllNodesWithTag("discover.recent.plan:e1").assertCountEquals(1)
            onAllNodesWithTag("discover.recent.chat:c1").assertCountEquals(0)
            onAllNodesWithTag("discover.recent.agent:conv1").assertCountEquals(0)
        }

        assertEquals(listOf("PLANS"), savedFilters)
    }

    @Test
    fun `activity filters use their categorical colors in light and dark themes`() {
        val filters = listOf(
            RecentFilter.CHATS to AppColors.CategoricalHue.BLUE,
            RecentFilter.AGENT to AppColors.CategoricalHue.VIOLET,
            RecentFilter.PLANS to AppColors.CategoricalHue.AMBER,
        )

        listOf(false, true).forEach { isDark ->
            runDiscoverTest {
                showDiscover(viewModel(), colorScheme = if (isDark) darkColorScheme() else lightColorScheme())

                filters.forEach { (filter, hue) ->
                    val node = onNodeWithTag(recentFilterTag(filter)).performScrollTo()
                    val unselected = node.captureToImage().let { it.toPixelMap()[it.height / 5, it.height / 2] }
                    node.performClick()
                    val selected = node.captureToImage().let { it.toPixelMap()[it.height / 5, it.height / 2] }
                    val expected = hue.colors(isDark).fill
                    assertTrue(kotlin.math.abs(selected.red - expected.red) < 0.02f)
                    assertTrue(kotlin.math.abs(selected.green - expected.green) < 0.02f)
                    assertTrue(kotlin.math.abs(selected.blue - expected.blue) < 0.02f)
                    assertTrue(unselected != selected)
                }
            }
        }
    }

    @Test
    fun `actions stay in default order even when a plan is most recent`() {
        seedAgentConversation("conv1", "project")
        seedPlanRun()

        runDiscoverTest {
            showDiscover(viewModel())

            val chat = onNodeWithTag(discoverActionTag(DiscoverKind.CHAT)).getUnclippedBoundsInRoot()
            val agent = onNodeWithTag(discoverActionTag(DiscoverKind.AGENT)).getUnclippedBoundsInRoot()
            val plan = onNodeWithTag(discoverActionTag(DiscoverKind.PLAN)).getUnclippedBoundsInRoot()
            assertTrue(chat.right <= agent.left)
            assertTrue(agent.right <= plan.left)
        }
    }

    @Test
    fun `agent UI needs a handler and used features leave Explore`() {
        seedPlanRun()

        runDiscoverTest {
            showDiscover(viewModel(mcpInstances = 1), onNewAgentTask = null)

            val plan = onNodeWithTag(discoverActionTag(DiscoverKind.PLAN)).getUnclippedBoundsInRoot()
            val chat = onNodeWithTag(discoverActionTag(DiscoverKind.CHAT)).getUnclippedBoundsInRoot()
            assertTrue(chat.right <= plan.left)

            onAllNodesWithTag(discoverActionTag(DiscoverKind.AGENT)).assertCountEquals(0)
            onAllNodesWithTag(recentFilterTag(RecentFilter.AGENT)).assertCountEquals(0)
            onAllNodesWithTag("discover.explore.AGENTS").assertCountEquals(0)
            onAllNodesWithTag("discover.explore.PLANS").assertCountEquals(0)
            onAllNodesWithTag("discover.explore.MCP").assertCountEquals(0)
            onAllNodesWithTag("discover.explore.RESOURCE_COLLECTIONS").assertCountEquals(1)
        }
    }
}
