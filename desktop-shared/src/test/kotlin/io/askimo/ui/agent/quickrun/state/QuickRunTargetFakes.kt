/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.state

import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.DebugAdapter
import io.askimo.core.debug.DebugSession
import io.askimo.core.debug.DebugSourceResolver
import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.BuildProject
import io.askimo.core.run.BuildSystem
import io.askimo.core.run.RunMode
import io.askimo.core.run.RunPlan
import io.askimo.core.run.RunPlanResult
import io.askimo.core.run.RunService
import io.askimo.core.run.RunSupportFactory
import io.askimo.core.run.RunTarget
import io.askimo.core.run.RunTargetDetector
import io.askimo.core.run.RunUnavailable
import io.askimo.core.run.ShellSyntax
import io.askimo.core.run.jvm.JvmRunTargetDetector
import io.askimo.core.run.runPlanKey
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * JVM detection with a stand-in Gradle build that runs `sleep 30`, or says why it can't. A debug plan runs the same
 * command and carries its port; no debugger attaches, since the adapter is never asked for.
 */
internal class FakeRunSupport(private val canDebug: Boolean = true) : RunSupportFactory {
    @Volatile
    var unavailable: RunUnavailable? = null

    override val id = "fake-jvm"
    override val languages = setOf(CodeLanguage.JAVA)
    override val messageKeys = emptySet<String>()
    override val debugLanguages = if (canDebug) languages else emptySet()

    override fun createTargetDetector(): RunTargetDetector = JvmRunTargetDetector()

    override fun createDebugAdapter(): DebugAdapter? = if (canDebug) {
        object : DebugAdapter {
            override fun attach(port: Int, sources: DebugSourceResolver, breakpoints: StateFlow<List<Breakpoint>>): DebugSession = error("The fake run support doesn't attach.")
        }
    } else {
        null
    }

    override fun createBuildSystems(): List<BuildSystem> = listOf(
        object : BuildSystem {
            override val id = "gradle"
            override val displayName = "Gradle"

            override fun locate(file: Path): BuildProject? = generateSequence(file.parent) { it.parent }
                .firstOrNull { Files.exists(it.resolve("build.gradle")) }
                ?.let { BuildProject(id, it, it) }

            override fun plan(target: RunTarget, project: BuildProject, mode: RunMode): RunPlanResult = unavailable
                ?.let { RunPlanResult.Unavailable(it) }
                ?: RunPlanResult.Ready(
                    RunPlan(
                        key = runPlanKey(project, target, mode),
                        name = target.displayName,
                        steps = listOf(listOf("sleep", "30")),
                        workingDirectory = project.root,
                        buildSystemId = id,
                        debugPort = (mode as? RunMode.Debug)?.port,
                    ),
                )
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

internal const val FAKE_DEBUG_PORT = 45_678

internal fun fakeTargetPlanner(
    runSupport: FakeRunSupport = FakeRunSupport(),
    documents: FakeTargetDocuments = FakeTargetDocuments(),
    debugPort: () -> Int = { FAKE_DEBUG_PORT },
): QuickRunTargetPlanner = QuickRunTargetPlanner(RunService(listOf(runSupport)), documents, shellSyntax = { ShellSyntax.POSIX }, debugPort = debugPort)

/** Writes `src/test/java/demo/AppTest.java` under [root], and a `build.gradle`, and returns the `demo` folder. */
internal fun writeJavaTestFolder(root: File): File {
    Files.writeString(root.toPath().resolve("build.gradle"), "")
    val test = root.toPath().resolve("src/test/java/demo/AppTest.java")
    Files.createDirectories(test.parent)
    Files.writeString(test, "package demo;\n\npublic class AppTest {\n}\n")
    return test.parent.toFile()
}

/** Writes `src/main/java/demo/App.java` with a main under [root], and a `build.gradle` when [withBuild]. */
internal fun writeJavaApp(root: File, withBuild: Boolean = true): File {
    if (withBuild) Files.writeString(root.toPath().resolve("build.gradle"), "")
    val app = root.toPath().resolve("src/main/java/demo/App.java")
    Files.createDirectories(app.parent)
    Files.writeString(app, "package demo;\n\npublic class App {\n    public static void main(String[] args) {\n    }\n}\n")
    return app.toFile()
}
