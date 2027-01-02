/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class QuickRunTest {

    @Test
    fun `working directory stores workspace paths relative and outside paths absolute`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val nested = Files.createDirectories(tempDir.resolve("workspace/frontend")).toFile()
        val outside = Files.createDirectories(tempDir.resolve("other")).toFile()

        assertEquals("", normalizeQuickRunWorkingDirectory(root.absolutePath, root))
        assertEquals("frontend", normalizeQuickRunWorkingDirectory(nested.absolutePath, root))
        assertEquals("frontend", normalizeQuickRunWorkingDirectory("frontend/../frontend", root))
        assertEquals(outside.absolutePath, normalizeQuickRunWorkingDirectory(outside.absolutePath, root))
        assertEquals(outside.absolutePath, normalizeQuickRunWorkingDirectory("../other", root))
        assertEquals(root.absolutePath, resolveQuickRunWorkingDirectory("", root).absolutePath)
        assertEquals(nested.absolutePath, resolveQuickRunWorkingDirectory("frontend", root).absolutePath)
        assertTrue(normalizeQuickRunWorkingDirectory("~/code", root).startsWith(System.getProperty("user.home")))
        val movedRoot = tempDir.resolve("moved-workspace").toFile()
        assertEquals(
            movedRoot.resolve("frontend").absolutePath,
            resolveQuickRunWorkingDirectory("frontend", movedRoot).absolutePath,
        )
    }

    @Test
    fun `validation enforces unique names and valid fields`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val state = QuickRunState(
            listOf(
                QuickRun("one", " Build ", "make"),
                QuickRun("two", "build", " "),
                QuickRun("three", "Missing folder", "echo", "missing"),
                QuickRun("four", "Invalid env", "echo", env = listOf(EnvVar("BAD-NAME", ""))),
            ),
        )

        val validation = validateQuickRunState(state, root)

        assertFalse(validation.isValid)
        assertTrue(validation.errors.any { it.quickRunId == "two" && it.field == "name" })
        assertTrue(validation.errors.any { it.quickRunId == "two" && it.field == "command" })
        assertTrue(validation.errors.any { it.quickRunId == "three" && it.field == "workingDirectory" })
        assertTrue(validation.errors.any { it.quickRunId == "four" && it.field == "env.BAD-NAME" })
    }

    @Test
    fun `validation accepts documented limits and rejects values beyond them`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val validAtLimits = QuickRunState(
            items = (0 until QUICK_RUN_MAX_COUNT).map { index ->
                QuickRun(
                    id = "run-$index",
                    name = "R".repeat(QUICK_RUN_MAX_NAME_LENGTH - index.toString().length) + index,
                    command = "x".repeat(QUICK_RUN_MAX_COMMAND_LENGTH),
                    env = (0 until QUICK_RUN_MAX_ENV_COUNT).map { variableIndex ->
                        EnvVar("V_$variableIndex", "x".repeat(QUICK_RUN_MAX_ENV_VALUE_LENGTH))
                    },
                )
            },
        )
        assertTrue(validateQuickRunState(validAtLimits, root).isValid)

        val beyondLimits = validAtLimits.copy(
            items = validAtLimits.items + QuickRun(
                id = "too-many",
                name = "Too many",
                command = "x".repeat(QUICK_RUN_MAX_COMMAND_LENGTH + 1),
                env = listOf(
                    EnvVar("V", ""),
                    EnvVar("v", ""),
                    EnvVar("LONG_VALUE", "x".repeat(QUICK_RUN_MAX_ENV_VALUE_LENGTH + 1)),
                ) + (2 until QUICK_RUN_MAX_ENV_COUNT + 1).map { EnvVar("V_$it", "") },
            ),
        )
        val validation = validateQuickRunState(beyondLimits, root)
        assertFalse(validation.isValid)
        assertTrue(validation.errors.any { it.field == "items" })
        assertTrue(validation.errors.any { it.quickRunId == "too-many" && it.field == "command" })
        assertTrue(validation.errors.any { it.quickRunId == "too-many" && it.field == "env" })
        assertTrue(validation.errors.any { it.quickRunId == "too-many" && it.field == "env.v" })
        assertTrue(validation.errors.any { it.quickRunId == "too-many" && it.field == "env.LONG_VALUE" })
    }

    @Test
    fun `validation retains all errors in item and field order`(@TempDir tempDir: Path) {
        val name = "N".repeat(QUICK_RUN_MAX_NAME_LENGTH + 1)
        val state = QuickRunState(
            listOf(
                QuickRun("id", name, "echo"),
                QuickRun("id", " ${name.lowercase()} ", " ", "\u0000", env = listOf(EnvVar("BAD-NAME", ""))),
                QuickRun(" ", " ", " "),
            ),
        )

        assertEquals(
            listOf(
                QuickRunValidationError("id", "name", "Name must be at most $QUICK_RUN_MAX_NAME_LENGTH characters."),
                QuickRunValidationError("id", "id", "Quick Run ids must be unique."),
                QuickRunValidationError("id", "name", "Name must be at most $QUICK_RUN_MAX_NAME_LENGTH characters."),
                QuickRunValidationError("id", "name", "Names must be unique within the workspace."),
                QuickRunValidationError("id", "command", "Command is required."),
                QuickRunValidationError("id", "workingDirectory", "Working directory must be an existing folder."),
                QuickRunValidationError("id", "env.BAD-NAME", "Use a valid environment variable name."),
                QuickRunValidationError(" ", "id", "Quick Run id is required."),
                QuickRunValidationError(" ", "name", "Name is required."),
                QuickRunValidationError(" ", "command", "Command is required."),
            ),
            validateQuickRunState(state, tempDir.toFile()).errors,
        )
    }

    @Test
    fun `sorting by last run puts recent runs first and keeps saved order for the rest`() {
        val items = listOf("a", "b", "c", "d").map { QuickRun(it, it, "make") }

        assertEquals(
            listOf("c", "a", "b", "d"),
            items.sortedByLastRun(mapOf("a" to 10L, "c" to 30L)).map { it.id },
        )
    }
}
