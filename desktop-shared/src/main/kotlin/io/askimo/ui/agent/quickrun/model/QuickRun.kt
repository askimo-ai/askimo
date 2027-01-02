/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.model

import java.io.File
import java.nio.file.InvalidPathException
import java.nio.file.Paths
import java.util.Locale
import java.util.UUID

internal const val QUICK_RUN_MAX_COUNT = 50
internal const val QUICK_RUN_MAX_NAME_LENGTH = 60
internal const val QUICK_RUN_MAX_COMMAND_LENGTH = 4_000
internal const val QUICK_RUN_MAX_ENV_COUNT = 50
internal const val QUICK_RUN_MAX_ENV_VALUE_LENGTH = 4_000

internal data class QuickRun(
    val id: String,
    val name: String,
    val command: String,
    val workingDirectory: String = "",
    val useShellEnvironment: Boolean = true,
    val env: List<EnvVar> = emptyList(),
)

internal data class EnvVar(
    val name: String,
    val value: String,
)

internal data class QuickRunState(
    val items: List<QuickRun> = emptyList(),
)

internal fun newQuickRunId(): String = UUID.randomUUID().toString()

internal data class QuickRunValidationError(
    val quickRunId: String,
    val field: String,
    val message: String,
)

internal data class QuickRunValidationResult(
    val errors: List<QuickRunValidationError>,
) {
    val isValid: Boolean get() = errors.isEmpty()
}

internal fun validateQuickRunState(
    state: QuickRunState,
    workspaceRoot: File,
): QuickRunValidationResult {
    val errors = mutableListOf<QuickRunValidationError>()
    fun error(id: String, field: String, message: String) {
        errors += QuickRunValidationError(id, field, message)
    }

    if (state.items.size > QUICK_RUN_MAX_COUNT) {
        error("", "items", "A workspace can have at most $QUICK_RUN_MAX_COUNT Quick Runs.")
    }

    val ids = mutableSetOf<String>()
    val names = mutableSetOf<String>()
    state.items.forEach { quickRun ->
        errors += validateQuickRun(quickRun, workspaceRoot, ids, names)
    }
    return QuickRunValidationResult(errors)
}

private fun validateQuickRun(
    quickRun: QuickRun,
    workspaceRoot: File,
    ids: MutableSet<String>,
    names: MutableSet<String>,
): List<QuickRunValidationError> {
    val errors = mutableListOf<QuickRunValidationError>()
    fun error(field: String, message: String) {
        errors += QuickRunValidationError(quickRun.id, field, message)
    }

    if (quickRun.id.isBlank()) {
        error("id", "Quick Run id is required.")
    } else if (!ids.add(quickRun.id)) {
        error("id", "Quick Run ids must be unique.")
    }

    val trimmedName = quickRun.name.trim()
    if (trimmedName.isEmpty()) {
        error("name", "Name is required.")
    } else {
        if (trimmedName.length > QUICK_RUN_MAX_NAME_LENGTH) {
            error("name", "Name must be at most $QUICK_RUN_MAX_NAME_LENGTH characters.")
        }
        if (!names.add(trimmedName.lowercase(Locale.ROOT))) {
            error("name", "Names must be unique within the workspace.")
        }
    }

    if (quickRun.command.trim().isEmpty()) {
        error("command", "Command is required.")
    } else if (quickRun.command.trim().length > QUICK_RUN_MAX_COMMAND_LENGTH) {
        error("command", "Command must be at most $QUICK_RUN_MAX_COMMAND_LENGTH characters.")
    }

    val workingDirectory = try {
        resolveQuickRunWorkingDirectory(quickRun.workingDirectory, workspaceRoot)
    } catch (_: InvalidPathException) {
        null
    } catch (_: SecurityException) {
        null
    }
    if (workingDirectory == null || !workingDirectory.isDirectory) {
        error("workingDirectory", "Working directory must be an existing folder.")
    }

    errors += validateQuickRunEnv(quickRun.id, quickRun.env)
    return errors
}

/** Errors use the field `env` for the variable count and `env.NAME` for a single variable. */
internal fun validateQuickRunEnv(quickRunId: String, env: List<EnvVar>): List<QuickRunValidationError> {
    val errors = mutableListOf<QuickRunValidationError>()
    if (env.size > QUICK_RUN_MAX_ENV_COUNT) {
        errors += QuickRunValidationError(
            quickRunId,
            "env",
            "A Quick Run can have at most $QUICK_RUN_MAX_ENV_COUNT environment variables.",
        )
    }
    val envNames = mutableSetOf<String>()
    env.forEach { variable ->
        val field = "env.${variable.name}"
        if (!ENV_NAME.matches(variable.name)) {
            errors += QuickRunValidationError(quickRunId, field, "Use a valid environment variable name.")
        }
        if (!envNames.add(variable.name.uppercase(Locale.ROOT))) {
            errors += QuickRunValidationError(quickRunId, field, "Environment variable names must be unique.")
        }
        if (variable.value.length > QUICK_RUN_MAX_ENV_VALUE_LENGTH) {
            errors += QuickRunValidationError(
                quickRunId,
                field,
                "Environment variable values must be at most $QUICK_RUN_MAX_ENV_VALUE_LENGTH characters.",
            )
        }
    }
    return errors
}

/**
 * Stores workspace-contained paths relative to [workspaceRoot], and outside paths absolutely.
 * The returned relative paths always use `/`, independent of the current platform.
 */
internal fun normalizeQuickRunWorkingDirectory(directory: String, workspaceRoot: File): String {
    if (directory.isBlank()) return ""
    val root = workspaceRoot.toPath().toAbsolutePath().normalize()
    val expanded = expandHomeDirectory(directory.trim())
    val input = Paths.get(expanded)
    val resolved = (if (input.isAbsolute) input else root.resolve(input)).normalize()
    return if (resolved.startsWith(root)) {
        root.relativize(resolved).toString().replace(File.separatorChar, '/')
    } else {
        resolved.toString()
    }
}

/** Resolves a stored working directory without silently falling back when it no longer exists. */
internal fun resolveQuickRunWorkingDirectory(directory: String, workspaceRoot: File): File {
    val root = workspaceRoot.toPath().toAbsolutePath().normalize()
    if (directory.isBlank()) return root.toFile()
    val expanded = expandHomeDirectory(directory.trim())
    val path = Paths.get(expanded)
    return (if (path.isAbsolute) path else root.resolve(path)).normalize().toFile()
}

private fun expandHomeDirectory(path: String): String {
    if (path == "~") return System.getProperty("user.home")
    if (path.startsWith("~/") || path.startsWith("~\\")) {
        return System.getProperty("user.home") + path.substring(1)
    }
    return path
}

internal val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

/** Most recently run first; Quick Runs that never ran keep their saved order after them. */
internal fun List<QuickRun>.sortedByLastRun(lastRunAt: Map<String, Long>): List<QuickRun> = if (lastRunAt.isEmpty()) this else sortedByDescending { lastRunAt[it.id] ?: Long.MIN_VALUE }
