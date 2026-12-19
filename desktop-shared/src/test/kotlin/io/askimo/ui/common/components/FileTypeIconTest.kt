/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.components

import io.askimo.ui.common.theme.AppColors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class FileTypeIconTest {

    @Test
    fun `popular source files receive recognizable labels`() {
        assertEquals(FileTypeIconSpec("J", AppColors.FileTypeTone.JAVA), fileTypeIconSpec("Main.java"))
        assertEquals(
            FileTypeIconSpec("TS", AppColors.FileTypeTone.TYPESCRIPT),
            fileTypeIconSpec("app.tsx"),
        )
        assertEquals(FileTypeIconSpec("<>", AppColors.FileTypeTone.XML), fileTypeIconSpec("pom.xml"))
        assertEquals(
            FileTypeIconSpec("JS", AppColors.FileTypeTone.JAVASCRIPT),
            fileTypeIconSpec("module.MJS"),
        )
    }

    @Test
    fun `special project files are recognized case insensitively`() {
        assertEquals(FileTypeIconSpec("D", AppColors.FileTypeTone.DOCKER), fileTypeIconSpec("Dockerfile.dev"))
        assertEquals(FileTypeIconSpec("N", AppColors.FileTypeTone.NODE), fileTypeIconSpec("PACKAGE.JSON"))
        assertEquals(FileTypeIconSpec("B", AppColors.FileTypeTone.BUILD), fileTypeIconSpec("build.gradle.kts"))
        assertEquals(FileTypeIconSpec("G", AppColors.FileTypeTone.GIT), fileTypeIconSpec(".gitignore"))
    }

    @Test
    fun `unknown files use the generic icon`() {
        assertNull(fileTypeIconSpec("archive.unknown"))
    }
}
