/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm.gradle

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * The Gradle init script that Quick Runs pass with `-I`. It adds the `askimoRun` task, prints each test's result,
 * and connects the program's input to the terminal. The build's own files are never changed.
 */
class GradleInitScript(private val directory: () -> Path) {
    /** Writes the script into the directory, unless an identical copy is already there, and returns its path. */
    fun ensure(): Path {
        val directory = directory()
        val target = directory.resolve(FILE_NAME)
        if (Files.isRegularFile(target) && Files.readAllBytes(target).contentEquals(content)) return target
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, FILE_NAME, ".tmp")
        try {
            Files.write(temp, content)
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
        return target
    }

    companion object {
        const val FILE_NAME = "askimo-run-v1.init.gradle"
        private const val RESOURCE = "/run/gradle/$FILE_NAME"

        private val content: ByteArray by lazy {
            val stream = requireNotNull(GradleInitScript::class.java.getResourceAsStream(RESOURCE)) { "Missing resource $RESOURCE" }
            stream.use { it.readBytes() }
        }
    }
}
