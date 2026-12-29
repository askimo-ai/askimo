/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm.gradle

import io.askimo.core.run.BuildProject
import io.askimo.core.run.BuildSystem
import io.askimo.core.run.RunMode
import io.askimo.core.run.RunPlan
import io.askimo.core.run.RunPlanResult
import io.askimo.core.run.RunTarget
import io.askimo.core.run.RunTargetKind
import io.askimo.core.run.RunUnavailable
import io.askimo.core.run.jvm.JvmRunMessages
import io.askimo.core.run.jvm.JvmTargetExtras
import io.askimo.core.run.runPlanKey
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Runs JVM targets with Gradle, through the wrapper when the build has one. Tests run with the source set's
 * test task and `--tests`; mains with `bootRun`, the `application` plugin's `run` when it already runs that
 * class, or else `askimoRun` from [GradleInitScript]. Plain JVM, Kotlin Multiplatform JVM targets and Android
 * unit tests are supported. The module kind comes from the file's source set folder, the module's `src/` folders
 * and the plugin ids in its build file; when that guess is wrong, Gradle names the missing task in the run's output.
 */
class GradleBuildSystem(
    private val initScript: GradleInitScript,
    private val isWindows: Boolean,
) : BuildSystem {
    override val id: String = ID
    override val displayName: String = "Gradle"

    /** What [plan] needs to know about the module holding the target's file. */
    private class Module(
        val projectPath: String,
        val sourceSet: String,
        val buildText: String,
        val sourceSetDirectories: List<String>,
        val isMultiplatform: Boolean,
        val isAndroid: Boolean,
    ) {
        fun task(name: String): String = if (projectPath == ":") ":$name" else "$projectPath:$name"
    }

    private sealed interface Choice {
        data class Arguments(val values: List<String>) : Choice

        data class Blocked(val reason: RunUnavailable) : Choice
    }

    override fun locate(file: Path): BuildProject? {
        var module: Path? = null
        var directory = file.toAbsolutePath().normalize().parent
        while (directory != null) {
            if (module == null && BUILD_FILES.any { Files.isRegularFile(directory.resolve(it)) }) module = directory
            if (SETTINGS_FILES.any { Files.isRegularFile(directory.resolve(it)) }) return BuildProject(ID, directory, module ?: directory)
            directory = directory.parent
        }
        return module?.let { BuildProject(ID, it, it) }
    }

    override fun plan(target: RunTarget, project: BuildProject, mode: RunMode): RunPlanResult {
        val fileName = target.file.fileName.toString()
        val minDepth = if (target.kind == RunTargetKind.TEST_DIRECTORY) MIN_FOLDER_DEPTH else MIN_SOURCE_DEPTH
        val module = readModule(target.file, project, minDepth)
            ?: return RunPlanResult.Unavailable(RunUnavailable(JvmRunMessages.UNKNOWN_SOURCE_SET, listOf(fileName)))
        val choice = if (target.kind == RunTargetKind.APPLICATION) {
            mainArguments(target, module, fileName, mode)
        } else {
            testArguments(target, module, fileName, mode)
        }
        return when (choice) {
            is Choice.Blocked -> RunPlanResult.Unavailable(choice.reason)

            is Choice.Arguments -> RunPlanResult.Ready(
                RunPlan(
                    key = runPlanKey(project, target, mode),
                    name = target.displayName,
                    steps = listOf(launcher(project.root) + choice.values),
                    workingDirectory = project.root,
                    buildSystemId = ID,
                    debugPort = (mode as? RunMode.Debug)?.port,
                ),
            )
        }
    }

    private fun readModule(file: Path, project: BuildProject, minDepth: Int): Module? {
        val relative = project.module.relativize(file.toAbsolutePath().normalize())
        if (relative.nameCount < minDepth || relative.getName(0).toString() != "src") return null
        val buildText = BUILD_FILES.map { project.module.resolve(it) }.firstOrNull { Files.isRegularFile(it) }?.readText().orEmpty()
        val sourceRoot = project.module.resolve("src")
        val sourceSetDirectories = if (sourceRoot.isDirectory()) {
            sourceRoot.listDirectoryEntries().filter { it.isDirectory() }.map { it.name }.sorted()
        } else {
            emptyList()
        }
        val modulePath = project.root.relativize(project.module).joinToString(":") { it.name }.takeIf { it.isNotEmpty() }
        val sourceSet = relative.getName(1).toString()
        return Module(
            projectPath = modulePath?.let { ":$it" } ?: ":",
            sourceSet = sourceSet,
            buildText = buildText,
            sourceSetDirectories = sourceSetDirectories,
            isMultiplatform = sourceSet !in JAVA_SOURCE_SETS &&
                (COMMON_SOURCE_SETS.any { it in sourceSetDirectories } || KOTLIN_MULTIPLATFORM_PLUGIN.containsMatchIn(buildText)),
            isAndroid = ANDROID_PLUGIN.containsMatchIn(buildText) || Files.isRegularFile(sourceRoot.resolve("main").resolve("AndroidManifest.xml")),
        )
    }

    private fun testArguments(target: RunTarget, module: Module, fileName: String, mode: RunMode): Choice {
        val task = when {
            module.isMultiplatform -> multiplatformTestTask(module, fileName)
            module.isAndroid -> androidTestTask(module, fileName)
            module.sourceSet == "main" -> blocked(JvmRunMessages.TESTS_IN_MAIN, fileName)
            else -> Choice.Arguments(listOf(module.sourceSet))
        }
        if (task !is Choice.Arguments) return task
        val taskName = task.values.single()
        return Choice.Arguments(
            listOf(
                "-I",
                initScript.ensure().toString(),
                "-Paskimo.run.testLogging=true",
            ) + testDebugProperties(module, mode) + listOf(
                module.task("clean" + taskName.replaceFirstChar { it.uppercaseChar() }),
                module.task(taskName),
            ) + testFilter(target)?.let { listOf("--tests", it) }.orEmpty(),
        )
    }

    /** The `--tests` pattern; null runs the whole test task, as for a whole test source set. */
    private fun testFilter(target: RunTarget): String? = when (target.kind) {
        RunTargetKind.TEST_DIRECTORY -> target.qualifiedName.takeIf { it.isNotEmpty() }?.let { "$it.*" }

        RunTargetKind.APPLICATION, RunTargetKind.TEST_CLASS, RunTargetKind.TEST_METHOD ->
            target.qualifiedName + target.member?.let { ".${testNamePattern(it)}" }.orEmpty()
    }

    /** In debug mode the init script must know the module, so that only its test JVM waits for the debugger. */
    private fun testDebugProperties(module: Module, mode: RunMode): List<String> = when (mode) {
        RunMode.Run -> emptyList()
        is RunMode.Debug -> listOf("-Paskimo.run.project=${module.projectPath}") + debugPortProperty(mode)
    }

    private fun debugPortProperty(mode: RunMode): List<String> = when (mode) {
        RunMode.Run -> emptyList()
        is RunMode.Debug -> listOf("-Paskimo.run.debugPort=${mode.port}")
    }

    private fun multiplatformTestTask(module: Module, fileName: String): Choice {
        val sourceSet = module.sourceSet
        if (!sourceSet.endsWith("Test")) return blocked(JvmRunMessages.TESTS_IN_MAIN, fileName)
        val targetName = sourceSet.removeSuffix("Test")
        return when {
            targetName == "common" -> Choice.Arguments(listOf("${jvmTarget(module)}Test"))
            targetName == "androidUnit" -> Choice.Arguments(listOf(ANDROID_DEBUG_UNIT_TEST))
            targetName.startsWith("android") -> blocked(JvmRunMessages.ANDROID_TEST, sourceSet)
            isNonJvmTarget(targetName) -> blocked(JvmRunMessages.NON_JVM_TESTS, sourceSet)
            else -> Choice.Arguments(listOf(sourceSet))
        }
    }

    private fun androidTestTask(module: Module, fileName: String): Choice {
        val sourceSet = module.sourceSet
        return when {
            sourceSet == "test" -> Choice.Arguments(listOf(ANDROID_DEBUG_UNIT_TEST))
            sourceSet.startsWith("androidTest") -> blocked(JvmRunMessages.ANDROID_TEST, sourceSet)
            sourceSet.startsWith("test") -> Choice.Arguments(listOf("${sourceSet}UnitTest"))
            else -> blocked(JvmRunMessages.TESTS_IN_MAIN, fileName)
        }
    }

    private fun mainArguments(target: RunTarget, module: Module, fileName: String, mode: RunMode): Choice {
        val common = listOf("-I", initScript.ensure().toString(), "-Paskimo.run.project=${module.projectPath}") + debugPortProperty(mode)
        val isBootApplication = (target.extras as? JvmTargetExtras)?.isSpringBootApplication == true
        return when {
            module.isMultiplatform -> multiplatformMainArguments(target, module)?.let { Choice.Arguments(common + it) }
                ?: multiplatformMainBlocked(module, fileName)

            module.isAndroid -> blocked(JvmRunMessages.ANDROID_APP)

            module.sourceSet == "main" && isBootApplication && SPRING_BOOT_PLUGIN.containsMatchIn(module.buildText) ->
                Choice.Arguments(common + module.task("bootRun"))

            module.sourceSet == "main" && runsWithApplicationPlugin(target, module) -> Choice.Arguments(common + module.task("run"))

            else -> Choice.Arguments(
                common + listOf(
                    module.task(ASKIMO_RUN),
                    "-Paskimo.run.mainClass=${target.qualifiedName}",
                    "-Paskimo.run.sourceSet=${module.sourceSet}",
                ),
            )
        }
    }

    private fun runsWithApplicationPlugin(target: RunTarget, module: Module): Boolean = APPLICATION_PLUGIN.containsMatchIn(module.buildText) &&
        CONFIGURED_MAIN_CLASS.findAll(module.buildText).any { it.groupValues[1] == target.qualifiedName }

    /** The arguments that run a main in a Multiplatform JVM target, or null when [multiplatformMainBlocked] applies. */
    private fun multiplatformMainArguments(target: RunTarget, module: Module): List<String>? {
        val (targetName, compilation) = multiplatformCompilation(module.sourceSet) ?: return null
        val jvmTarget = when {
            targetName == "common" -> jvmTarget(module)
            targetName.startsWith("android") || isNonJvmTarget(targetName) -> null
            else -> targetName
        } ?: return null
        return listOf(
            module.task(ASKIMO_RUN),
            "-Paskimo.run.mainClass=${target.qualifiedName}",
            "-Paskimo.run.kmpTarget=$jvmTarget",
            "-Paskimo.run.compilation=$compilation",
        )
    }

    private fun multiplatformMainBlocked(module: Module, fileName: String): Choice {
        val (targetName, _) = multiplatformCompilation(module.sourceSet) ?: return blocked(JvmRunMessages.UNKNOWN_SOURCE_SET, fileName)
        return if (targetName.startsWith("android")) {
            blocked(JvmRunMessages.ANDROID_APP)
        } else {
            blocked(JvmRunMessages.NON_JVM_MAIN, module.sourceSet)
        }
    }

    /** `jvmMain` is the `main` compilation of target `jvm`; `jvmTest` its `test` compilation. */
    private fun multiplatformCompilation(sourceSet: String): Pair<String, String>? = when {
        sourceSet.endsWith("Main") -> sourceSet.removeSuffix("Main") to "main"
        sourceSet.endsWith("Test") -> sourceSet.removeSuffix("Test") to "test"
        else -> null
    }

    /**
     * The JVM target that runs code from `common` source sets: one with its own folder under `src/` (`desktopMain`),
     * else `jvm`, the name `jvm()` gives it. If the build has no such target, Gradle says so in the run's output.
     */
    private fun jvmTarget(module: Module): String {
        val targets = module.sourceSetDirectories
            .mapNotNull { multiplatformCompilation(it)?.first }
            .filter { it != "common" && !it.startsWith("android") && !isNonJvmTarget(it) }
            .distinct()
        return PREFERRED_JVM_TARGETS.firstOrNull { it in targets } ?: targets.minOrNull() ?: PREFERRED_JVM_TARGETS.first()
    }

    private fun isNonJvmTarget(targetName: String): Boolean {
        val lower = targetName.lowercase()
        return NON_JVM_TARGET_PREFIXES.any { lower.startsWith(it) }
    }

    private fun launcher(root: Path): List<String> {
        val wrapper = root.resolve("gradlew")
        return when {
            isWindows -> if (Files.isRegularFile(root.resolve("gradlew.bat"))) listOf(".\\gradlew.bat") else listOf("gradle")
            Files.isRegularFile(wrapper) && Files.isExecutable(wrapper) -> listOf("./gradlew")
            Files.isRegularFile(wrapper) -> listOf("sh", "./gradlew")
            else -> listOf("gradle")
        }
    }

    private fun blocked(key: String, vararg args: String): Choice = Choice.Blocked(RunUnavailable(key, args.toList()))

    companion object {
        const val ID = "gradle"
        const val ASKIMO_RUN = "askimoRun"
        private const val ANDROID_DEBUG_UNIT_TEST = "testDebugUnitTest"

        /** `src`, the source set and at least one more part: `src/main/App.kt`. */
        private const val MIN_SOURCE_DEPTH = 3

        /** `src` and the source set: `src/test`, a whole test source set. */
        private const val MIN_FOLDER_DEPTH = 2

        private val BUILD_FILES = listOf("build.gradle.kts", "build.gradle")
        private val SETTINGS_FILES = listOf("settings.gradle.kts", "settings.gradle")
        private val PREFERRED_JVM_TARGETS = listOf("jvm", "desktop")
        private val NON_JVM_TARGET_PREFIXES = listOf(
            "common", "native", "apple", "ios", "macos", "tvos", "watchos", "linux", "mingw", "js", "wasm",
            "androidnative", "posix", "darwin", "unix", "web",
        )

        /** Kotlin Multiplatform has no `main` or `test` source set, so files there are plain JVM or Android code. */
        private val JAVA_SOURCE_SETS = setOf("main", "test")
        private val COMMON_SOURCE_SETS = listOf("commonMain", "commonTest")

        /**
         * The Kotlin Multiplatform plugin by id, `kotlin("multiplatform")` or a catalog alias such as
         * `libs.plugins.kotlinMultiplatform`; not Compose Multiplatform (`libs.plugins.compose.multiplatform`).
         */
        private val KOTLIN_MULTIPLATFORM_PLUGIN = Regex("""(?i)kotlin[.\-_]?multiplatform|kotlin\(\s*["']multiplatform["']\s*\)""")

        /** An Android plugin by id or catalog alias, or the `android { }` block; not a dependency on `com.android.tools`. */
        private val ANDROID_PLUGIN = Regex(
            """(?im)com\.android\.(application|library|test|dynamic-feature)\b|plugins\.android[.\-_]?(application|library|test|dynamic[.\-_]?feature)\b|^\s*android\s*\{""",
        )
        private val SPRING_BOOT_PLUGIN = Regex("""org\.springframework\.boot["']|libs\.plugins\.spring[\w.]*boot""", RegexOption.IGNORE_CASE)
        private val APPLICATION_PLUGIN = Regex("""\bapplication\b""")
        private val CONFIGURED_MAIN_CLASS = Regex("""mainClass(?:Name)?\s*(?:\.set\s*\(\s*|=\s*|\(\s*|\s+)["']([\w.$]+)["']""")
        private val UNSAFE_TEST_NAME = Regex("[^A-Za-z0-9_$]")

        /** A `--tests` pattern for a method name; characters the filter can't hold become `*`. */
        fun testNamePattern(name: String): String = name.replace(UNSAFE_TEST_NAME, "*")
    }
}
