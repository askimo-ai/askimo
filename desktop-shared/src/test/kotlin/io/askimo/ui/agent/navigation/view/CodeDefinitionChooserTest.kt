/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.navigation.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.navigation.CodeLocation
import io.askimo.core.navigation.CodeLocationKind
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.navigation.model.DefinitionChooser
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class CodeDefinitionChooserTest {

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
