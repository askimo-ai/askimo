/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.discover

import androidx.compose.foundation.clickable
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.config.FeatureFlags
import io.askimo.core.db.DatabaseManager
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.PlanExecutionStatus
import io.askimo.core.plan.repository.PlanDefRepository
import io.askimo.core.telemetry.TelemetryCollector
import io.askimo.core.util.AskimoHome
import io.askimo.ui.common.hasInkOf
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.theme.createCustomTypography
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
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
        cloneRepositoryDialog: (@Composable (String?, (File) -> Unit, () -> Unit) -> Unit)? = null,
        onOpenAgentConversation: (String, String) -> Unit = { _, _ -> },
        onOpenPlanRun: (String, String) -> Unit = { _, _ -> },
        colorScheme: ColorScheme = lightColorScheme(),
        showTokenUsageCard: Boolean = false,
        tokenUsageContent: (@Composable () -> Unit)? = null,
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
                    showTokenUsageCard = showTokenUsageCard,
                    onToggleTokenUsageCard = {},
                    onOpenSystemDiagnostics = {},
                    telemetry = TelemetryCollector(db.getLlmUsageRepository()),
                    onNewAgentTask = onNewAgentTask,
                    cloneRepositoryDialog = cloneRepositoryDialog,
                    onOpenAgentConversation = onOpenAgentConversation,
                    onOpenPlanRun = { plan, execution -> onOpenPlanRun(plan.id, execution.id) },
                    tokenUsageContent = tokenUsageContent,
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
    fun `recent chat, agent and plan titles all render at body size`() {
        seedAgentConversation("conv1", "project")
        seedPlanRun()
        val bodySize = createCustomTypography(FontSettings()).bodyMedium.fontSize

        runDiscoverTest {
            val model = viewModel()
            showDiscover(model)
            val titles = mapOf(
                "chat:c1" to chat.title,
                "agent:conv1" to "Agent conv1",
                "plan:e1" to model.planRuns.single().plan.name,
            )
            titles.forEach { (key, title) ->
                val row = hasTestTag("discover.recent.$key")
                val node = onNode(hasText(title) and hasAnyAncestor(row), useUnmergedTree = true).performScrollTo()
                val layouts = mutableListOf<TextLayoutResult>()
                node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                assertEquals(bodySize, layouts.single().layoutInput.style.fontSize, key)
            }
        }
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
    fun `recent rows and action cards draw each type's icon in the type's color`() {
        seedAgentConversation("conv1", "project")
        seedPlanRun()
        val rowIcons = mapOf(
            "chat:c1" to AppColors.ContentType.CHAT,
            "agent:conv1" to AppColors.ContentType.AGENT,
            "plan:e1" to AppColors.ContentType.PLAN,
        )
        val actionIcons = mapOf(
            DiscoverKind.CHAT to AppColors.ContentType.CHAT,
            DiscoverKind.AGENT to AppColors.ContentType.AGENT,
            DiscoverKind.PLAN to AppColors.ContentType.PLAN,
        )

        listOf(false, true).forEach { isDark ->
            val theme = if (isDark) "dark" else "light"
            runDiscoverTest {
                showDiscover(viewModel(), colorScheme = if (isDark) darkColorScheme() else lightColorScheme())

                rowIcons.forEach { (key, type) ->
                    val icon = onNodeWithTag(recentRowIconTag(key), useUnmergedTree = true).performScrollTo().captureToImage().toPixelMap()
                    assertTrue(icon.hasInkOf(type.hue.colors(isDark).fill), "$key row icon in $theme theme")
                }
                actionIcons.forEach { (kind, type) ->
                    val tag = discoverActionTag(kind) + ACTION_ICON_TAG_SUFFIX
                    val icon = onNodeWithTag(tag, useUnmergedTree = true).performScrollTo().captureToImage().toPixelMap()
                    assertTrue(icon.hasInkOf(type.hue.colors(isDark).onSoftContainer), "$kind action icon in $theme theme")
                }
            }
        }
    }

    @Test
    fun `chat, agent and plan cards say what each is for, with their buttons lined up at the bottom`() {
        val descriptions = mapOf(
            DiscoverKind.CHAT to "Ask anything; add projects and your own documents for context.",
            DiscoverKind.AGENT to "Run AI agents backed by",
            DiscoverKind.PLAN to "Automate multi-step AI workflows",
        )

        runDiscoverTest {
            showDiscover(viewModel())

            descriptions.forEach { (kind, description) ->
                onNodeWithTag(discoverActionCardTag(kind)).assert(hasAnyDescendant(hasText(description, substring = true)))
                onNodeWithTag(discoverActionCardTag(kind)).assert(hasAnyDescendant(hasTestTag(discoverActionTag(kind))))
            }
            // The agent description wraps to more lines than the chat one.
            val buttonTops = DiscoverKind.entries.map { onNodeWithTag(discoverActionTag(it)).getUnclippedBoundsInRoot().top }
            assertEquals(1, buttonTops.distinct().size, "button tops: $buttonTops")
        }
    }

    @Test
    fun `Explore offers only the chat add-ons, since agents and plans have their own cards`() {
        runDiscoverTest {
            showDiscover(viewModel())

            onAllNodesWithTag("discover.explore.RESOURCE_COLLECTIONS").assertCountEquals(1)
            onAllNodesWithTag("discover.explore.AGENTS").assertCountEquals(0)
            onAllNodesWithTag("discover.explore.PLANS").assertCountEquals(0)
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
    fun `the agent menu offers cloning a repository, and the cloned folder starts a new agent task`() {
        val started = mutableListOf<String?>()
        val cloned = tempDir.resolve("cloned").toFile()
        var dialogStartPath: String? = "unset"

        runDiscoverTest {
            showDiscover(
                viewModel(),
                onNewAgentTask = { started += it },
                cloneRepositoryDialog = { startPath, onCloned, onDismiss ->
                    dialogStartPath = startPath
                    Text("Clone dialog", modifier = Modifier.testTag("fakeCloneDialog"))
                    Text("Finish", modifier = Modifier.testTag("fakeCloneFinish").clickable { onCloned(cloned) })
                    Text("Cancel", modifier = Modifier.testTag("fakeCloneCancel").clickable { onDismiss() })
                },
            )
            onAllNodesWithTag("fakeCloneDialog").assertCountEquals(0)

            onNodeWithTag(discoverActionTag(DiscoverKind.AGENT) + ACTION_MENU_TAG_SUFFIX).performClick()
            onAllNodesWithText("Open Folder…").assertCountEquals(1)
            onNodeWithTag(CLONE_REPOSITORY_ITEM_TAG).performClick()
            onAllNodesWithTag("fakeCloneDialog").assertCountEquals(1)
            onNodeWithTag("fakeCloneCancel").performClick()
            onAllNodesWithTag("fakeCloneDialog").assertCountEquals(0)
            assertTrue(started.isEmpty())

            onNodeWithTag(discoverActionTag(DiscoverKind.AGENT) + ACTION_MENU_TAG_SUFFIX).performClick()
            onNodeWithTag(CLONE_REPOSITORY_ITEM_TAG).performClick()
            onNodeWithTag("fakeCloneFinish").performClick()
            onAllNodesWithTag("fakeCloneDialog").assertCountEquals(0)
        }

        assertEquals(listOf<String?>(cloned.path), started)
        assertEquals(null, dialogStartPath)
    }

    @Test
    fun `the agent menu has no clone item when no dialog is supplied`() {
        runDiscoverTest {
            showDiscover(viewModel())

            onNodeWithTag(discoverActionTag(DiscoverKind.AGENT) + ACTION_MENU_TAG_SUFFIX).performClick()
            onAllNodesWithText("Open Folder…").assertCountEquals(1)
            onAllNodesWithTag(CLONE_REPOSITORY_ITEM_TAG).assertCountEquals(0)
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

            onAllNodesWithTag(discoverActionCardTag(DiscoverKind.AGENT)).assertCountEquals(0)
            onAllNodesWithTag(discoverActionTag(DiscoverKind.AGENT)).assertCountEquals(0)
            onAllNodesWithTag(recentFilterTag(RecentFilter.AGENT)).assertCountEquals(0)
            onAllNodesWithTag("discover.explore.MCP").assertCountEquals(0)
            onAllNodesWithTag("discover.explore.RESOURCE_COLLECTIONS").assertCountEquals(1)
        }
    }

    @Test
    fun `disabled agent and plan features hide their actions and activity filters`() {
        val configField = FeatureFlags::class.java.getDeclaredField("config").apply { isAccessible = true }
        val previous = configField.get(FeatureFlags) as io.askimo.core.config.FeatureFlagsConfig
        try {
            FeatureFlags.initialize(previous.copy(arePlansEnabled = false, areAgentsEnabled = false))
            seedAgentConversation("conv1", "project")
            seedPlanRun()
            runDiscoverTest {
                showDiscover(viewModel())
                onAllNodesWithTag(discoverActionTag(DiscoverKind.CHAT)).assertCountEquals(1)
                onAllNodesWithTag(discoverActionTag(DiscoverKind.AGENT)).assertCountEquals(0)
                onAllNodesWithTag(discoverActionTag(DiscoverKind.PLAN)).assertCountEquals(0)
                onAllNodesWithTag(recentFilterTag(RecentFilter.AGENT)).assertCountEquals(0)
                onAllNodesWithTag(recentFilterTag(RecentFilter.PLANS)).assertCountEquals(0)
                onAllNodesWithTag("discover.recent.agent:conv1").assertCountEquals(0)
                onAllNodesWithTag("discover.recent.plan:e1").assertCountEquals(0)
                onAllNodesWithTag("discover.recent.chat:c1").assertCountEquals(1)
            }
        } finally {
            FeatureFlags.initialize(previous)
        }
    }

    @Test
    fun `custom token content is shown only when enabled`() {
        runDiscoverTest {
            showDiscover(
                viewModel(),
                showTokenUsageCard = true,
                tokenUsageContent = { Text("Custom usage", modifier = Modifier.testTag("custom-usage")) },
            )
            onAllNodesWithTag("custom-usage").assertCountEquals(1)
            onAllNodesWithText(LocalizationManager.getString("discover.tokens.title")).assertCountEquals(0)
        }
        runDiscoverTest {
            showDiscover(
                viewModel(),
                showTokenUsageCard = false,
                tokenUsageContent = { Text("Custom usage", modifier = Modifier.testTag("custom-usage")) },
            )
            onAllNodesWithTag("custom-usage").assertCountEquals(0)
        }

        @Test
        fun `built in token usage is shown when enabled without custom content`() {
            runDiscoverTest {
                showDiscover(viewModel(), showTokenUsageCard = true)
                onAllNodesWithText(LocalizationManager.getString("discover.tokens.title")).assertCountEquals(1)
                onAllNodesWithText(LocalizationManager.getString(TokenUsagePeriod.PastMonth.emptyKey)).assertCountEquals(1)
            }
        }
    }
}
