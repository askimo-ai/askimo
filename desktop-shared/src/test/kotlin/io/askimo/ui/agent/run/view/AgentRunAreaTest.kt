/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import io.askimo.core.agent.AgentApprovalAction
import io.askimo.core.agent.AgentApprovalEffect
import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.db.DatabaseManager
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.AgentAttachmentSet
import io.askimo.ui.agent.run.state.AgentRunViewModel
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Drives the real run area with a fake agent to pin down the input, pickers and approval behavior. */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentRunAreaTest {

    @Test
    fun `typing a slash lists the agent's entries and arrow keys with Enter insert the chosen one`() {
        withRunArea { viewModel, _ ->
            waitUntil(timeoutMillis = 5_000) { viewModel.slashEntries.size == 3 }

            input().performTextInput("/")
            waitUntilShown(string("agents.slash.title"))
            onNodeWithText("/plan").assertExists()
            onNodeWithText("/review").assertExists()

            input().performKeyInput { pressKey(Key.DirectionDown) }
            input().performKeyInput { pressKey(Key.Enter) }

            waitForIdle()
            assertEquals("/review ", viewModel.draftInput.text)
            waitUntilGone(string("agents.slash.title"))
        }
    }

    @Test
    fun `Escape hides the slash picker until the query changes`() {
        withRunArea { viewModel, _ ->
            waitUntil(timeoutMillis = 5_000) { viewModel.slashEntries.isNotEmpty() }
            input().performTextInput("/")
            waitUntilShown(string("agents.slash.title"))

            input().performKeyInput { pressKey(Key.Escape) }
            waitUntilGone(string("agents.slash.title"))
            assertEquals("/", viewModel.draftInput.text)

            input().performTextInput("r")
            waitUntilShown(string("agents.slash.title"))
        }
    }

    @Test
    fun `Run is disabled for a blank goal and sends and clears a typed one`() {
        withRunArea { viewModel, agent ->
            runButton().assertIsNotEnabled()

            input().performTextInput("hello")
            runButton().assertIsEnabled()
            runButton().performClick()

            assertTrue(agent.started.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("hello"), agent.inputs)
            waitUntil(timeoutMillis = 5_000) { viewModel.draftInput.text.isEmpty() }
        }
    }

    @Test
    fun `the draft stays editable but Enter cannot send while a run is active`() {
        val agent = FakeAgent(holdRun = true)
        withRunArea(agent = agent) { viewModel, _ ->
            input().performTextInput("first")
            runButton().performClick()
            assertTrue(agent.started.await(5, TimeUnit.SECONDS))

            try {
                input().assertIsEnabled()
                input().performTextInput("next")
                input().performKeyInput { pressKey(Key.Enter) }

                assertEquals("next", viewModel.draftInput.text)
                assertEquals(listOf("first"), agent.inputs)
            } finally {
                agent.releaseRun.countDown()
            }

            waitUntil(timeoutMillis = 5_000) { !viewModel.isRunning }
            assertEquals("next", viewModel.draftInput.text)
            assertEquals(listOf("first"), agent.inputs)
        }
    }

    @Test
    fun `Shift+Enter adds a line and Enter sends`() {
        withRunArea { viewModel, agent ->
            input().performTextInput("first")
            input().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            waitUntil(timeoutMillis = 5_000) { viewModel.draftInput.text == "first\n" }
            input().performTextInput("second")

            input().performKeyInput { pressKey(Key.Enter) }

            assertTrue(agent.started.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("first\nsecond"), agent.inputs)
        }
    }

    @Test
    fun `a mode the agent cannot run keeps the goal`() {
        val agent = FakeAgent(supportedModes = setOf(AgentMode.entries.last()))
        withRunArea(agent = agent) { viewModel, _ ->
            viewModel.selectMode(AgentMode.entries.first())
            input().performTextInput("keep me")

            runButton().performClick()
            waitForIdle()

            assertEquals("keep me", viewModel.draftInput.text)
            assertEquals(emptyList(), agent.inputs)
            assertTrue(viewModel.modeNotice != null)
        }
    }

    @Test
    fun `sending in an unconfirmed autopilot asks first and sends after confirming`() {
        withRunArea { viewModel, agent ->
            viewModel.selectMode(AgentMode.AUTOPILOT)
            input().performTextInput("go")

            runButton().performClick()
            waitUntilShown(string("agents.mode.autopilot.confirm.title"))
            assertEquals(emptyList(), agent.inputs)

            onNodeWithText(string("agents.mode.autopilot.confirm")).performClick()

            assertTrue(agent.started.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("go"), agent.inputs)
            assertTrue(viewModel.isAutopilotConfirmed)
        }
    }

    @Test
    fun `the approval card puts Deny first and resolves the clicked action`() {
        val agent = FakeAgent(askApproval = true)
        withRunArea(agent = agent) { _, _ ->
            input().performTextInput("edit it")
            runButton().performClick()
            waitUntilShown(string("chat.tool.approval.prompt", "edit"))

            val deny = onNodeWithText(string("chat.tool.approval.deny")).fetchSemanticsNode().boundsInRoot
            val session = onNodeWithText(string("chat.tool.approval.approve.session")).fetchSemanticsNode().boundsInRoot
            val allow = onNodeWithText(string("chat.tool.approval.approve")).fetchSemanticsNode().boundsInRoot
            assertTrue(deny.left < session.left && session.left < allow.left, "expected Deny, Allow for session, Allow")

            onNodeWithText(string("chat.tool.approval.deny")).performClick()

            assertTrue(agent.resolved.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("deny"), agent.decisions)
            waitUntilGone(string("chat.tool.approval.prompt", "edit"))
        }
    }

    @Test
    fun `a hash lists the open files and Enter pins the selected one`() {
        val root = AskimoHome.base().resolve("mentions").toFile().apply { mkdirs() }
        val file = File(root, "Main.kt").apply { writeText("fun main() {}") }
        val changes = CopyOnWriteArrayList<AgentAttachmentSet>()
        val context = AgentAttachmentContext(
            attachments = AgentAttachmentSet(root),
            openFilePaths = listOf(file.path),
            onAttachmentsChange = { changes += it },
        )
        withRunArea(attachmentContext = context, workDir = root.toPath()) { viewModel, _ ->
            input().performTextInput("see #")
            waitUntilShown(string("agents.mention.openFiles.title"))
            onNodeWithText("Main.kt").assertExists()

            input().performKeyInput { pressKey(Key.Enter) }

            waitUntil(timeoutMillis = 5_000) { changes.isNotEmpty() }
            assertEquals(listOf("Main.kt"), changes.last().items.map { it.relativePath })
            assertEquals("see", viewModel.draftInput.text)
            waitUntilGone(string("agents.mention.openFiles.title"))
        }
    }

    @Test
    fun `the skills pill opens the skill list and its footer opens settings`() = runComposeUiTest {
        var navigations = 0
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                skillsContextPill(
                    skills = listOf(skill("lint", "Runs the linter")),
                    agentSkills = listOf(
                        AgentSlashEntry(name = "review", source = AgentSlashSource.AGENT_PROJECT, isInvocable = true),
                        AgentSlashEntry(name = "plan", source = AgentSlashSource.AGENT_PERSONAL, isInvocable = true),
                        AgentSlashEntry(name = "test", source = AgentSlashSource.AGENT_PLUGIN, isInvocable = true),
                    ),
                    onNavigateToSkillsSettings = { navigations++ },
                    maxVisibleSkills = 0,
                )
            }
        }
        waitUntilShown(string("agents.agentic.skills.available", 1))
        onNodeWithText(string("agents.agentic.agent.skills.available", 3)).assertExists()
        onNodeWithText("+1").assertExists()

        onNodeWithText(string("agents.agentic.skills.available", 1)).performClick()
        waitUntilShown("Runs the linter")
        onNodeWithText("review").assertExists()
        onNodeWithText("plan").assertExists()
        onNodeWithText("test").assertExists()
        onNodeWithText(string("agents.view.manage")).performClick()

        assertEquals(1, navigations)
        waitUntilGone("Runs the linter")
    }

    @Test
    fun `the skills dropdown lists agent-owned entries when there are no Askimo skills`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                skillsContextPill(
                    skills = emptyList(),
                    agentSkills = listOf(
                        AgentSlashEntry(name = "workspace-review", source = AgentSlashSource.AGENT_PROJECT, isInvocable = true),
                        AgentSlashEntry(name = "native-helper", source = AgentSlashSource.AGENT_BUILTIN, isInvocable = false),
                    ),
                    onNavigateToSkillsSettings = {},
                )
            }
        }

        waitUntilShown(string("agents.agentic.agent.skills.available", 2))
        onNodeWithText(string("agents.agentic.agent.skills.available", 2)).performClick()
        waitUntilShown("workspace-review")
        onNodeWithText("native-helper").assertExists()
        onNodeWithText(string("agents.slash.source.project")).assertExists()
        onNodeWithText(string("agents.slash.source.builtin")).assertExists()
    }

    @Test
    fun `without skills the pill shows the hint with a Manage button`() = runComposeUiTest {
        var navigations = 0
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                skillsContextPill(skills = emptyList(), onNavigateToSkillsSettings = { navigations++ })
            }
        }
        waitUntilShown(string("agents.agentic.no.skills.hint"))

        onNodeWithText(string("agents.view.manage")).performClick()

        assertEquals(1, navigations)
    }

    private fun withRunArea(
        agent: FakeAgent = FakeAgent(),
        attachmentContext: AgentAttachmentContext? = null,
        workDir: Path = AskimoHome.base(),
        block: ComposeUiTest.(AgentRunViewModel, FakeAgent) -> Unit,
    ) {
        val database = DatabaseManager.getInMemoryTestInstance(this)
        val workspace = database.getWorkspaceRepository().upsertByPath(workDir.toFile(), "test")
        val viewModel = AgentRunViewModel(
            workspace = workspace,
            skills = emptyList(),
            historyRepo = database.getAgentRunHistoryRepository(),
            allAgents = listOf(agent),
        )
        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agenticRunArea(
                            skills = emptyList(),
                            workspace = workspace,
                            viewModel = viewModel,
                            attachmentContext = attachmentContext ?: AgentAttachmentContext(AgentAttachmentSet(workDir.toFile())),
                        )
                    }
                }
                waitUntil(timeoutMillis = 5_000) { viewModel.isSelectedAgentReady }
                block(viewModel, agent)
            }
        } finally {
            viewModel.close()
            database.close()
        }
    }

    private fun ComposeUiTest.input() = onNode(hasSetTextAction())

    private fun ComposeUiTest.runButton() = onNodeWithContentDescription(string("agents.agentic.run"))

    private fun ComposeUiTest.exists(text: String): Boolean = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.waitUntilShown(text: String) = waitUntil(timeoutMillis = 5_000) { exists(text) }

    private fun ComposeUiTest.waitUntilGone(text: String) = waitUntil(timeoutMillis = 5_000) { !exists(text) }

    private fun string(key: String, vararg args: Any): String = LocalizationManager.getString(key, *args)

    private fun skill(name: String, description: String) = SkillDefinition(
        relativePath = "$name.md",
        name = name,
        description = description,
        content = "",
        absolutePath = Path.of("$name.md"),
    )

    private class FakeAgent(
        override val supportedModes: Set<AgentMode> = AgentMode.entries.toSet(),
        private val askApproval: Boolean = false,
        private val holdRun: Boolean = false,
    ) : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Claude"
        override val installUrl = ""
        val inputs = CopyOnWriteArrayList<String>()
        val decisions = CopyOnWriteArrayList<String>()
        val started = CountDownLatch(1)
        val resolved = CountDownLatch(1)
        val releaseRun = CountDownLatch(1)

        override fun isBinaryAvailable() = true

        override fun isConfigured() = true

        override fun discoverSlashEntries(workDir: File, askimoSkills: List<SkillDefinition>): Result<List<AgentSlashEntry>> = Result.success(
            listOf(
                AgentSlashEntry(name = "review", source = AgentSlashSource.AGENT_PROJECT, isInvocable = true),
                AgentSlashEntry(name = "plan", source = AgentSlashSource.AGENT_PROJECT, isInvocable = true),
                AgentSlashEntry(name = "test", source = AgentSlashSource.AGENT_PERSONAL, isInvocable = true),
            ),
        )

        override fun run(
            systemPrompt: String,
            userInput: String,
            workDir: File?,
            resumeSessionId: String?,
            onToken: (String) -> Unit,
            onToolCall: (AgentToolCall) -> Unit,
            onStatus: (String) -> Unit,
            onThinking: (String) -> Unit,
            onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
            options: AgentRunOptions,
            onModeChanged: (AgentMode, String?) -> Unit,
        ): Result<String> {
            inputs += userInput
            started.countDown()
            if (holdRun) releaseRun.await(10, TimeUnit.SECONDS)
            if (askApproval) {
                onApprovalRequest?.invoke(
                    AgentApprovalRequest(
                        requestId = "edit-1",
                        agentName = name,
                        toolName = "edit",
                        detail = null,
                        actions = listOf(
                            AgentApprovalAction("allow", "chat.tool.approval.approve", AgentApprovalEffect.ALLOW),
                            AgentApprovalAction("session", "chat.tool.approval.approve.session", AgentApprovalEffect.ALLOW_SESSION),
                            AgentApprovalAction("deny", "chat.tool.approval.deny", AgentApprovalEffect.DENY),
                        ),
                        onResolve = {
                            decisions += it
                            resolved.countDown()
                        },
                    ),
                )
                resolved.await(10, TimeUnit.SECONDS)
            }
            return Result.success("done")
        }
    }
}
