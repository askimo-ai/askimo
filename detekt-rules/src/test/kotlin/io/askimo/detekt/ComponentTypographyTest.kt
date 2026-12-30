/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import dev.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComponentTypographyTest {
    @Test
    fun `flags overrides in trailing and named button content including nested layouts`() {
        val findings = ButtonLabelTypography().lint(
            """
            fun actions() {
                androidx.compose.material3.TextButton(onClick = {}) { Text("Retry", style = AppTextStyles.hint) }
                primaryButton(onClick = {}, content = { Row { Icon(icon); Text("Save", fontSize = size) } })
                OutlinedButton(onClick = {}) { if (ready) Text("Go", style = compact, fontSize = size) }
                dangerButton(onClick = {}) { Text("Delete", style = AppTextStyles.body) }
            }
            """.trimIndent(),
        )
        assertEquals(4, findings.size)
    }

    @Test
    fun `ignores other slots, nested components, local functions and intentional compact controls`() {
        val findings = ButtonLabelTypography().lint(
            """
            fun actions() {
                TextButton(onClick = { Text("Not a label", style = note) }) {
                    fun helper() = Text("Other", style = note)
                    val tooltip = { Text("Help", style = note) }
                    TooltipBox(tooltip = { Text("Help", style = note) }) { Icon(icon) }
                    DropdownMenu { DropdownMenuItem(text = { Text("Menu", style = note) }) }
                    Text("Retry", maxLines = 1, color = accent)
                }
                Text("Details", style = AppTextStyles.caption)
                linkButton(onClick = {}) { Text("Docs", style = AppTextStyles.caption) }
            }
            @Suppress("ButtonLabelTypography")
            fun toggle() = secondaryButton(onClick = {}) { Text("Auto", style = AppTextStyles.chipLabel) }
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun `flags headline overrides on all shared dialogs including a caption as the only title`() {
        val findings = DialogTitleTypography().lint(
            """
            fun dialogs() {
                AppComponents.alertDialog(title = { Text("Open", style = AppTextStyles.pageTitle) })
                scaffoldDialog(title = { Row { Text("Settings", fontSize = large) } }) {}
                AppComponents.scaffoldDialogLazyColumn(title = { androidx.compose.material3.Text("Files", style = AppTextStyles.caption) }) {}
                AppComponents.scaffoldDialogFixedBody(title = { Text("Git", style = AppTextStyles.dialogTitle) }) {}
            }
            """.trimIndent(),
        )
        assertEquals(4, findings.size)
    }

    @Test
    fun `allows subtitles and ignores body text, nested slots and unrelated titles`() {
        val findings = DialogTitleTypography().lint(
            """
            fun dialogs() {
                AppComponents.alertDialog(
                    title = {
                        Column {
                            androidx.compose.material3.Text("Export")
                            Text("Project", style = AppTextStyles.bodySecondary)
                            Text("Path", style = AppTextStyles.caption)
                            if (optional) { Text("Optional", style = AppTextStyles.hint) }
                        }
                    },
                    text = { Text("Body", style = AppTextStyles.body) },
                )
                scaffoldDialog(title = { Row { Text("Files"); Badge { Text("2", style = count) } } }) {
                    Text("Directory", style = AppTextStyles.sectionTitle)
                }
                customDialog(title = { Text("Custom", style = AppTextStyles.dialogTitle) })
            }
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun `a subtitle cannot set its own size and an alternative title is not a subtitle`() {
        val findings = DialogTitleTypography().lint(
            """
            fun dialog() {
                scaffoldDialog(title = {
                    if (ready) Text("Ready") else Text("Waiting", style = AppTextStyles.caption)
                }) {}
                alertDialog(title = {
                    Column {
                        Text("Upload")
                        Text("Project", style = AppTextStyles.caption, fontSize = custom)
                    }
                })
            }
            """.trimIndent(),
        )
        assertEquals(2, findings.size)
    }
}
