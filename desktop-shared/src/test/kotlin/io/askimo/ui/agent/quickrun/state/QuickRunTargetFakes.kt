/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.state

import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.BuildProject
import io.askimo.core.run.BuildSystem
import io.askimo.core.run.RunPlan
import io.askimo.core.run.RunPlanResult
import io.askimo.core.run.RunService
import io.askimo.core.run.RunSupportFactory
import io.askimo.core.run.RunTarget
import io.askimo.core.run.RunTargetDetector
import io.askimo.core.run.RunUnavailable
import io.askimo.core.run.ShellSyntax
import io.askimo.core.run.jvm.JvmRunTargetDetector
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** JVM detection with a stand-in Gradle build that runs `sleep 30`, or says why it can't. */
internal class FakeRunSupport : RunSupportFactory {
    @Volatile
    var unavailable: RunUnavailable? = null

    override val id = "fake-jvm"
    override val languages = setOf(CodeLanguage.JAVA)
    override val messageKeys = emptySet<String>()

    override fun createTargetDetector(): RunTargetDetector = JvmRunTargetDetector()

    override fun createBuildSystems(): List<BuildSystem> = listOf(
        object : BuildSystem {
            override val id = "gradle"
            override val displayName = "Gradle"

            override fun locate(file: Path): BuildProject? = generateSequence(file.parent) { it.parent }
                .firstOrNull { Files.exists(it.resolve("build.gradle")) }
                ?.let { BuildProject(id, it, it) }

            override fun plan(target: RunTarget, project: BuildProject): RunPlanResult = unavailable
                ?.let { RunPlanResult.Unavailable(it) }
                ?: RunPlanResult.Ready(RunPlan(target.qualifiedName, target.displayName, listOf(listOf("sleep", "30")), project.root, id))
        },
    )
}

/** Editor buffers by path; saving reports [unsaved] and leaves the disk alone. */
internal class FakeTargetDocuments : QuickRunTargetDocuments {
    val buffers = ConcurrentHashMap<String, String>()

    @Volatile
    var unsaved: List<Path> = emptyList()

    override fun currentText(file: File): String? = buffers[file.path] ?: diskText(file)

    override fun diskText(file: File): String? = try {
        file.readText()
    } catch (_: IOException) {
        null
    }

    override suspend fun saveDirty(root: Path): List<Path> = unsaved
}

internal fun fakeTargetPlanner(
    runSupport: FakeRunSupport = FakeRunSupport(),
    documents: FakeTargetDocuments = FakeTargetDocuments(),
): QuickRunTargetPlanner = QuickRunTargetPlanner(RunService(listOf(runSupport)), documents, shellSyntax = { ShellSyntax.POSIX })

/** Writes `src/main/java/demo/App.java` with a main under [root], and a `build.gradle` when [withBuild]. */
internal fun writeJavaApp(root: File, withBuild: Boolean = true): File {
    if (withBuild) Files.writeString(root.toPath().resolve("build.gradle"), "")
    val app = root.toPath().resolve("src/main/java/demo/App.java")
    Files.createDirectories(app.parent)
    Files.writeString(app, "package demo;\n\npublic class App {\n    public static void main(String[] args) {\n    }\n}\n")
    return app.toFile()
}
