/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.AgentAttachmentSet
import io.askimo.ui.agent.run.model.MAX_AGENT_ATTACHMENTS
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals

/** The paperclip popup (open files and workspace search) and the attachment chips of the agent input. */
@OptIn(ExperimentalTestApi::class)
class AgentAttachmentControlsTest {

    @TempDir
    lateinit var workDir: File

    private var focusRequests = 0
    private var activeToggles = 0

    @Test
    fun `the paperclip lists the open files and picking one attaches it and closes the popup`() {
        val main = write("src/Main.kt")
        val util = write("src/Util.kt")
        val context = contextState(openFiles = listOf(main, util), active = main)

        runComposeUiTest {
            showAttachButton(context)
            openPopup()

            onNodeWithText(string("agents.attach.open.files")).assertExists()
            onNodeWithText("Main.kt").assertExists()
            onNodeWithText(string("agents.attach.active")).assertExists()

            onNodeWithText("Util.kt").performClick()

            waitUntilGone(string("agents.attach.search"))
            assertEquals(listOf("src/Util.kt"), context.value.attachments.items.map { it.relativePath })
            assertEquals(1, focusRequests)
        }
    }

    @Test
    fun `picking the active file excludes it instead of pinning it`() {
        val main = write("src/Main.kt")
        val context = contextState(openFiles = listOf(main), active = main)

        runComposeUiTest {
            showAttachButton(context)
            openPopup()

            onNodeWithText("Main.kt").performClick()

            waitUntilGone(string("agents.attach.search"))
            assertEquals(1, activeToggles)
            assertEquals(emptyList(), context.value.attachments.items)
        }
    }

    @Test
    fun `without open files the popup says so, and a file outside the workspace cannot be picked`() {
        val outside = File(workDir.parentFile, "outside-${workDir.name}.kt").apply {
            writeText("")
            deleteOnExit()
        }

        runComposeUiTest {
            showAttachButton(contextState())
            openPopup()
            onNodeWithText(string("agents.attach.open.files.empty")).assertExists()
        }
        runComposeUiTest {
            showAttachButton(contextState(openFiles = listOf(outside)))
            openPopup()
            onNodeWithText(outside.name).assertIsNotEnabled()
        }
    }

    @Test
    fun `at the attachment limit only attached or active files can be picked`() {
        val pinned = (1..MAX_AGENT_ATTACHMENTS).map { write("pinned/File$it.kt") }
        val active = write("src/Active.kt")
        val other = write("src/Other.kt")
        val context = contextState(openFiles = listOf(pinned.first(), active, other), active = active)
        context.value = context.value.copy(attachments = context.value.attachments.addAll(pinned))

        runComposeUiTest {
            showAttachButton(context)
            openPopup()

            onNodeWithText("File1.kt").assertIsEnabled()
            onNodeWithText("Active.kt").assertIsEnabled()
            onNodeWithText("Other.kt").assertIsNotEnabled()
            onNodeWithText(string("agents.attach.limit", MAX_AGENT_ATTACHMENTS)).assertExists()
        }
    }

    @Test
    fun `search narrows the workspace files and Enter picks the top result`() {
        write("src/Util.kt")
        write("src/UtilTest.kt")
        write("docs/Guide.md")
        val context = contextState()

        runComposeUiTest {
            showAttachButton(context)
            openSearch()
            waitUntilShown("Guide.md")

            searchField().performTextInput("util")
            waitUntilGone("Guide.md")
            onNodeWithText("UtilTest.kt").assertExists()

            searchField().performKeyInput { pressKey(Key.Enter) }

            waitUntil(timeoutMillis = 5_000) { !isSearchOpen() }
            assertEquals(listOf("src/Util.kt"), context.value.attachments.items.map { it.relativePath })
            assertEquals(1, focusRequests)
        }
    }

    @Test
    fun `Down then Enter picks the second search result`() {
        write("src/Util.kt")
        write("src/UtilTest.kt")
        val context = contextState()

        runComposeUiTest {
            showAttachButton(context)
            openSearch()
            searchField().performTextInput("util")
            waitUntilShown("UtilTest.kt")

            searchField().performKeyInput { pressKey(Key.DirectionDown) }
            searchField().performKeyInput { pressKey(Key.Enter) }

            waitUntil(timeoutMillis = 5_000) { !isSearchOpen() }
            assertEquals(listOf("src/UtilTest.kt"), context.value.attachments.items.map { it.relativePath })
        }
    }

    @Test
    fun `clicking a search result picks it`() {
        write("src/Util.kt")
        write("docs/Guide.md")
        val context = contextState()

        runComposeUiTest {
            showAttachButton(context)
            openSearch()
            waitUntilShown("Guide.md")

            onNodeWithText("Guide.md").performClick()

            waitUntil(timeoutMillis = 5_000) { !isSearchOpen() }
            assertEquals(listOf("docs/Guide.md"), context.value.attachments.items.map { it.relativePath })
        }
    }

    @Test
    fun `Escape clears the query first and closes the popup second`() {
        write("src/Util.kt")
        val context = contextState()

        runComposeUiTest {
            showAttachButton(context)
            openSearch()
            searchField().performTextInput("zzz")
            waitUntilShown(string("agents.quick.open.noResults"))

            searchField().performKeyInput { pressKey(Key.Escape) }
            waitUntilShown("Util.kt")
            assertEquals(0, focusRequests)

            searchField().performKeyInput { pressKey(Key.Escape) }
            waitUntil(timeoutMillis = 5_000) { !isSearchOpen() }
            waitUntilGone(string("agents.attach.search"))
            assertEquals(1, focusRequests)
        }
    }

    @Test
    fun `the back arrow returns from search to the open files`() {
        val context = contextState()

        runComposeUiTest {
            showAttachButton(context)
            openSearch()

            onNodeWithContentDescription(string("agents.attach.open.files")).performClick()

            waitUntilShown(string("agents.attach.search"))
            assertEquals(false, isSearchOpen())
        }
    }

    @Test
    fun `a new search request opens a focused search but one made before the button appeared does not`() {
        write("src/Util.kt")
        val context = contextState()
        context.value = context.value.copy(searchRequestKey = 1)

        runComposeUiTest {
            showAttachButton(context)
            waitForIdle()
            assertEquals(false, isSearchOpen())

            context.value = context.value.copy(searchRequestKey = 2)

            waitUntilShown("Util.kt")
            searchField().assertIsFocused()
        }
    }

    @Test
    fun `the active chip can be kept or excluded, and once kept it can be unpinned`() {
        val active = AgentAttachment(relativePath = "src/Main.kt")
        val removed = CopyOnWriteArrayList<AgentAttachment>()
        var pins = 0
        var toggles = 0
        val isPinned = mutableStateOf(false)
        val canPin = mutableStateOf(false)

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentAttachmentChips(
                        attachments = emptyList(),
                        activeAttachment = active,
                        isActiveAttachmentPinned = isPinned.value,
                        isActiveAttachmentSelected = true,
                        canPinActiveAttachment = canPin.value,
                        enabled = true,
                        onRemove = { removed += it },
                        onToggleActiveAttachment = { toggles++ },
                        onPinActiveAttachment = { pins++ },
                    )
                }
            }
            onNodeWithText("Main.kt").assertExists()
            onNodeWithContentDescription(string("agents.attach.keep.active")).assertIsNotEnabled()

            canPin.value = true
            waitForIdle()
            onNodeWithContentDescription(string("agents.attach.keep.active")).performClick()
            onNodeWithContentDescription(string("agents.attach.exclude.active")).performClick()
            assertEquals(1, pins)
            assertEquals(1, toggles)

            isPinned.value = true
            waitForIdle()
            onNodeWithContentDescription(string("agents.attach.unpin.active")).performClick()
            assertEquals(listOf(active), removed)
        }
    }

    @Test
    fun `pinned chips show their name or diff label and can be removed while enabled`() {
        val file = AgentAttachment(relativePath = "src/Util.kt", startLine = 3, endLine = 5)
        val patch = AgentAttachment(relativePath = "src/Main.kt", patchContent = "diff", patchLabel = "branch main")
        val removed = CopyOnWriteArrayList<AgentAttachment>()
        val enabled = mutableStateOf(true)

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentAttachmentChips(
                        attachments = listOf(file, patch),
                        activeAttachment = null,
                        isActiveAttachmentPinned = false,
                        isActiveAttachmentSelected = false,
                        canPinActiveAttachment = false,
                        enabled = enabled.value,
                        onRemove = { removed += it },
                        onToggleActiveAttachment = {},
                        onPinActiveAttachment = {},
                    )
                }
            }
            onNodeWithText("Util.kt:3-5").assertExists()
            onNodeWithText(string("agents.attach.patch.label", "branch main")).assertExists()

            val removeButtons = onAllNodes(hasContentDescription(string("chat.attachment.remove")))
            removeButtons[1].performClick()
            assertEquals(listOf(patch), removed)

            enabled.value = false
            waitForIdle()
            removeButtons[0].assertIsNotEnabled()
        }
    }

    private fun contextState(openFiles: List<File> = emptyList(), active: File? = null): MutableState<AgentAttachmentContext> {
        val state = mutableStateOf(AgentAttachmentContext(attachments = AgentAttachmentSet(workDir)))
        state.value = state.value.copy(
            openFilePaths = openFiles.map { it.absoluteFile.normalize().path },
            activeFilePath = active?.absoluteFile?.normalize()?.path,
            onAttachmentsChange = { state.value = state.value.copy(attachments = it) },
            onActiveFileToggle = {
                activeToggles++
                state.value = state.value.copy(isActiveFileSelected = !state.value.isActiveFileSelected)
            },
            onRequestInputFocus = { focusRequests++ },
        )
        return state
    }

    private fun ComposeUiTest.showAttachButton(context: MutableState<AgentAttachmentContext>) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                agentAttachButton(context = context.value, enabled = true)
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.openPopup() {
        onNodeWithContentDescription(string("chat.attach.file.menu")).performClick()
        waitUntilShown(string("agents.attach.search"))
    }

    private fun ComposeUiTest.openSearch() {
        openPopup()
        onNodeWithText(string("agents.attach.search")).performClick()
        waitUntil(timeoutMillis = 5_000) { isSearchOpen() }
        waitUntil(timeoutMillis = 5_000) { runCatching { searchField().assertIsFocused() }.isSuccess }
    }

    private fun ComposeUiTest.searchField() = onNode(hasSetTextAction())

    private fun ComposeUiTest.isSearchOpen(): Boolean = onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.exists(text: String): Boolean = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.waitUntilShown(text: String) = waitUntil(timeoutMillis = 5_000) { exists(text) }

    private fun ComposeUiTest.waitUntilGone(text: String) = waitUntil(timeoutMillis = 5_000) { !exists(text) }

    private fun string(key: String, vararg args: Any): String = LocalizationManager.getString(key, *args)

    private fun write(relativePath: String): File = File(workDir, relativePath).apply {
        parentFile.mkdirs()
        writeText(relativePath)
    }
}
