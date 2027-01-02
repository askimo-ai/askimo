/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.git.model.FakeRepoVcs
import io.askimo.ui.agent.git.model.HEAD_OID
import io.askimo.ui.agent.git.state.AgentGitRepoAction
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.state.AgentGitRepoView
import io.askimo.ui.agent.git.view.GIT_BRANCH_CHIP_TEST_TAG
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class WorkspaceFilesPanelTest {

    @Test
    fun `folder and file row labels use normal weight`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val file = Files.writeString(folder.toPath().resolve("App.kt"), "").toFile()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(folder) }
            assertEquals(FontWeight.Normal, onNodeWithText(folder.name, useUnmergedTree = true).textStyle().fontWeight)

            onNodeWithTag(tag(folder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(file) }
            assertEquals(FontWeight.Normal, onNodeWithText(file.name, useUnmergedTree = true).textStyle().fontWeight)
        }
    }

    @Test
    fun `hidden folder labels use subdued color while regular folders use primary text color`(@TempDir tempDir: Path) {
        val hiddenFolder = Files.createDirectories(tempDir.resolve(".git")).toFile()
        val regularFolder = Files.createDirectories(tempDir.resolve("src")).toFile()
        var hiddenColor = Color.Unspecified
        var regularColor = Color.Unspecified

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    hiddenColor = MaterialTheme.colorScheme.onSurfaceVariant
                    regularColor = MaterialTheme.colorScheme.onSurface
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(hiddenFolder) && exists(regularFolder) }
            assertEquals(hiddenColor, onNodeWithText(hiddenFolder.name, useUnmergedTree = true).textStyle().color)
            assertEquals(regularColor, onNodeWithText(regularFolder.name, useUnmergedTree = true).textStyle().color)
        }
    }

    @Test
    fun `folders and files under hidden folders inherit subdued labels`(@TempDir tempDir: Path) {
        val hiddenFolder = Files.createDirectories(tempDir.resolve(".git")).toFile()
        val nestedFolder = Files.createDirectories(hiddenFolder.toPath().resolve("hooks")).toFile()
        val nestedFile = Files.writeString(nestedFolder.toPath().resolve("pre-commit"), "").toFile()
        val regularFolder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val regularFile = Files.writeString(regularFolder.toPath().resolve("Main.kt"), "").toFile()
        var hiddenColor = Color.Unspecified
        var regularColor = Color.Unspecified

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    hiddenColor = MaterialTheme.colorScheme.onSurfaceVariant
                    regularColor = MaterialTheme.colorScheme.onSurface
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(hiddenFolder) && exists(regularFolder) }
            onNodeWithTag(tag(hiddenFolder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(nestedFolder) }
            onNodeWithTag(tag(nestedFolder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(nestedFile) }
            onNodeWithTag(tag(regularFolder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(regularFile) }

            assertEquals(hiddenColor, onNodeWithText(nestedFolder.name, useUnmergedTree = true).textStyle().color)
            assertEquals(hiddenColor, onNodeWithText(nestedFile.name, useUnmergedTree = true).textStyle().color)
            assertEquals(regularColor, onNodeWithText(regularFolder.name, useUnmergedTree = true).textStyle().color)
            assertEquals(regularColor, onNodeWithText(regularFile.name, useUnmergedTree = true).textStyle().color)
        }
    }

    @Test
    fun `single click selects and toggles a folder, highlight follows the active file`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val child = Files.writeString(folder.toPath().resolve("App.kt"), "").toFile()
        val main = Files.writeString(tempDir.resolve("Main.kt"), "").toFile()
        val readme = Files.writeString(tempDir.resolve("README.md"), "").toFile()
        val openFilePath = mutableStateOf(main.absolutePath)

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                        openFilePath = openFilePath.value,
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(folder) }
            onNodeWithTag(tag(main)).assertIsSelected()
            onNodeWithTag(tag(folder)).assertIsNotSelected()
            assertFalse(exists(child))

            onNodeWithTag(tag(folder)).performMouseInput {
                moveTo(center)
                press()
            }
            onNodeWithTag(tag(folder)).assertIsSelected()
            onNodeWithTag(tag(main)).assertIsNotSelected()
            onNodeWithTag(tag(folder)).performMouseInput { release() }
            waitUntil(timeoutMillis = 5_000) { exists(child) }

            onNodeWithTag(tag(folder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { !exists(child) }
            onNodeWithTag(tag(folder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(child) }

            // Right-clicking the already-selected folder opens the context menu without collapsing it.
            onNodeWithTag(tag(folder)).performMouseInput { rightClick() }
            waitForIdle()
            assertTrue(exists(child))
            onNodeWithTag(tag(folder)).assertIsSelected()

            openFilePath.value = readme.absolutePath
            waitForIdle()
            onNodeWithTag(tag(readme)).assertIsSelected()
            onNodeWithTag(tag(folder)).assertIsNotSelected()
        }
    }

    @Test
    fun `deleting a file inside an expanded folder removes its row`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val child = Files.writeString(folder.toPath().resolve("App.kt"), "").toFile()
        val sibling = Files.writeString(folder.toPath().resolve("Util.kt"), "").toFile()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(folder) }
            onNodeWithTag(tag(folder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(child) }

            onNodeWithTag(tag(child)).performMouseInput { rightClick() }
            onNodeWithText("Delete").performClick()
            onNodeWithText("Delete \"App.kt\"?").assertExists()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Delete").fetchSemanticsNodes().size == 1 }
            onNodeWithText("Delete").performClick()

            waitUntil(timeoutMillis = 5_000) { !child.exists() }
            waitUntil(timeoutMillis = 5_000) { !exists(child) }
            assertTrue(exists(sibling))
        }
    }

    @Test
    fun `a file with something to run offers Run first, and other files don't`(@TempDir tempDir: Path) {
        Files.writeString(tempDir.resolve("build.gradle"), "")
        val app = Files.writeString(tempDir.resolve("App.java"), "public class App {\n    public static void main(String[] args) {\n    }\n}\n").toFile()
        val notes = Files.writeString(tempDir.resolve("notes.txt"), "").toFile()
        val runs = CopyOnWriteArrayList<File>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                        onRunTarget = { runs += it },
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(app) && exists(notes) }

            onNodeWithTag(tag(app)).performMouseInput { rightClick() }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("workspace-run-target").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Run \"App\"").performClick()
            assertEquals(listOf(app), runs.toList())

            onNodeWithTag(tag(notes)).performMouseInput { rightClick() }
            onNodeWithText("Rename").assertExists()
            waitForIdle()
            assertTrue(onAllNodesWithTag("workspace-run-target").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun `a test folder offers Run Tests, and a main folder doesn't`(@TempDir tempDir: Path) {
        Files.writeString(tempDir.resolve("build.gradle"), "")
        val src = Files.createDirectories(tempDir.resolve("src")).toFile()
        val tests = Files.createDirectories(src.toPath().resolve("test/java/demo")).parent.parent.toFile()
        Files.writeString(src.toPath().resolve("test/java/demo/AppTest.java"), "")
        val main = Files.createDirectories(src.toPath().resolve("main/java/demo")).parent.parent.toFile()
        Files.writeString(src.toPath().resolve("main/java/demo/App.java"), "")
        val runs = CopyOnWriteArrayList<File>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                        onRunTarget = { runs += it },
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(src) }
            onNodeWithTag(tag(src)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(tests) && exists(main) }

            onNodeWithTag(tag(tests)).performMouseInput { rightClick() }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("workspace-run-folder-tests").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Run Tests in \"test\"").performClick()
            assertEquals(listOf(tests), runs.toList())

            onNodeWithTag(tag(main)).performMouseInput { rightClick() }
            onNodeWithText("Rename").assertExists()
            waitForIdle()
            assertTrue(onAllNodesWithTag("workspace-run-folder-tests").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun `a file with a Java target offers Debug under Run`(@TempDir tempDir: Path) {
        Files.writeString(tempDir.resolve("build.gradle"), "")
        val app = Files.writeString(tempDir.resolve("App.java"), "public class App {\n    public static void main(String[] args) {\n    }\n}\n").toFile()
        val debugs = CopyOnWriteArrayList<File>()

        runComposeUiTest {
            setContent { runDebugPanel(tempDir, onDebugTarget = { debugs += it }) }
            waitUntil(timeoutMillis = 5_000) { exists(app) }

            onNodeWithTag(tag(app)).performMouseInput { rightClick() }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("workspace-debug-target").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Run \"App\"").assertExists()
            onNodeWithText("Debug \"App\"").performClick()

            assertEquals(listOf(app), debugs.toList())
        }
    }

    @Test
    fun `a Kotlin target offers Debug under Run`(@TempDir tempDir: Path) {
        Files.writeString(tempDir.resolve("build.gradle"), "")
        val main = Files.writeString(tempDir.resolve("Main.kt"), "package demo\n\nfun main() {\n}\n").toFile()
        val debugs = CopyOnWriteArrayList<File>()

        runComposeUiTest {
            setContent { runDebugPanel(tempDir, onDebugTarget = { debugs += it }) }
            waitUntil(timeoutMillis = 5_000) { exists(main) }

            onNodeWithTag(tag(main)).performMouseInput { rightClick() }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("workspace-debug-target").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithTag("workspace-run-target").onFirst().assertExists()
            onAllNodesWithTag("workspace-debug-target").onFirst().performClick()

            assertEquals(listOf(main), debugs.toList())
        }
    }

    @Test
    fun `a host without a debugger offers Run but no Debug`(@TempDir tempDir: Path) {
        Files.writeString(tempDir.resolve("build.gradle"), "")
        val app = Files.writeString(tempDir.resolve("App.java"), "public class App {\n    public static void main(String[] args) {\n    }\n}\n").toFile()

        runComposeUiTest {
            setContent { runDebugPanel(tempDir, onDebugTarget = null) }
            waitUntil(timeoutMillis = 5_000) { exists(app) }

            onNodeWithTag(tag(app)).performMouseInput { rightClick() }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("workspace-run-target").fetchSemanticsNodes().isNotEmpty() }

            assertTrue(onAllNodesWithTag("workspace-debug-target").fetchSemanticsNodes().isEmpty())
        }
    }

    @Composable
    private fun runDebugPanel(tempDir: Path, onDebugTarget: ((File) -> Unit)?) {
        askimoTheme(lightColorScheme(), FontSettings()) {
            workspaceFilesPanel(
                workDir = tempDir.toFile(),
                vcs = NoOpWorkspaceVcsStatusProvider,
                onOpenFile = {},
                onRunTarget = {},
                onDebugTarget = onDebugTarget,
            )
        }
    }

    @Test
    fun `Open In groups the open items of files and folders in a submenu`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val file = Files.writeString(tempDir.resolve("notes.txt"), "").toFile()
        val terminals = CopyOnWriteArrayList<File>()
        lateinit var fileManagerLabel: String

        runComposeUiTest {
            setContent {
                fileManagerLabel = stringResource(fileManagerLabelKey())
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                        onOpenTerminal = { terminals += it },
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(folder) && exists(file) }

            onNodeWithTag(tag(file)).performMouseInput { rightClick() }
            onNodeWithText("Open In").assertExists()
            assertTrue(onAllNodesWithText("Terminal").fetchSemanticsNodes().isEmpty())
            onNodeWithText("Open In").performClick()
            onNodeWithText("Default App").assertExists()
            onNodeWithText(fileManagerLabel).assertExists()
            onNodeWithText("Terminal").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Open In").fetchSemanticsNodes().isEmpty() }
            assertEquals(listOf(tempDir.toFile()), terminals.toList())

            onNodeWithTag(tag(folder)).performMouseInput { rightClick() }
            onNodeWithText("Open In").performClick()
            onNodeWithText(fileManagerLabel).assertExists()
            assertTrue(onAllNodesWithText("Default App").fetchSemanticsNodes().isEmpty())
            onNodeWithText("Terminal").performClick()
            assertEquals(listOf(tempDir.toFile(), folder), terminals.toList())
        }
    }

    private fun ComposeUiTest.exists(file: File) = onAllNodes(hasTestTag(tag(file))).fetchSemanticsNodes().isNotEmpty()

    private fun SemanticsNodeInteraction.textStyle(): TextStyle {
        val layouts = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        if (action != null) {
            check(action(layouts))
        }
        return layouts.first().layoutInput.style
    }

    private fun tag(file: File) = "workspace-node:${file.absolutePath}"

    @Test
    fun `folders inside a repository get the Git submenu, with branch actions once the snapshot knows the branch`(@TempDir tempDir: Path) {
        val repoRoot = Files.createDirectories(tempDir.resolve("app"))
        val outside = Files.createDirectories(tempDir.resolve("notes"))
        val vcs = FakeRepoVcs(repoRoot)
        val opened = CopyOnWriteArrayList<AgentGitRepoDialogRequest>()
        val branchLogs = CopyOnWriteArrayList<Path>()

        runComposeUiTest {
            setContent {
                themed {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = vcs,
                        onOpenFile = {},
                        onOpenGitRepository = { opened += it },
                        onShowGitBranchLog = { branchLogs.add(it) },
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(repoRoot.toFile()) }

            // The snapshot does not know this repository yet: the menu looks it up and offers only the dialog.
            onNodeWithTag(tag(repoRoot.toFile())).performMouseInput { rightClick() }
            waitUntil(timeoutMillis = 5_000) { hasText("Git") }
            onNodeWithText("Git").performClick()
            onNodeWithText("Copy Branch Name").assertDoesNotExist()
            onNodeWithText("Show Branch Log in Terminal").assertDoesNotExist()
            onNodeWithText("Repository History").assertExists()
            onNodeWithText("Commits on This Branch").assertDoesNotExist()
            onNodeWithText("Repository…").performClick()
            assertEquals(listOf(AgentGitRepoDialogRequest(repoRoot)), opened)
            waitUntil(timeoutMillis = 5_000) { !hasText("Git") }

            vcs.snapshot.value = VcsStatusSnapshot(repos = mapOf(repoRoot to VcsRepoInfo(repoRoot, "feature", headOid = HEAD_OID)))
            onNodeWithTag(tag(repoRoot.toFile())).performMouseInput { rightClick() }
            onNodeWithText("Git").performClick()
            onNodeWithText("Copy Branch Name").assertExists()
            onNodeWithText("Show Branch Log in Terminal").performClick()
            assertEquals(listOf(repoRoot), branchLogs)
            waitUntil(timeoutMillis = 5_000) { !hasText("Git") }

            onNodeWithTag(tag(repoRoot.toFile())).performMouseInput { rightClick() }
            onNodeWithText("Git").performClick()
            onNodeWithText("Compare with Base Branch").performClick()
            assertEquals(AgentGitRepoDialogRequest(repoRoot, view = AgentGitRepoView.COMPARE), opened.last())
            waitUntil(timeoutMillis = 5_000) { !hasText("Git") }

            onNodeWithTag(tag(repoRoot.toFile())).performMouseInput { rightClick() }
            onNodeWithText("Git").performClick()
            onNodeWithText("Uncommitted Changes").performClick()
            assertEquals(AgentGitRepoDialogRequest(repoRoot, view = AgentGitRepoView.CHANGES), opened.last())
            waitUntil(timeoutMillis = 5_000) { !hasText("Git") }

            onNodeWithTag(tag(repoRoot.toFile())).performMouseInput { rightClick() }
            onNodeWithText("Git").performClick()
            onNodeWithText("Fetch").performClick()
            assertEquals(AgentGitRepoDialogRequest(repoRoot, action = AgentGitRepoAction.FETCH), opened.last())
            waitUntil(timeoutMillis = 5_000) { !hasText("Git") }

            onNodeWithTag(tag(repoRoot.toFile())).performMouseInput { rightClick() }
            onNodeWithText("Git").performClick()
            onNodeWithText("Pull…").performClick()
            assertEquals(AgentGitRepoDialogRequest(repoRoot, action = AgentGitRepoAction.PULL), opened.last())
            waitUntil(timeoutMillis = 5_000) { !hasText("Git") }

            onNodeWithTag(tag(repoRoot.toFile())).performMouseInput { rightClick() }
            onNodeWithText("Git").performClick()
            onNodeWithText("Push").performClick()
            assertEquals(AgentGitRepoDialogRequest(repoRoot, action = AgentGitRepoAction.PUSH), opened.last())
            waitUntil(timeoutMillis = 5_000) { !hasText("Git") }

            onNodeWithTag(tag(repoRoot.toFile())).performMouseInput { rightClick() }
            onNodeWithText("Git").performClick()
            onNodeWithText("New Branch…").performClick()
            assertEquals(AgentGitRepoDialogRequest(repoRoot, action = AgentGitRepoAction.NEW_BRANCH), opened.last())
            waitUntil(timeoutMillis = 5_000) { !hasText("Git") }

            onNodeWithTag(tag(outside.toFile())).performMouseInput { rightClick() }
            waitUntil(timeoutMillis = 5_000) { outside in vcs.repository.lookups }
            waitForIdle()
            onNodeWithText("Copy Path").assertExists()
            onNodeWithText("Git").assertDoesNotExist()
        }
    }

    @Test
    fun `History opens the repository's history from its root, and a folder's history from a folder in it`(@TempDir tempDir: Path) {
        val src = Files.createDirectories(tempDir.resolve("src"))
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "main", headOid = HEAD_OID))))
        val opened = CopyOnWriteArrayList<AgentGitRepoDialogRequest>()

        runComposeUiTest {
            setContent {
                themed {
                    workspaceFilesPanel(workDir = tempDir.toFile(), vcs = vcs, onOpenFile = {}, onOpenGitRepository = { opened += it })
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(src.toFile()) }

            onNodeWithTag(tag(tempDir.toFile())).performMouseInput { rightClick() }
            onNodeWithText("Git").performClick()
            onNodeWithText("Folder History").assertDoesNotExist()
            onNodeWithText("Repository History").performClick()
            assertEquals(listOf(AgentGitRepoDialogRequest(tempDir, view = AgentGitRepoView.HISTORY)), opened)
            waitUntil(timeoutMillis = 5_000) { !hasText("Git") }

            onNodeWithTag(tag(src.toFile())).performMouseInput { rightClick() }
            onNodeWithText("Git").performClick()
            onNodeWithText("Repository History").assertDoesNotExist()
            onNodeWithText("Folder History").performClick()
            assertEquals(AgentGitRepoDialogRequest(tempDir, folder = src, view = AgentGitRepoView.HISTORY), opened.last())
        }
    }

    @Test
    fun `folders have no Git submenu when Git is off`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("app")).toFile()

        runComposeUiTest {
            setContent {
                themed {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                        onOpenGitRepository = {},
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(folder) }
            onNodeWithTag(tag(folder)).performMouseInput { rightClick() }
            onNodeWithText("Copy Path").assertExists()
            onNodeWithText("Git").assertDoesNotExist()
        }
    }

    @Test
    fun `a branch chip opens its repository without toggling the folder, and the root row shows the enclosing repository`(@TempDir tempDir: Path) {
        val workDir = Files.createDirectories(tempDir.resolve("services"))
        val nested = Files.createDirectories(workDir.resolve("lib"))
        val nestedFile = Files.writeString(nested.resolve("Lib.kt"), "").toFile()
        val snapshot = VcsStatusSnapshot(
            repos = mapOf(
                tempDir to VcsRepoInfo(tempDir, "main", headOid = HEAD_OID),
                nested to VcsRepoInfo(nested, "feature", headOid = HEAD_OID),
            ),
        )
        val opened = CopyOnWriteArrayList<AgentGitRepoDialogRequest>()

        runComposeUiTest {
            setContent {
                themed {
                    workspaceFilesPanel(
                        workDir = workDir.toFile(),
                        vcs = FakeRepoVcs(tempDir, snapshot),
                        onOpenFile = {},
                        onOpenGitRepository = { opened += it },
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(nested.toFile()) }
            chip(workDir.toFile()).assertTextEquals("main")

            chip(nested.toFile()).performMouseInput { click() }
            waitForIdle()
            assertEquals(listOf(AgentGitRepoDialogRequest(nested)), opened)
            assertFalse(exists(nestedFile))

            onNodeWithTag(tag(nested.toFile())).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(nestedFile) }
            chip(nested.toFile()).performMouseInput { click() }
            waitForIdle()
            assertEquals(2, opened.size)
            assertTrue(exists(nestedFile))

            chip(workDir.toFile()).performMouseInput { click() }
            waitForIdle()
            assertEquals(AgentGitRepoDialogRequest(tempDir), opened.last())
        }
    }

    @Test
    fun `repositories one level down show their branch chip at the default panel width`(@TempDir tempDir: Path) {
        val repos = listOf("api", "web").map { Files.createDirectories(tempDir.resolve(it)) }
        val snapshot = VcsStatusSnapshot(repos = repos.associateWith { VcsRepoInfo(it, "feature/${it.fileName}", headOid = HEAD_OID) })

        runComposeUiTest {
            setContent {
                themed {
                    Box(Modifier.width(DEFAULT_WORKSPACE_PANEL_WIDTH)) {
                        workspaceFilesPanel(workDir = tempDir.toFile(), vcs = FakeRepoVcs(tempDir, snapshot), onOpenFile = {}, onOpenGitRepository = {})
                    }
                }
            }
            waitUntil(timeoutMillis = 5_000) { repos.all { exists(it.toFile()) } }
            repos.forEach { repo -> chip(repo.toFile()).assertTextEquals("feature/${repo.fileName}") }
        }
    }

    private fun ComposeUiTest.hasText(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `Enter in the new file dialog creates the named file, and does nothing while the name is blank`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()

        runComposeUiTest {
            showNewFileDialog(tempDir, folder)

            nameField().performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            nameField().assertExists()

            nameField().performTextInput("Main.kt")
            nameField().performKeyInput { pressKey(Key.Enter) }
            waitUntil(timeoutMillis = 5_000) { File(folder, "Main.kt").isFile }
            waitForIdle()
            assertTrue(onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun `Escape in the new file dialog closes it without creating anything`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()

        runComposeUiTest {
            showNewFileDialog(tempDir, folder)

            nameField().performTextInput("draft.kt")
            nameField().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()

            assertTrue(onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
            assertFalse(File(folder, "draft.kt").exists())
        }
    }

    private fun ComposeUiTest.showNewFileDialog(workDir: Path, folder: File) {
        setContent {
            themed {
                workspaceFilesPanel(workDir = workDir.toFile(), vcs = NoOpWorkspaceVcsStatusProvider, onOpenFile = {})
            }
        }
        waitUntil(timeoutMillis = 5_000) { exists(folder) }
        onNodeWithTag(tag(folder)).performMouseInput { rightClick() }
        onNodeWithText(LocalizationManager.getString("agents.view.workspace.new.file.here")).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.nameField() = onNode(hasSetTextAction())

    private fun ComposeUiTest.chip(row: File) = onNode(hasTestTag(GIT_BRANCH_CHIP_TEST_TAG) and hasAnyAncestor(hasTestTag(tag(row))))

    @Composable
    private fun themed(content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings(), content)
    }

    private companion object {
        /** `PanelLayoutPreferences`' default width of the workspace panel. */
        val DEFAULT_WORKSPACE_PANEL_WIDTH = 280.dp
    }
}
