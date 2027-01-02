/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.logging

import co.touchlab.kermit.Severity
import co.touchlab.kermit.io.RollingFileLogWriter
import co.touchlab.kermit.io.RollingFileLogWriterConfig
import co.touchlab.kermit.platformLogWriter
import io.askimo.core.config.AppConfig
import io.askimo.core.util.AskimoHome
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import co.touchlab.kermit.Logger as KermitLogger
import kotlinx.io.files.Path as KxPath

/**
 * Desktop-specific LoggingService that configures Kermit's rolling file writer.
 *
 * Archives the previous session at startup only in developer mode.
 * Otherwise appends across sessions, retaining size-based rolling in both modes.
 * Manages Kermit's log level dynamically at runtime.
 */
object LoggingService {
    private val log = Logger("LoggingService")
    private var currentLogLevel: LogLevel = LogLevel.INFO
    private var logDirectory: Path? = null

    /**
     * Initializes the logging service.
     * Should be called early in application startup, after AskimoHome is registered.
     * Starts a fresh active log only when developer mode is enabled and active.
     *
     * @param logsDir Path to the directory where logs should be written.
     *                Defaults to AskimoHome.logsDir() if not specified.
     */
    fun initialize(logsDir: Path? = null) {
        val resolvedLogsDir = logsDir ?: AskimoHome.logsDir()
        Files.createDirectories(resolvedLogsDir)

        val fileConfig = RollingFileLogWriterConfig(
            logFileName = "askimo-desktop",
            logFilePath = KxPath(resolvedLogsDir.toString()),
        )

        val developer = AppConfig.developer
        if (developer.isEnabled && developer.isActive) {
            archivePreviousSession(resolvedLogsDir, fileConfig)
        }
        val fileWriter = RollingFileLogWriter(config = fileConfig)
        logDirectory = resolvedLogsDir

        KermitLogger.setLogWriters(
            platformLogWriter(), // Keeps Logcat (Android) / OSLog (iOS) / Console (JS) active
            fileWriter,
        )

        log.info("Logging service initialized. Log directory: $resolvedLogsDir")
    }

    private fun archivePreviousSession(directory: Path, config: RollingFileLogWriterConfig) {
        fun logPath(index: Int): Path = directory.resolve(
            if (index == 0) "${config.logFileName}.log" else "${config.logFileName}-$index.log",
        )

        val activeLog = logPath(0)
        if (!Files.exists(activeLog) || Files.size(activeLog) == 0L) {
            return
        }

        Files.deleteIfExists(logPath(config.maxLogFiles - 1))
        for (index in config.maxLogFiles - 2 downTo 0) {
            val source = logPath(index)
            if (Files.exists(source)) {
                Files.move(source, logPath(index + 1), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    /**
     * Updates the log level for Kermit loggers.
     *
     * @param level The desired log level
     */
    fun updateLogLevel(level: LogLevel) {
        currentLogLevel = level

        // Update Kermit's log level
        val kermitSeverity = when (level) {
            LogLevel.TRACE -> Severity.Verbose
            LogLevel.DEBUG -> Severity.Debug
            LogLevel.INFO -> Severity.Info
            LogLevel.WARN -> Severity.Warn
            LogLevel.ERROR -> Severity.Error
        }

        KermitLogger.setMinSeverity(kermitSeverity)

        log.info("Log level updated to: ${level.name}")
    }

    /**
     * Gets the path to the current log file.
     * Returns the path to the active log file, restricted to the current session in developer mode.
     * Uses AskimoHome.logsDir() if not yet initialized.
     *
     * @return Path to the log file
     */
    fun getLogFilePath(): Path? = try {
        val dir = logDirectory ?: AskimoHome.logsDir()
        dir.resolve("askimo-desktop.log")
    } catch (_: Exception) {
        null
    }

    /**
     * Gets the log directory path.
     * Aligns with AskimoHome.logsDir().
     *
     * @return Path to the log directory
     */
    fun getLogDirectory(): Path = logDirectory ?: AskimoHome.logsDir()
}
