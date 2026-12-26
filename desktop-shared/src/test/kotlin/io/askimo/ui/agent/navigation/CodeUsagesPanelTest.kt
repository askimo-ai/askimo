/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.navigation

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.askimo.core.navigation.CodeLocation
import io.askimo.core.navigation.CodeLocationKind
import io.askimo.core.navigation.CodeNavigationService
import io.askimo.core.navigation.UsageEvent
import io.askimo.core.navigation.UsageScope
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class CodeUsagesPanelTest {

    private val text = "class Foo\nval x = Foo()\n"

    @Test
    fun `usages are listed by file with the declaration marked, open on click and follow the scope`(@TempDir root: Path) {
        val provider = CodeNavigationControllerTest.FakeProvider(
            usages = { _, _ ->
                emit(UsageEvent.Started("fake", isExact = false))
                emit(
                    UsageEvent.FileUsages(
                        root.resolve("src/Main.kt"),
                        listOf(location(root, "src/Main.kt", 1, 6, CodeLocationKind.DECLARATION), location(root, "src/Main.kt", 2, 8)),
                    ),
                )
                emit(UsageEvent.FileUsages(root.resolve("B.kt"), listOf(location(root, "B.kt", 3, 0))))
                emit(UsageEvent.Completed(count = 3, isTruncated = false))
            },
        )
        val opened = mutableListOf<Pair<String, Int>>()
        lateinit var controller: CodeNavigationController

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    controller = remember {
                        CodeNavigationController(root.toFile(), scope, CodeNavigationService(listOf(provider)), openBuffers = { emptyList() })
                    }
                    codeUsagesPanel(controller, onOpenMatch = { result, match -> opened += result.relativePath to match.line })
                }
            }
            onNodeWithTag("code-usages-panel").assertDoesNotExist()

            runOnIdle { controller.findUsages(AgentEditorNavigationTarget(root.resolve("src/Main.kt").toString(), text, text.indexOf("Foo()"))) }
            waitUntil(timeoutMillis = 5_000) { exists("workspace-search-match:B.kt:3:0") }
            onNodeWithTag("code-usages-title").assertTextEquals("Usages of Foo")
            onNodeWithTag("code-usages-status").assertTextEquals("3 usages in 2 files")
            onNodeWithText("declaration").assertExists()

            onNodeWithTag("workspace-search-match:src/Main.kt:2:8").performClick()
            assertEquals(listOf("src/Main.kt" to 2), opened)

            onNodeWithTag("code-usages-scope:all").performClick()
            waitUntil(timeoutMillis = 5_000) { provider.usageScopes.size == 2 && controller.status == UsagesStatus.COMPLETED }
            assertEquals(listOf(UsageScope.FAMILY, UsageScope.ALL), provider.usageScopes)

            onNodeWithTag("code-usages-close").performClick()
            onNodeWithTag("code-usages-panel").assertDoesNotExist()
        }
    }

    @Test
    fun `the definition chooser lists the candidates and opens the chosen one`(@TempDir root: Path) {
        val candidates = listOf(
            location(root, "a/Foo.kt", 1, 6, CodeLocationKind.DECLARATION),
            location(root, "b/Foo.kt", 7, 6, CodeLocationKind.DECLARATION),
        )
        val selected = mutableListOf<CodeLocation>()
        var dismissed = false

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    definitionChooserPopup(
                        chooser = DefinitionChooser("Foo", candidates, anchorInWindow = null),
                        root = root,
                        onSelect = { selected += it },
                        onDismiss = { dismissed = true },
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists("definition-candidate:b/Foo.kt:7") }
            onNodeWithText("Choose a declaration of Foo").assertExists()
            onNodeWithTag("definition-candidate:a/Foo.kt:1").assertExists()

            onNodeWithTag("definition-candidate:b/Foo.kt:7").performClick()
            assertEquals(listOf(candidates[1]), selected)
            assertEquals(false, dismissed)
        }
    }

    private fun ComposeUiTest.exists(tag: String): Boolean = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun location(
        root: Path,
        path: String,
        line: Int,
        column: Int,
        kind: CodeLocationKind = CodeLocationKind.USAGE,
    ) = CodeLocation(
        file = root.resolve(path).toAbsolutePath().normalize(),
        match = SearchMatch(
            line = line,
            startColumn = column,
            endColumn = column + 3,
            matchedText = "Foo",
            preview = SearchPreview("val x = Foo()", matchStart = 8, matchEnd = 11, isCutAtStart = false, isCutAtEnd = false),
        ),
        kind = kind,
    )
}
