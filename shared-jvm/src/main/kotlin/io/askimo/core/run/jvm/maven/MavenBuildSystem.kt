/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm.maven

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
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Runs JVM targets with Maven, through the wrapper when the build has one. Tests run with Surefire's `-Dtest`;
 * mains with `spring-boot:run` when the module uses the Spring Boot plugin, else `exec:java`. In a multi-module
 * build a main needs its module's dependencies installed first, so it runs in two steps.
 */
class MavenBuildSystem(private val isWindows: Boolean) : BuildSystem {
    override val id: String = ID
    override val displayName: String = "Maven"

    override fun locate(file: Path): BuildProject? {
        var module = file.toAbsolutePath().normalize().parent
        while (module != null && !Files.isRegularFile(module.resolve(POM))) module = module.parent
        if (module == null) return null
        var root: Path = module
        while (true) {
            val parent = root.parent ?: break
            val parentPom = parent.resolve(POM)
            if (!Files.isRegularFile(parentPom) || !MODULES.containsMatchIn(parentPom.readText())) break
            root = parent
        }
        return BuildProject(ID, root, module)
    }

    override fun plan(target: RunTarget, project: BuildProject, mode: RunMode): RunPlanResult {
        val fileName = target.file.fileName.toString()
        val isFolder = target.kind == RunTargetKind.TEST_DIRECTORY
        val minDepth = if (isFolder) MIN_FOLDER_DEPTH else MIN_SOURCE_DEPTH
        val relative = project.module.relativize(target.file.toAbsolutePath().normalize())
        val sourceSet = relative.takeIf { it.nameCount >= minDepth && it.getName(0).toString() == "src" }?.getName(1)?.toString()
        if (sourceSet != MAIN && sourceSet != TEST) return unavailable(JvmRunMessages.UNKNOWN_SOURCE_SET, fileName)
        val modulePath = project.root.relativize(project.module).joinToString("/") { it.name }
        val steps = when {
            target.kind == RunTargetKind.APPLICATION -> mainSteps(target, project, modulePath, sourceSet, mode)
            sourceSet == MAIN -> return unavailable(JvmRunMessages.TESTS_IN_MAIN, fileName)
            isFolder -> folderTestSteps(target, modulePath, mode)
            else -> listOf(testArguments(target, modulePath, mode))
        }
        val launcher = launcher(project.root)
        return RunPlanResult.Ready(
            RunPlan(
                key = runPlanKey(project, target, mode),
                name = target.displayName,
                steps = steps.map { launcher + it },
                workingDirectory = project.root,
                buildSystemId = ID,
                debugPort = (mode as? RunMode.Debug)?.port,
            ),
        )
    }

    private fun testArguments(target: RunTarget, modulePath: String, mode: RunMode): List<String> {
        val extras = target.extras as? JvmTargetExtras
        // Surefire selects top-level classes only, so a nested class runs with its outer class.
        val className = extras?.takeIf { it.isNested }?.topLevelClass ?: target.qualifiedName
        val method = target.member?.takeIf { extras?.isNested != true }
        val filter = className + method?.let { "#" + it.replace(UNSAFE_TEST_NAME, "*") }.orEmpty()
        return projectArguments(modulePath, alsoMake = true) + surefireArguments(filter, mode)
    }

    /**
     * `-Dtest=pkg.**` selects the package and its sub-packages; no filter runs the whole module. In a multi-module
     * build the module's dependencies are installed first rather than built with `-am test`, which would also run
     * their tests, since such a filter can match them too.
     */
    private fun folderTestSteps(target: RunTarget, modulePath: String, mode: RunMode): List<List<String>> {
        val filter = target.qualifiedName.takeIf { it.isNotEmpty() }?.let { "$it.**" }
        val test = surefireArguments(filter, mode)
        if (modulePath.isEmpty()) return listOf(test)
        return listOf(
            projectArguments(modulePath, alsoMake = true) + listOf("install", "-DskipTests"),
            projectArguments(modulePath, alsoMake = false) + test,
        )
    }

    private fun surefireArguments(filter: String?, mode: RunMode): List<String> = listOf("test") +
        listOfNotNull(filter?.let { "-Dtest=$it" }) +
        listOf("-Dsurefire.failIfNoSpecifiedTests=false", "-DfailIfNoTests=false") +
        if (mode is RunMode.Debug) listOf("-Dmaven.surefire.debug=${mode.jvmAgentOption}") else emptyList()

    private fun mainSteps(target: RunTarget, project: BuildProject, modulePath: String, sourceSet: String, mode: RunMode): List<List<String>> {
        val isTest = sourceSet == TEST
        val isBoot = (target.extras as? JvmTargetExtras)?.isSpringBootApplication == true &&
            SPRING_BOOT_PLUGIN.containsMatchIn(project.module.resolve(POM).readText())
        val runGoal = when {
            isBoot -> buildList {
                add("spring-boot:run")
                add("-Dspring-boot.run.main-class=${target.qualifiedName}")
                if (isTest) add("-Dspring-boot.run.useTestClasspath=true")
                if (mode is RunMode.Debug) add("-Dspring-boot.run.jvmArguments=${mode.jvmAgentOption}")
            }

            // exec:java runs the main inside Maven's own JVM, which a debugger can't tell from the program.
            mode is RunMode.Debug -> listOf(
                "exec:exec",
                "-Dexec.executable=java",
                "-Dexec.args=${mode.jvmAgentOption} -classpath %classpath ${target.qualifiedName}",
            ) + if (isTest) listOf("-Dexec.classpathScope=test") else emptyList()

            else -> listOf("exec:java", "-Dexec.mainClass=${target.qualifiedName}") +
                if (isTest) listOf("-Dexec.classpathScope=test") else emptyList()
        }
        if (modulePath.isNotEmpty()) {
            return listOf(
                projectArguments(modulePath, alsoMake = true) + listOf("install", "-DskipTests"),
                projectArguments(modulePath, alsoMake = false) + runGoal,
            )
        }
        // spring-boot:run compiles the project itself.
        val compile = when {
            isBoot -> emptyList()
            isTest -> listOf("test-compile")
            else -> listOf("compile")
        }
        return listOf(compile + runGoal)
    }

    private fun projectArguments(modulePath: String, alsoMake: Boolean): List<String> = when {
        modulePath.isEmpty() -> emptyList()
        alsoMake -> listOf("-pl", modulePath, "-am")
        else -> listOf("-pl", modulePath)
    }

    private fun launcher(root: Path): List<String> {
        val wrapper = root.resolve("mvnw")
        return when {
            isWindows -> if (Files.isRegularFile(root.resolve("mvnw.cmd"))) listOf(".\\mvnw.cmd") else listOf("mvn")
            Files.isRegularFile(wrapper) && Files.isExecutable(wrapper) -> listOf("./mvnw")
            Files.isRegularFile(wrapper) -> listOf("sh", "./mvnw")
            else -> listOf("mvn")
        }
    }

    private fun unavailable(key: String, vararg args: String): RunPlanResult = RunPlanResult.Unavailable(RunUnavailable(key, args.toList()))

    companion object {
        const val ID = "maven"
        private const val POM = "pom.xml"
        private const val MAIN = "main"
        private const val TEST = "test"

        /** `src`, the source set and at least one more part: `src/main/java/App.java`. */
        private const val MIN_SOURCE_DEPTH = 3

        /** `src` and the source set: `src/test`, a whole test source set. */
        private const val MIN_FOLDER_DEPTH = 2

        private val MODULES = Regex("<modules>")
        private val SPRING_BOOT_PLUGIN = Regex("<artifactId>\\s*spring-boot-maven-plugin\\s*</artifactId>")
        private val UNSAFE_TEST_NAME = Regex("[^A-Za-z0-9_$]")
    }
}
