/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RipgrepLocatorTest {
    private fun locate(resources: Path?, osName: String = "Mac OS X") = RipgrepLocator.locate(
        mapOf("compose.application.resources.dir" to resources?.toString(), "os.name" to osName)::get,
    )

    @Test
    fun `a missing resources folder or binary falls back with a reason`(@TempDir dir: Path) {
        val noFolder = assertIs<RipgrepLocation.Unavailable>(locate(resources = null))
        assertTrue(noFolder.reason.contains("resources folder is not set"), noFolder.reason)

        // Compose leaves compose.application.resources.dir set even when nothing was bundled.
        val noBinary = assertIs<RipgrepLocation.Unavailable>(locate(dir.resolve("prepareAppResources")))
        assertTrue(noBinary.reason.contains("not found"), noBinary.reason)
    }

    @Test
    fun `a bundled binary without the executable bit falls back with a reason`(@TempDir dir: Path) {
        assumeTrue(dir.fileSystem.supportedFileAttributeViews().contains("posix"))
        Files.createFile(dir.resolve("rg"), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-r--r--")))

        val unavailable = assertIs<RipgrepLocation.Unavailable>(locate(dir))
        assertTrue(unavailable.reason.contains("not executable"), unavailable.reason)
    }

    @Test
    fun `the bundled binary is found with the platform's file name`(@TempDir dir: Path) {
        val rg = Files.createFile(dir.resolve("rg")).also { it.toFile().setExecutable(true) }
        val rgExe = Files.createFile(dir.resolve("rg.exe")).also { it.toFile().setExecutable(true) }

        assertEquals(RipgrepLocation.Found(rg), locate(dir))
        assertEquals(RipgrepLocation.Found(rgExe), locate(dir, osName = "Windows 11"))
    }
}
