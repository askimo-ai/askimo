/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.nio.file.Path

class GitRepoRootsTest {
    private val workspace = Path.of("/w").toAbsolutePath()
    private val app = workspace.resolve("app")
    private val lib = workspace.resolve("lib")
    private val vendored = workspace.resolve("app/vendor/sdk")
    private val roots = listOf(app, vendored, lib)

    @Test
    fun `the Git menu opens the active file's repository, else the last opened one, else the first`() {
        assertEquals(lib, gitMenuRepo(roots, activeFile = lib.resolve("src/Main.kt"), lastOpened = app))
        assertEquals(vendored, gitMenuRepo(roots, activeFile = vendored.resolve("../sdk/a.c"), lastOpened = null))
        assertEquals(lib, gitMenuRepo(roots, activeFile = workspace.resolve("README.md"), lastOpened = lib))
        assertEquals(app, gitMenuRepo(roots, activeFile = null, lastOpened = workspace.resolve("removed")))
        assertNull(gitMenuRepo(emptyList(), activeFile = lib.resolve("a.kt"), lastOpened = lib))
    }

    @Test
    fun `the picker adds the dialog's own repository when it is not listed`() {
        val submodule = workspace.resolve("app/modules/core")

        assertEquals(roots, gitRepoPickerRoots(roots, current = lib))
        assertEquals(listOf(app, submodule, vendored, lib), gitRepoPickerRoots(roots, current = submodule))
    }

    @Test
    fun `the picker shows a path in the workspace, or the full path when not below it, but none that is just the name`() {
        assertEquals(Path.of("app", "vendor", "sdk").toString(), gitRepoPickerPath(vendored, workspace))
        assertEquals(workspace.toString(), gitRepoPickerPath(workspace, workspace))
        assertEquals(workspace.parent.toString(), gitRepoPickerPath(workspace.parent, workspace))
        assertNull(gitRepoPickerPath(lib, workspace))
    }
}
