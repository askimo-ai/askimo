/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

import io.askimo.core.run.BuildProject
import io.askimo.core.run.RunMode
import io.askimo.core.run.RunPlan
import io.askimo.core.run.RunTargetKind
import io.askimo.core.run.RunUnavailable
import io.askimo.core.run.jvm.JvmRunFixtures.executable
import io.askimo.core.run.jvm.JvmRunFixtures.folderTarget
import io.askimo.core.run.jvm.JvmRunFixtures.ready
import io.askimo.core.run.jvm.JvmRunFixtures.reason
import io.askimo.core.run.jvm.JvmRunFixtures.target
import io.askimo.core.run.jvm.JvmRunFixtures.write
import io.askimo.core.run.jvm.gradle.GradleBuildSystem
import io.askimo.core.run.jvm.gradle.GradleInitScript
import io.askimo.core.util.ProcessBuilderExt
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GradleBuildSystemTest {
    private companion object {
        const val DEBUG_PORT = 50123
    }

    @TempDir
    lateinit var tmp: Path

    private val root: Path get() = tmp.resolve("project")
    private val initScript: Path get() = tmp.resolve("init").resolve(GradleInitScript.FILE_NAME)

    private fun gradle(isWindows: Boolean = false) = GradleBuildSystem(GradleInitScript { tmp.resolve("init") }, isWindows)

    private fun multiModule(module: String, buildFile: String = "plugins { kotlin(\"jvm\") }"): Path {
        write(root, "settings.gradle.kts", "include(\"$module\")")
        executable(root, "gradlew")
        write(root, "$module/build.gradle.kts", buildFile)
        return root.resolve(module)
    }

    private fun steps(file: Path, kind: RunTargetKind, qualifiedName: String, member: String? = null, springBoot: Boolean = false): List<String> {
        val gradle = gradle()
        val project = requireNotNull(gradle.locate(file))
        return gradle.plan(target(file, kind, qualifiedName, member, springBoot = springBoot), project).ready().steps.single()
    }

    private fun reason(file: Path, kind: RunTargetKind, qualifiedName: String = "com.acme.X"): RunUnavailable {
        val gradle = gradle()
        return gradle.plan(target(file, kind, qualifiedName), requireNotNull(gradle.locate(file))).reason()
    }

    private fun folderSteps(directory: Path, packageName: String): List<String> {
        val gradle = gradle()
        return gradle.plan(folderTarget(directory, packageName), requireNotNull(gradle.locate(directory))).ready().steps.single()
    }

    @Test
    fun `locates the build from the nearest build file and the settings above it`() {
        val module = multiModule("libs/core")
        val file = write(module, "src/main/kotlin/com/acme/App.kt")
        assertEquals(BuildProject("gradle", root, module), gradle().locate(file))
    }

    @Test
    fun `treats a build without settings as a single project`() {
        write(root, "build.gradle", "")
        val file = write(root, "src/main/java/App.java")
        assertEquals(BuildProject("gradle", root, root), gradle().locate(file))
        assertNull(gradle().locate(write(tmp, "loose/App.java")))
    }

    @Test
    fun `runs a test class and method with the wrapper, forcing a rerun`() {
        val file = write(multiModule("app"), "src/test/kotlin/com/acme/FooTest.kt")
        val prefix = listOf("./gradlew", "-I", initScript.toString(), "-Paskimo.run.testLogging=true", ":app:cleanTest", ":app:test", "--tests")
        assertEquals(prefix + "com.acme.FooTest", steps(file, RunTargetKind.TEST_CLASS, "com.acme.FooTest"))
        assertEquals(prefix + "com.acme.FooTest\$Inner.adds*numbers", steps(file, RunTargetKind.TEST_METHOD, "com.acme.FooTest\$Inner", "adds numbers"))
        assertTrue(Files.isRegularFile(initScript))
    }

    @Test
    fun `uses root task paths and falls back to sh or gradle without an executable wrapper`() {
        write(root, "settings.gradle", "")
        write(root, "build.gradle", "")
        val file = write(root, "src/integrationTest/java/FooIT.java")
        val isWindows = ProcessBuilderExt.isWindows()
        val gradle = gradle(isWindows)
        val project = requireNotNull(gradle.locate(file))
        val test = target(file, RunTargetKind.TEST_CLASS, "FooIT")
        val arguments = listOf("-I", initScript.toString(), "-Paskimo.run.testLogging=true", ":cleanIntegrationTest", ":integrationTest", "--tests", "FooIT")
        fun command() = gradle.plan(test, project).ready().steps.single()

        assertEquals(listOf("gradle") + arguments, command())
        write(root, "gradlew", "")
        val launcher = if (isWindows) listOf("gradle") else listOf("sh", "./gradlew")
        assertEquals(launcher + arguments, command())
    }

    @Test
    fun `uses gradlew bat on Windows`() {
        val file = write(multiModule("app"), "src/test/java/FooTest.java")
        write(root, "gradlew.bat")
        val gradle = gradle(isWindows = true)
        val plan = gradle.plan(target(file, RunTargetKind.TEST_CLASS, "FooTest"), requireNotNull(gradle.locate(file))).ready()
        assertEquals(".\\gradlew.bat", plan.steps.single().first())
        assertEquals(root, plan.workingDirectory)
    }

    @Test
    fun `runs a main with askimoRun from its source set`() {
        val file = write(multiModule("app"), "src/main/kotlin/com/acme/App.kt")
        assertEquals(
            listOf("./gradlew", "-I", initScript.toString(), "-Paskimo.run.project=:app", ":app:askimoRun", "-Paskimo.run.mainClass=com.acme.AppKt", "-Paskimo.run.sourceSet=main"),
            steps(file, RunTargetKind.APPLICATION, "com.acme.AppKt"),
        )
    }

    @Test
    fun `uses the application plugin's run when it already runs that class`() {
        val module = multiModule("app", "plugins { application }\napplication {\n    mainClass.set(\"com.acme.AppKt\")\n}\n")
        val file = write(module, "src/main/kotlin/com/acme/App.kt")
        assertEquals(":app:run", steps(file, RunTargetKind.APPLICATION, "com.acme.AppKt").last())
        assertEquals(":app:askimoRun", steps(file, RunTargetKind.APPLICATION, "com.acme.OtherKt")[4])
    }

    @Test
    fun `uses bootRun for a Spring Boot application`() {
        val module = multiModule("api", "plugins {\n    id(\"org.springframework.boot\") version \"3.5.0\"\n}\n")
        val file = write(module, "src/main/kotlin/com/acme/Api.kt")
        assertEquals(":api:bootRun", steps(file, RunTargetKind.APPLICATION, "com.acme.ApiKt", springBoot = true).last())
        assertEquals(":api:askimoRun", steps(file, RunTargetKind.APPLICATION, "com.acme.ToolKt", springBoot = false)[4])
    }

    @Test
    fun `refuses tests in main and files outside a source set`() {
        val module = multiModule("app")
        assertEquals(RunUnavailable(JvmRunMessages.TESTS_IN_MAIN, listOf("FooTest.kt")), reason(write(module, "src/main/kotlin/FooTest.kt"), RunTargetKind.TEST_CLASS))
        assertEquals(RunUnavailable(JvmRunMessages.UNKNOWN_SOURCE_SET, listOf("Foo.kt")), reason(write(module, "scripts/Foo.kt"), RunTargetKind.APPLICATION))
    }

    @Test
    fun `runs Kotlin Multiplatform tests with their JVM target's task`() {
        val module = multiModule("shared", "plugins { kotlin(\"multiplatform\") }")
        listOf("commonMain", "jvmMain", "iosMain").forEach { Files.createDirectories(module.resolve("src/$it")) }
        val jvmTest = steps(write(module, "src/jvmTest/kotlin/FooTest.kt"), RunTargetKind.TEST_CLASS, "FooTest")
        assertEquals(listOf(":shared:cleanJvmTest", ":shared:jvmTest"), jvmTest.subList(4, 6))
        val commonTest = steps(write(module, "src/commonTest/kotlin/FooTest.kt"), RunTargetKind.TEST_CLASS, "FooTest")
        assertEquals(":shared:jvmTest", commonTest[5])
        val androidUnit = steps(write(module, "src/androidUnitTest/kotlin/FooTest.kt"), RunTargetKind.TEST_CLASS, "FooTest")
        assertEquals(":shared:testDebugUnitTest", androidUnit[5])
        assertEquals(RunUnavailable(JvmRunMessages.NON_JVM_TESTS, listOf("iosTest")), reason(write(module, "src/iosTest/kotlin/FooTest.kt"), RunTargetKind.TEST_CLASS))
        assertEquals(RunUnavailable(JvmRunMessages.ANDROID_TEST, listOf("androidInstrumentedTest")), reason(write(module, "src/androidInstrumentedTest/kotlin/FooTest.kt"), RunTargetKind.TEST_CLASS))
    }

    @Test
    fun `picks the desktop target for common code when there is no jvm target`() {
        val module = multiModule("composeApp", "plugins { alias(libs.plugins.kotlinMultiplatform) }")
        listOf("desktopMain", "wasmJsMain", "iosMain").forEach { Files.createDirectories(module.resolve("src/$it")) }
        assertEquals(
            listOf(":composeApp:askimoRun", "-Paskimo.run.mainClass=MainKt", "-Paskimo.run.kmpTarget=desktop", "-Paskimo.run.compilation=main"),
            steps(write(module, "src/commonMain/kotlin/Main.kt"), RunTargetKind.APPLICATION, "MainKt").drop(4),
        )
    }

    @Test
    fun `runs Multiplatform mains from a JVM target's compilation`() {
        val module = multiModule("shared", "kotlin { jvm() }\nplugins { id(\"org.jetbrains.kotlin.multiplatform\") }")
        assertEquals(
            listOf("-Paskimo.run.kmpTarget=jvm", "-Paskimo.run.compilation=test"),
            steps(write(module, "src/jvmTest/kotlin/Tool.kt"), RunTargetKind.APPLICATION, "ToolKt").takeLast(2),
        )
        assertEquals(RunUnavailable(JvmRunMessages.NON_JVM_MAIN, listOf("iosMain")), reason(write(module, "src/iosMain/kotlin/Main.kt"), RunTargetKind.APPLICATION))
        assertEquals(RunUnavailable(JvmRunMessages.ANDROID_APP), reason(write(module, "src/androidMain/kotlin/Main.kt"), RunTargetKind.APPLICATION))
    }

    @Test
    fun `uses the jvm target for common code when no target has its own folder`() {
        val module = multiModule("shared", "plugins { id(\"convention.kmp\") }")
        Files.createDirectories(module.resolve("src/commonMain"))
        assertEquals(":shared:jvmTest", steps(write(module, "src/commonTest/kotlin/FooTest.kt"), RunTargetKind.TEST_CLASS, "FooTest")[5])
        assertEquals("-Paskimo.run.kmpTarget=jvm", steps(write(module, "src/commonMain/kotlin/Main.kt"), RunTargetKind.APPLICATION, "MainKt")[6])
    }

    @Test
    fun `treats src main and test as plain JVM even when the build mentions multiplatform or Android`() {
        val compose = multiModule("desktop-shared", "plugins {\n    alias(libs.plugins.compose.multiplatform)\n    // Kotlin Multiplatform later\n}\n")
        assertEquals(":desktop-shared:test", steps(write(compose, "src/test/kotlin/QuickRunTest.kt"), RunTargetKind.TEST_CLASS, "QuickRunTest")[5])
        assertEquals("-Paskimo.run.sourceSet=main", steps(write(compose, "src/main/kotlin/Main.kt"), RunTargetKind.APPLICATION, "MainKt").last())

        val module = root.resolve("build-logic")
        write(module, "build.gradle.kts", "dependencies {\n    implementation(\"com.android.tools.build:gradle:8.5.0\")\n}\n")
        assertEquals(":build-logic:test", steps(write(module, "src/test/kotlin/PluginTest.kt"), RunTargetKind.TEST_CLASS, "PluginTest")[5])
    }

    @Test
    fun `runs Android unit tests and refuses device-only code`() {
        val module = multiModule("app", "plugins { id(\"com.android.application\") }")
        assertEquals(":app:testDebugUnitTest", steps(write(module, "src/test/java/FooTest.java"), RunTargetKind.TEST_CLASS, "FooTest")[5])
        assertEquals(":app:testReleaseUnitTest", steps(write(module, "src/testRelease/java/FooTest.java"), RunTargetKind.TEST_CLASS, "FooTest")[5])
        assertEquals(RunUnavailable(JvmRunMessages.ANDROID_TEST, listOf("androidTest")), reason(write(module, "src/androidTest/java/FooTest.java"), RunTargetKind.TEST_CLASS))
        assertEquals(RunUnavailable(JvmRunMessages.ANDROID_APP), reason(write(module, "src/main/java/Main.java"), RunTargetKind.APPLICATION))
    }

    @Test
    fun `runs the tests of a package folder and its sub-packages, or a whole source set`() {
        val module = multiModule("app")
        val prefix = listOf("./gradlew", "-I", initScript.toString(), "-Paskimo.run.testLogging=true", ":app:cleanTest", ":app:test")
        val packageFolder = Files.createDirectories(module.resolve("src/test/kotlin/com/acme"))
        assertEquals(prefix + listOf("--tests", "com.acme.*"), folderSteps(packageFolder, "com.acme"))
        assertEquals(prefix, folderSteps(module.resolve("src/test"), ""))
        assertEquals(prefix, folderSteps(Files.createDirectories(module.resolve("src/test/kotlin")), ""))
    }

    @Test
    fun `runs a folder's tests with the source set's own task`() {
        val module = multiModule("shared", "plugins { kotlin(\"multiplatform\") }")
        listOf("commonMain", "jvmMain").forEach { Files.createDirectories(module.resolve("src/$it")) }
        assertEquals(listOf(":shared:cleanJvmTest", ":shared:jvmTest", "--tests", "com.acme.*"), folderSteps(Files.createDirectories(module.resolve("src/jvmTest/kotlin/com/acme")), "com.acme").drop(4))
        assertEquals(listOf(":shared:cleanJvmTest", ":shared:jvmTest"), folderSteps(Files.createDirectories(module.resolve("src/commonTest")), "").drop(4))

        val android = multiModule("app", "plugins { id(\"com.android.application\") }")
        assertEquals(":app:testDebugUnitTest", folderSteps(Files.createDirectories(android.resolve("src/test/java/com/acme")), "com.acme")[5])
    }

    @Test
    fun `refuses folders in main or in device-only source sets`() {
        val module = multiModule("app", "plugins { id(\"com.android.application\") }")
        val gradle = gradle()
        val deviceTests = Files.createDirectories(module.resolve("src/androidTest/java/com/acme"))
        assertEquals(RunUnavailable(JvmRunMessages.ANDROID_TEST, listOf("androidTest")), gradle.plan(folderTarget(deviceTests, "com.acme"), requireNotNull(gradle.locate(deviceTests))).reason())
        val main = Files.createDirectories(module.resolve("src/main/java/com/acme"))
        assertEquals(RunUnavailable(JvmRunMessages.TESTS_IN_MAIN, listOf("acme")), gradle.plan(folderTarget(main, "com.acme"), requireNotNull(gradle.locate(main))).reason())
        val outside = Files.createDirectories(module.resolve("scripts"))
        assertEquals(RunUnavailable(JvmRunMessages.UNKNOWN_SOURCE_SET, listOf("scripts")), gradle.plan(folderTarget(outside), requireNotNull(gradle.locate(outside))).reason())
    }

    @Test
    fun `keys a folder plan by its folder`() {
        val first = multiModule("app")
        val second = Files.createDirectories(root.resolve("lib/src/test/kotlin"))
        write(root, "lib/build.gradle.kts")
        val gradle = gradle()
        fun key(directory: Path) = gradle.plan(folderTarget(directory), requireNotNull(gradle.locate(directory))).ready().key
        assertNotEquals(key(first.resolve("src/test")), key(second.parent))
    }

    @Test
    fun `keys plans by build, kind, class and member`() {
        val file = write(multiModule("app"), "src/test/kotlin/FooTest.kt")
        val gradle = gradle()
        val project = requireNotNull(gradle.locate(file))
        val classKey = gradle.plan(target(file, RunTargetKind.TEST_CLASS, "FooTest"), project).ready().key
        assertEquals(classKey, gradle.plan(target(file, RunTargetKind.TEST_CLASS, "FooTest"), project).ready().key)
        assertNotEquals(classKey, gradle.plan(target(file, RunTargetKind.TEST_METHOD, "FooTest", "a"), project).ready().key)
    }

    private fun debugPlan(file: Path, kind: RunTargetKind, qualifiedName: String, member: String? = null, springBoot: Boolean = false): RunPlan {
        val gradle = gradle()
        return gradle.plan(target(file, kind, qualifiedName, member, springBoot = springBoot), requireNotNull(gradle.locate(file)), RunMode.Debug(DEBUG_PORT)).ready()
    }

    @Test
    fun `debugs a test with the debug port and its module, so only that module's test JVM waits`() {
        val file = write(multiModule("app"), "src/test/kotlin/com/acme/FooTest.kt")
        val plan = debugPlan(file, RunTargetKind.TEST_METHOD, "com.acme.FooTest", "adds")
        assertEquals(
            listOf(
                "./gradlew", "-I", initScript.toString(), "-Paskimo.run.testLogging=true",
                "-Paskimo.run.project=:app", "-Paskimo.run.debugPort=$DEBUG_PORT",
                ":app:cleanTest", ":app:test", "--tests", "com.acme.FooTest.adds",
            ),
            plan.steps.single(),
        )
        assertEquals(DEBUG_PORT, plan.debugPort)
    }

    @Test
    fun `debugs a main with the debug port after its module, whichever task runs it`() {
        val module = multiModule("app", "plugins { application }\napplication {\n    mainClass.set(\"com.acme.AppKt\")\n}\n")
        val file = write(module, "src/main/kotlin/com/acme/App.kt")
        val prefix = listOf("./gradlew", "-I", initScript.toString(), "-Paskimo.run.project=:app", "-Paskimo.run.debugPort=$DEBUG_PORT")
        assertEquals(prefix + ":app:run", debugPlan(file, RunTargetKind.APPLICATION, "com.acme.AppKt").steps.single())
        assertEquals(
            prefix + listOf(":app:askimoRun", "-Paskimo.run.mainClass=com.acme.OtherKt", "-Paskimo.run.sourceSet=main"),
            debugPlan(file, RunTargetKind.APPLICATION, "com.acme.OtherKt").steps.single(),
        )
    }

    @Test
    fun `debugs a Spring Boot application with bootRun`() {
        val module = multiModule("api", "plugins {\n    id(\"org.springframework.boot\") version \"3.5.0\"\n}\n")
        val file = write(module, "src/main/kotlin/com/acme/Api.kt")
        assertEquals(
            listOf("./gradlew", "-I", initScript.toString(), "-Paskimo.run.project=:api", "-Paskimo.run.debugPort=$DEBUG_PORT", ":api:bootRun"),
            debugPlan(file, RunTargetKind.APPLICATION, "com.acme.ApiKt", springBoot = true).steps.single(),
        )
    }

    @Test
    fun `a run plan has no debug port and a debug plan has its own key`() {
        val file = write(multiModule("app"), "src/test/kotlin/FooTest.kt")
        val gradle = gradle()
        val project = requireNotNull(gradle.locate(file))
        val run = gradle.plan(target(file, RunTargetKind.TEST_CLASS, "FooTest"), project).ready()
        assertNull(run.debugPort)
        assertTrue(run.steps.single().none { it.startsWith("-Paskimo.run.debugPort") })
        assertNotEquals(run.key, debugPlan(file, RunTargetKind.TEST_CLASS, "FooTest").key)
    }

    @Test
    fun `refuses to debug where Run is unavailable`() {
        val module = multiModule("app", "plugins { id(\"com.android.application\") }")
        val gradle = gradle()
        val file = write(module, "src/androidTest/java/FooTest.java")
        val result = gradle.plan(target(file, RunTargetKind.TEST_CLASS, "FooTest"), requireNotNull(gradle.locate(file)), RunMode.Debug(DEBUG_PORT))
        assertEquals(RunUnavailable(JvmRunMessages.ANDROID_TEST, listOf("androidTest")), result.reason())
    }

    @Test
    fun `the init script waits for a debugger on the loopback address only`() {
        val script = Files.readString(GradleInitScript { tmp.resolve("init") }.ensure())
        assertTrue("address=127.0.0.1:\${askimoDebugPort}" in script)
        assertTrue("address=*" !in script && "address=0.0.0.0" !in script)
    }

    @Test
    fun `rewrites the init script only when it changed`() {
        val script = GradleInitScript { tmp.resolve("init") }
        val path = script.ensure()
        val original = Files.readString(path)
        assertTrue("askimoRun" in original)
        Files.writeString(path, "stale")
        assertEquals(original, Files.readString(script.ensure()))
        val modified = Files.getLastModifiedTime(path)
        script.ensure()
        assertEquals(modified, Files.getLastModifiedTime(path))
    }
}
