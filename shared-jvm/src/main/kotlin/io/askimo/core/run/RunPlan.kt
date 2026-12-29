/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import java.nio.file.Path

/** A build found for a source file: where the build tool runs ([root]) and the module holding the file. */
data class BuildProject(
    val buildSystemId: String,
    val root: Path,
    val module: Path,
)

/**
 * How to run a [RunTarget]: build tool commands as argument lists, run one after the other in [workingDirectory]
 * while each succeeds. [RunCommandRenderer] turns them into one command line for the user's shell.
 */
data class RunPlan(
    /** Stable for the same target in the same build, so running it again can reuse its tab. */
    val key: String,
    val name: String,
    val steps: List<List<String>>,
    val workingDirectory: Path,
    val buildSystemId: String,
)

/** Why a target can't run. [messageKey] is a key in the app's message bundles, formatted with [args]. */
data class RunUnavailable(
    val messageKey: String,
    val args: List<String> = emptyList(),
)

sealed interface RunPlanResult {
    data class Ready(val plan: RunPlan) : RunPlanResult

    data class Unavailable(val reason: RunUnavailable) : RunPlanResult
}
