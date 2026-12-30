/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import java.nio.file.Path

/** A build tool that can run targets, such as Gradle or Maven. Made by a [RunSupportFactory]. */
interface BuildSystem {
    val id: String
    val displayName: String

    /** The build that [file] belongs to, from marker files such as `settings.gradle` or `pom.xml`. Never starts the tool. */
    fun locate(file: Path): BuildProject?

    /** The commands that run [target] in [project], or with [mode] a debugger can attach to. May read build files; never starts the tool. */
    fun plan(target: RunTarget, project: BuildProject, mode: RunMode = RunMode.Run): RunPlanResult
}
