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
    /** Stable for the same target in the same build and mode, so running it again can reuse its tab. */
    val key: String,
    val name: String,
    val steps: List<List<String>>,
    val workingDirectory: Path,
    val buildSystemId: String,
    /** The port the program's JVM waits on for a debugger; null when the plan isn't a debug run. */
    val debugPort: Int? = null,
)

/** The [RunPlan.key] of [target] in [project]: the same target in the same build and mode gives the same key. */
fun runPlanKey(project: BuildProject, target: RunTarget, mode: RunMode): String = listOfNotNull(
    project.buildSystemId,
    project.root,
    target.kind,
    target.qualifiedName,
    target.member.orEmpty(),
    // A package name alone doesn't tell the same package in two modules, or two modules' whole test source sets, apart.
    target.file.takeIf { target.kind == RunTargetKind.TEST_DIRECTORY },
    "debug".takeIf { mode is RunMode.Debug },
).joinToString("|")

/** Why a target can't run. [messageKey] is a key in the app's message bundles, formatted with [args]. */
data class RunUnavailable(
    val messageKey: String,
    val args: List<String> = emptyList(),
)

sealed interface RunPlanResult {
    data class Ready(val plan: RunPlan) : RunPlanResult

    data class Unavailable(val reason: RunUnavailable) : RunPlanResult
}
