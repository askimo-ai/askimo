/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.components

import io.askimo.ui.common.theme.AppColors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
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
    fun `language badges follow the shared language registry`() {
        assertEquals(FileTypeIconSpec("C+", AppColors.FileTypeTone.C_FAMILY), fileTypeIconSpec("widget.h"))
        assertEquals(FileTypeIconSpec("C", AppColors.FileTypeTone.C_FAMILY), fileTypeIconSpec("main.c"))
        assertEquals(FileTypeIconSpec("Rb", AppColors.FileTypeTone.RUBY), fileTypeIconSpec("Rakefile"))
        assertEquals(FileTypeIconSpec("$", AppColors.FileTypeTone.SCRIPT), fileTypeIconSpec("deploy.ksh"))
        assertEquals(null, fileTypeIconSpec("build.bat"))
    }

    @Test
    fun `special project files are recognized case insensitively`() {
        assertEquals(FileTypeIconSpec("D", AppColors.FileTypeTone.DOCKER), fileTypeIconSpec("Dockerfile.dev"))
        assertEquals(FileTypeIconSpec("N", AppColors.FileTypeTone.NODE), fileTypeIconSpec("PACKAGE.JSON"))
        assertEquals(FileTypeIconSpec("B", AppColors.FileTypeTone.BUILD), fileTypeIconSpec("build.gradle.kts"))
        assertEquals(FileTypeIconSpec("G", AppColors.FileTypeTone.GIT), fileTypeIconSpec(".gitignore"))
    }

    @Test
    fun `popular document formats receive recognizable badges`() {
        assertFileType("report.pdf", "PDF", AppColors.FileTypeTone.PDF, hasIcon = true)
        assertFileType("report.docx", "W", AppColors.FileTypeTone.WORD)
        assertFileType("report.odt", "W", AppColors.FileTypeTone.WORD)
        assertFileType("budget.xlsx", "X", AppColors.FileTypeTone.SPREADSHEET)
        assertFileType("data.csv", "X", AppColors.FileTypeTone.SPREADSHEET)
        assertFileType("deck.pptx", "P", AppColors.FileTypeTone.PRESENTATION)
    }

    @Test
    fun `media and archive files receive recognizable icons`() {
        assertFileType("photo.webp", "IMG", AppColors.FileTypeTone.IMAGE, hasIcon = true)
        assertFileType("track.flac", "AUD", AppColors.FileTypeTone.AUDIO, hasIcon = true)
        assertFileType("clip.mkv", "VID", AppColors.FileTypeTone.VIDEO, hasIcon = true)
        assertFileType("bundle.7z", "ARC", AppColors.FileTypeTone.ARCHIVE, hasIcon = true)
    }

    @Test
    fun `unknown files use the generic icon`() {
        assertNull(fileTypeIconSpec("archive.unknown"))
    }

    private fun assertFileType(
        fileName: String,
        label: String,
        tone: AppColors.FileTypeTone,
        hasIcon: Boolean = false,
    ) {
        val spec = requireNotNull(fileTypeIconSpec(fileName)) { fileName }
        assertEquals(label, spec.label, fileName)
        assertEquals(tone, spec.tone, fileName)
        if (hasIcon) {
            assertNotNull(spec.icon, fileName)
        } else {
            assertNull(spec.icon, fileName)
        }
    }
}
