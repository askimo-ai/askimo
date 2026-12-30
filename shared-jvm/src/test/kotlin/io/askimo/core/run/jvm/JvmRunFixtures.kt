/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.RunPlan
import io.askimo.core.run.RunPlanResult
import io.askimo.core.run.RunTarget
import io.askimo.core.run.RunTargetKind
import io.askimo.core.run.RunUnavailable
import java.nio.file.Files
import java.nio.file.Path

/** Builds fixture projects and targets for the JVM build system tests. */
internal object JvmRunFixtures {
    fun write(root: Path, relative: String, content: String = ""): Path {
        val file = root.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, content)
        return file
    }

    fun executable(root: Path, relative: String): Path = write(root, relative, "#!/bin/sh\n").also { it.toFile().setExecutable(true) }

    fun target(
        file: Path,
        kind: RunTargetKind,
        qualifiedName: String,
        member: String? = null,
        nested: Boolean = false,
        springBoot: Boolean = false,
    ): RunTarget = RunTarget(
        kind = kind,
        file = file,
        language = requireNotNull(CodeLanguage.fromPath(file)),
        displayName = qualifiedName.substringAfterLast('.') + member?.let { ".$it" }.orEmpty(),
        qualifiedName = qualifiedName,
        member = member,
        range = 0..1,
        nameOffset = 0,
        extras = JvmTargetExtras(qualifiedName.substringBefore('$'), nested, springBoot),
    )

    fun folderTarget(directory: Path, qualifiedName: String = "", language: CodeLanguage = CodeLanguage.JAVA): RunTarget = RunTarget(
        kind = RunTargetKind.TEST_DIRECTORY,
        file = directory,
        language = language,
        displayName = qualifiedName.substringAfterLast('.').ifEmpty { directory.fileName.toString() },
        qualifiedName = qualifiedName,
        range = IntRange.EMPTY,
        nameOffset = 0,
    )

    fun RunPlanResult.ready(): RunPlan = (this as? RunPlanResult.Ready)?.plan ?: error("Expected a plan, got $this")

    fun RunPlanResult.reason(): RunUnavailable = (this as? RunPlanResult.Unavailable)?.reason ?: error("Expected unavailable, got $this")
}
