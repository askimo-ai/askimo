/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.logging

import io.askimo.core.config.AppConfig
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import co.touchlab.kermit.Logger as KermitLogger

@AskimoTestHome
class LoggingServiceTest {
    private val originalWriters = KermitLogger.config.logWriterList

    @AfterEach
    fun restoreLogWriters() {
        KermitLogger.setLogWriters(originalWriters)
    }

    @Test
    fun `developer startup archives the previous session and writes only new logs to the active file`(@TempDir directory: Path) {
        AppConfig.updateField("developer.active", true)
        Files.writeString(directory.resolve("askimo-desktop.log"), "previous session\n")
        Files.writeString(directory.resolve("askimo-desktop-1.log"), "older session\n")
        Files.writeString(directory.resolve("askimo-desktop-2.log"), "second older session\n")
        Files.writeString(directory.resolve("askimo-desktop-3.log"), "third older session\n")
        Files.writeString(directory.resolve("askimo-desktop-4.log"), "oldest session\n")

        LoggingService.initialize(directory)
        Logger("LoggingServiceTest").info("new session marker")
        val active = awaitLog(directory)

        assertFalse(active.contains("previous session"))
        assertEquals("previous session\n", Files.readString(directory.resolve("askimo-desktop-1.log")))
        assertEquals("older session\n", Files.readString(directory.resolve("askimo-desktop-2.log")))
        assertEquals("second older session\n", Files.readString(directory.resolve("askimo-desktop-3.log")))
        assertEquals("third older session\n", Files.readString(directory.resolve("askimo-desktop-4.log")))
        assertFalse(Files.exists(directory.resolve("askimo-desktop-5.log")))
    }

    @Test
    fun `first startup creates the log directory without rotating existing archives`(@TempDir directory: Path) {
        AppConfig.updateField("developer.active", true)
        val logs = directory.resolve("logs")

        LoggingService.initialize(logs)
        Logger("LoggingServiceTest").info("new session marker")

        assertTrue(awaitLog(logs).contains("new session marker"))
        assertFalse(Files.exists(logs.resolve("askimo-desktop-1.log")))
    }

    @Test
    fun `an empty active log does not displace a previous archive`(@TempDir directory: Path) {
        AppConfig.updateField("developer.active", true)
        Files.createFile(directory.resolve("askimo-desktop.log"))
        Files.writeString(directory.resolve("askimo-desktop-1.log"), "previous session\n")

        LoggingService.initialize(directory)
        Logger("LoggingServiceTest").info("new session marker")
        awaitLog(directory)

        assertEquals("previous session\n", Files.readString(directory.resolve("askimo-desktop-1.log")))
        assertFalse(Files.exists(directory.resolve("askimo-desktop-2.log")))
    }

    @Test
    fun `normal startup appends to the active log without rotating archives`(@TempDir directory: Path) {
        assertStartupAppends(directory)
    }

    @Test
    fun `disabled developer features append even when developer mode is marked active`(@TempDir directory: Path) {
        AppConfig.updateField("developer.active", true)
        AppConfig.updateField("developer.enabled", false)

        assertStartupAppends(directory)
    }

    private fun assertStartupAppends(directory: Path) {
        Files.writeString(directory.resolve("askimo-desktop.log"), "previous session\n")
        Files.writeString(directory.resolve("askimo-desktop-1.log"), "older session\n")

        LoggingService.initialize(directory)
        Logger("LoggingServiceTest").info("new session marker")

        assertTrue(awaitLog(directory).contains("previous session"))
        assertEquals("older session\n", Files.readString(directory.resolve("askimo-desktop-1.log")))
        assertFalse(Files.exists(directory.resolve("askimo-desktop-2.log")))
    }

    private fun awaitLog(directory: Path): String = runBlocking {
        withTimeout(5_000.milliseconds) {
            val active = directory.resolve("askimo-desktop.log")
            while (!Files.exists(active) || !Files.readString(active).contains("new session marker")) {
                delay(10.milliseconds)
            }
            Files.readString(active)
        }
    }
}
