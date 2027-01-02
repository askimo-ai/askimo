/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.ChatDirective
import io.askimo.core.chat.domain.DirectiveScope
import io.askimo.core.chat.service.DirectiveImportResult
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ManageDirectivesDialogUiTest {
    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)
    private val emptyResult = DirectiveImportResult(0, 0, 0)

    @Test
    fun `empty dialog closes and can create a directive`() = runComposeUiTest {
        var dismissed = false
        var added: Triple<String, String, Boolean>? = null
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                manageDirectivesDialog(
                    directives = emptyList(),
                    onDismiss = { dismissed = true },
                    onAdd = { name, content, apply -> added = Triple(name, content, apply) },
                    onUpdate = { _, _, _ -> },
                    onDelete = {},
                    onExport = { "" },
                    onImport = { emptyResult },
                )
            }
        }
        onNodeWithText(text("directive.manage.empty")).assertExists()
        onNodeWithText(text("directive.new.title")).performClick()
        onAllNodes(hasSetTextAction()).onFirst().performTextInput("A name")
        onAllNodes(hasSetTextAction()).onLast().performTextInput("Instructions")
        onNodeWithText(text("directive.new.create")).performClick()
        runOnIdle { assertEquals(Triple("A name", "Instructions", false), added) }
        onNodeWithText(text("action.close")).performClick()
        runOnIdle { assertEquals(true, dismissed) }
    }

    @Test
    fun `personal directive supports expansion default edit and delete`() = runComposeUiTest {
        val directive = ChatDirective(id = "personal", name = "Personal", content = "x".repeat(121))
        var defaultId by mutableStateOf<String?>(null)
        val defaultChanges = mutableListOf<String?>()
        var deleted: String? = null
        var updated: Triple<String, String, String>? = null
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                manageDirectivesDialog(
                    directives = listOf(directive),
                    onDismiss = {},
                    onAdd = { _, _, _ -> },
                    onUpdate = { id, name, content -> updated = Triple(id, name, content) },
                    onDelete = { deleted = it },
                    onExport = { "" },
                    onImport = { emptyResult },
                    defaultDirectiveId = defaultId,
                    onSetDefault = {
                        defaultId = it
                        defaultChanges.add(it)
                    },
                )
            }
        }
        onNodeWithText(text("action.show.more")).performClick()
        onNodeWithText(text("action.show.less")).performClick()
        onNodeWithText(text("action.show.more")).assertExists()
        onNodeWithContentDescription(text("directive.default.set")).performClick()
        onNodeWithContentDescription(text("directive.default.set")).performClick()
        runOnIdle { assertEquals(listOf("personal", null), defaultChanges) }
        onNodeWithContentDescription(text("action.edit")).performClick()
        onNodeWithText(text("directive.edit.save")).performClick()
        runOnIdle { assertEquals(Triple("personal", "Personal", directive.content), updated) }
        onNodeWithContentDescription(text("action.delete")).performClick()
        runOnIdle { assertEquals("personal", deleted) }
    }

    @Test
    fun `team directive is labeled and has no personal actions`() = runComposeUiTest {
        val directive = ChatDirective(id = "team", name = "Team directive", content = "Team instructions", scope = DirectiveScope.TEAM)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                manageDirectivesDialog(
                    directives = listOf(directive),
                    onDismiss = {},
                    onAdd = { _, _, _ -> },
                    onUpdate = { _, _, _ -> },
                    onDelete = {},
                    onExport = { "" },
                    onImport = { emptyResult },
                )
            }
        }
        onNodeWithText(text("directive.scope.team")).assertExists()
        onNodeWithContentDescription(text("directive.default.set")).assertDoesNotExist()
        onNodeWithContentDescription(text("action.edit")).assertDoesNotExist()
        onNodeWithContentDescription(text("action.delete")).assertDoesNotExist()
        onNodeWithText(text("action.show.more")).assertDoesNotExist()
    }

    @Test
    fun `import banner shows counts and errors`() = runComposeUiTest {
        var hasError by mutableStateOf(false)
        val result = DirectiveImportResult(imported = 2, renamed = 1, skipped = 3)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                directiveImportBanner(result, hasError, "Import failed")
            }
        }
        onNodeWithText(text("directive.import.result", 2, 1, 3)).assertExists()
        runOnIdle { hasError = true }
        onNodeWithText("Import failed").assertExists()
        onNodeWithText(text("directive.import.result", 2, 1, 3)).assertDoesNotExist()
    }
}
