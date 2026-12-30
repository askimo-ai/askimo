/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.util

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProcessBuilderExtDeveloperDirTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `missing developer directory uses an installed candidate or is removed`() {
        val missing = tempDir.resolve("missing-developer-dir").toString()
        val env = mutableMapOf("DEVELOPER_DIR" to missing)

        ProcessBuilderExt.repairDeveloperDir(env, listOf(missing, tempDir.toString()))

        assertEquals(tempDir.toString(), env["DEVELOPER_DIR"])

        val noTools = mutableMapOf("DEVELOPER_DIR" to missing)
        ProcessBuilderExt.repairDeveloperDir(noTools, listOf(missing))

        assertNull(noTools["DEVELOPER_DIR"])
    }

    @Test
    fun `valid or unset developer directory remains unchanged`() {
        val valid = mutableMapOf("DEVELOPER_DIR" to tempDir.toString())

        assertNull(ProcessBuilderExt.repairDeveloperDir(valid, emptyList()))
        assertEquals(tempDir.toString(), valid["DEVELOPER_DIR"])
        assertNull(ProcessBuilderExt.repairDeveloperDir(mutableMapOf(), emptyList()))
    }
}
