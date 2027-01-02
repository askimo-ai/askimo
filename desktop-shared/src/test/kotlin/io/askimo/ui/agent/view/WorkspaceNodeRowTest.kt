/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storage
import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class WorkspaceNodeRowTest {

    @Test
    fun `popular hidden folders use icons for their category`() {
        assertFolderIcons(listOf(".git", ".svn", ".hg", ".github", ".gitlab"), Icons.Default.AccountTree)
        assertFolderIcons(
            listOf(
                ".agents",
                ".aider",
                ".amazonq",
                ".claude",
                ".codex",
                ".copilot",
                ".continue",
                ".cursor",
                ".factory",
                ".gemini",
                ".junie",
                ".kiro",
                ".opencode",
                ".openhands",
                ".qodo",
                ".roo",
                ".trae",
                ".windsurf",
            ),
            Icons.Default.SmartToy,
        )
        assertFolderIcons(
            listOf(".idea", ".vscode", ".fleet", ".zed", ".vs", ".eclipse", ".settings", ".metadata"),
            Icons.Default.Settings,
        )
        assertFolderIcons(
            listOf(
                ".aws-sam",
                ".bloop",
                ".bsp",
                ".build",
                ".bundle",
                ".cargo",
                ".circleci",
                ".dart_tool",
                ".devcontainer",
                ".docker",
                ".dotnet",
                ".firebase",
                ".gradle",
                ".mvn",
                ".netlify",
                ".nuget",
                ".phpunit.cache",
                ".ruby-lsp",
                ".rustup",
                ".serverless",
                ".swiftpm",
                ".terraform",
                ".vercel",
                ".buildkite",
            ),
            Icons.Default.Build,
        )
        assertFolderIcons(
            listOf(
                ".npm",
                ".yarn",
                ".pnpm-store",
                ".pnp",
                ".venv",
                ".tox",
                ".pytest_cache",
                ".mypy_cache",
                ".ruff_cache",
                ".pytype",
                ".yardoc",
                ".next",
                ".nuxt",
                ".svelte-kit",
                ".angular",
                ".astro",
                ".vite",
                ".turbo",
                ".parcel-cache",
                ".cache",
                ".dbt",
                ".ipynb_checkpoints",
                ".sass-cache",
                ".sqlfluff",
            ),
            Icons.Default.Storage,
        )
    }

    @Test
    fun `unrecognized hidden folders use the regular open or closed folder icon`() {
        assertEquals(Icons.Default.Folder, workspaceFolderIcon(".unknown", isExpanded = false))
        assertEquals(Icons.Default.FolderOpen, workspaceFolderIcon(".unknown", isExpanded = true))
        assertEquals(Icons.Default.Folder, workspaceFolderIcon("src", isExpanded = false))
        assertEquals(Icons.Default.FolderOpen, workspaceFolderIcon("src", isExpanded = true))
    }

    @Test
    fun `hidden folder labels are subdued unless git status provides a color`() {
        val hiddenColor = Color.Gray
        val defaultColor = Color.Black
        val gitColor = Color.Red

        assertEquals(
            hiddenColor,
            workspaceNodeLabelColor(
                WorkspaceFolderNode(File(".git")),
                gitColor = null,
                hiddenColor = hiddenColor,
                defaultColor = defaultColor,
            ),
        )
        assertEquals(
            gitColor,
            workspaceNodeLabelColor(
                WorkspaceFolderNode(File(".git")),
                gitColor = gitColor,
                hiddenColor = hiddenColor,
                defaultColor = defaultColor,
            ),
        )
        assertEquals(
            defaultColor,
            workspaceNodeLabelColor(
                WorkspaceFolderNode(File("src")),
                gitColor = null,
                hiddenColor = hiddenColor,
                defaultColor = defaultColor,
            ),
        )
        assertEquals(
            defaultColor,
            workspaceNodeLabelColor(
                WorkspaceFileNode(File(".gitignore")),
                gitColor = null,
                hiddenColor = hiddenColor,
                defaultColor = defaultColor,
            ),
        )

        assertTrue(isHiddenWorkspaceFolder(WorkspaceFolderNode(File(".idea"))))
        assertFalse(isHiddenWorkspaceFolder(WorkspaceFolderNode(File("idea"))))
        assertFalse(isHiddenWorkspaceFolder(WorkspaceFileNode(File(".env"))))

        assertEquals(
            hiddenColor,
            workspaceNodeLabelColor(
                node = WorkspaceFolderNode(File("hooks")),
                gitColor = null,
                hiddenColor = hiddenColor,
                defaultColor = defaultColor,
                isInsideHiddenFolder = true,
            ),
        )
        assertEquals(
            hiddenColor,
            workspaceNodeLabelColor(
                node = WorkspaceFileNode(File("pre-commit")),
                gitColor = null,
                hiddenColor = hiddenColor,
                defaultColor = defaultColor,
                isInsideHiddenFolder = true,
            ),
        )
    }

    private fun assertFolderIcons(folderNames: List<String>, expected: androidx.compose.ui.graphics.vector.ImageVector) {
        folderNames.forEach { folderName ->
            assertEquals(expected, workspaceFolderIcon(folderName, isExpanded = false), folderName)
            assertEquals(expected, workspaceFolderIcon(folderName.uppercase(), isExpanded = true), folderName)
        }
    }
}
