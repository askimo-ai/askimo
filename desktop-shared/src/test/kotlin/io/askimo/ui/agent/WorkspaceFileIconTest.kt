/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import io.askimo.ui.common.theme.AppColors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class WorkspaceFileIconTest {

    @Test
    fun `popular source files receive recognizable labels`() {
        assertEquals(WorkspaceFileIconSpec("J", AppColors.FileTypeTone.JAVA), workspaceFileIconSpec("Main.java"))
        assertEquals(
            WorkspaceFileIconSpec("TS", AppColors.FileTypeTone.TYPESCRIPT),
            workspaceFileIconSpec("app.tsx"),
        )
        assertEquals(WorkspaceFileIconSpec("<>", AppColors.FileTypeTone.XML), workspaceFileIconSpec("pom.xml"))
        assertEquals(
            WorkspaceFileIconSpec("JS", AppColors.FileTypeTone.JAVASCRIPT),
            workspaceFileIconSpec("module.MJS"),
        )
    }

    @Test
    fun `special project files are recognized case insensitively`() {
        assertEquals(WorkspaceFileIconSpec("D", AppColors.FileTypeTone.DOCKER), workspaceFileIconSpec("Dockerfile.dev"))
        assertEquals(WorkspaceFileIconSpec("N", AppColors.FileTypeTone.NODE), workspaceFileIconSpec("PACKAGE.JSON"))
        assertEquals(WorkspaceFileIconSpec("B", AppColors.FileTypeTone.BUILD), workspaceFileIconSpec("build.gradle.kts"))
        assertEquals(WorkspaceFileIconSpec("G", AppColors.FileTypeTone.GIT), workspaceFileIconSpec(".gitignore"))
    }

    @Test
    fun `unknown files use the generic icon`() {
        assertNull(workspaceFileIconSpec("archive.unknown"))
    }
}
