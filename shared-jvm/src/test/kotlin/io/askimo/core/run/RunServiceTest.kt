/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import io.askimo.core.debug.DebugAdapter
import io.askimo.core.debug.jdi.JdiDebugAdapter
import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.jvm.JvmRunSupportFactory
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunServiceTest {
    @TempDir
    lateinit var tmp: Path

    private val service: RunService by lazy { RunService(listOf(JvmRunSupportFactory(isWindows = false, initScriptDirectory = { tmp.resolve("init") }))) }

    private fun write(relative: String, content: String = ""): Path {
        val file = tmp.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, content)
        return file
    }

    private fun target(kind: RunTargetKind, range: IntRange, name: String = kind.name) = RunTarget(
        kind = kind,
        file = tmp.resolve("A.kt"),
        language = CodeLanguage.KOTLIN,
        displayName = name,
        qualifiedName = name,
        range = range,
        nameOffset = range.first,
    )

    @Test
    fun `every registered language belongs to one factory`() {
        val claimed = RunSupportRegistry.factories.flatMap { it.languages }
        assertEquals(claimed.distinct(), claimed)
        val shared = RunService(RunSupportRegistry.factories)
        assertTrue(shared.supports(CodeLanguage.JAVA) && shared.supports(CodeLanguage.KOTLIN))
        assertTrue(!shared.supports(CodeLanguage.PYTHON) && !shared.supports(null))
    }

    @Test
    fun `refuses two factories claiming one language`() {
        assertFailsWith<IllegalArgumentException> { RunService(listOf(JvmRunSupportFactory(), JvmRunSupportFactory())) }
    }

    @Test
    fun `picks the innermost target under the caret, else the file's primary target`() {
        val main = target(RunTargetKind.APPLICATION, 0..5, "main")
        val testClass = target(RunTargetKind.TEST_CLASS, 10..100, "class")
        val method = target(RunTargetKind.TEST_METHOD, 20..40, "method")
        val targets = listOf(main, testClass, method)
        assertEquals(method, service.targetAt(targets, 30))
        assertEquals(testClass, service.targetAt(targets, 50))
        assertEquals(main, service.targetAt(targets, 3))
        assertEquals(testClass, service.targetAt(targets, 200))
        assertEquals(testClass, service.targetAt(targets, null))
        assertEquals(main, service.targetAt(listOf(main), 200))
        assertNull(service.targetAt(emptyList(), 0))
    }

    @Test
    fun `detects targets with the detector for the file's language`() {
        assertEquals(listOf("AppKt"), service.targets(tmp.resolve("App.kt"), "fun main() {}").map { it.displayName })
        assertEquals(emptyList(), service.targets(tmp.resolve("app.py"), "def main(): pass"))
    }

    @Test
    fun `locates the build whose module is nearest to the file`() = runBlocking {
        write("settings.gradle.kts")
        write("build.gradle.kts")
        write("svc/pom.xml", "<project/>")
        val file = write("svc/src/main/java/App.java")
        assertEquals(BuildProject("maven", tmp.resolve("svc"), tmp.resolve("svc")), service.locate(file))
        write("svc/build.gradle.kts")
        assertEquals("gradle", service.locate(file)?.buildSystemId)
        assertNull(service.locate(write("notes/readme.md")))
    }

    @Test
    fun `finds the test folder target and the build of a folder`() = runBlocking {
        write("pom.xml", "<project/>")
        write("src/test/java/com/acme/FooTest.java")
        write("src/main/java/com/acme/App.java")
        val folder = tmp.resolve("src/test/java/com/acme")
        val project = requireNotNull(service.locateFolder(folder))
        assertEquals(BuildProject("maven", tmp, tmp), project)
        val target = requireNotNull(service.testFolderTarget(folder, project))
        assertEquals(RunTargetKind.TEST_DIRECTORY, target.kind)
        assertEquals("com.acme", target.qualifiedName)
        assertNull(service.testFolderTarget(tmp.resolve("src/main/java/com/acme"), project))
        val plan = assertIs<RunPlanResult.Ready>(service.plan(target, project)).plan
        assertEquals(listOf("mvn", "test", "-Dtest=com.acme.**", "-Dsurefire.failIfNoSpecifiedTests=false", "-DfailIfNoTests=false"), plan.steps.single())
    }

    @Test
    fun `debugging is supported for Java and Kotlin`() {
        assertTrue(service.supportsDebug(CodeLanguage.JAVA) && service.supportsDebug(CodeLanguage.KOTLIN))
        assertTrue(!service.supportsDebug(CodeLanguage.PYTHON) && !service.supportsDebug(null))
        assertIs<JdiDebugAdapter>(service.debugAdapter(CodeLanguage.JAVA))
        assertIs<JdiDebugAdapter>(service.debugAdapter(CodeLanguage.KOTLIN))
        assertNull(service.debugAdapter(CodeLanguage.PYTHON))
        assertNull(service.debugAdapter(null))
    }

    @Test
    fun `refuses a factory that debugs a language but makes no adapter`() {
        val factory = object : RunSupportFactory by JvmRunSupportFactory() {
            override fun createDebugAdapter(): DebugAdapter? = null
        }
        assertFailsWith<IllegalArgumentException> { RunService(listOf(factory)) }
    }

    @Test
    fun `refuses a factory that debugs a language it can't run`() {
        val factory = object : RunSupportFactory by JvmRunSupportFactory() {
            override val debugLanguages = setOf(CodeLanguage.PYTHON)
        }
        assertFailsWith<IllegalArgumentException> { RunService(listOf(factory)) }
    }

    @Test
    fun `plans Java and Kotlin debug runs with the port, and refuses a language without a debugger`() = runBlocking {
        write("pom.xml", "<project/>")
        val java = write("src/main/java/App.java", "class App { public static void main(String[] args) {} }")
        val javaTarget = service.targets(java, Files.readString(java)).single()
        val plan = assertIs<RunPlanResult.Ready>(service.plan(javaTarget, requireNotNull(service.locate(java)), RunMode.Debug(50123))).plan
        assertEquals(50123, plan.debugPort)
        assertTrue("-Dexec.args=${RunMode.Debug(50123).jvmAgentOption} -classpath %classpath App" in plan.steps.single())

        val kotlin = write("src/main/kotlin/Main.kt", "fun main() {}")
        val kotlinTarget = service.targets(kotlin, Files.readString(kotlin)).single()
        val kotlinPlan = assertIs<RunPlanResult.Ready>(service.plan(kotlinTarget, requireNotNull(service.locate(kotlin)), RunMode.Debug(50124))).plan
        assertEquals(50124, kotlinPlan.debugPort)
        assertTrue("-Dexec.args=${RunMode.Debug(50124).jvmAgentOption} -classpath %classpath MainKt" in kotlinPlan.steps.single(), kotlinPlan.steps.toString())

        val javaOnly = RunService(
            listOf(
                object : RunSupportFactory by JvmRunSupportFactory() {
                    override val debugLanguages = setOf(CodeLanguage.JAVA)
                },
            ),
        )
        assertFailsWith<IllegalArgumentException> { javaOnly.plan(kotlinTarget, requireNotNull(javaOnly.locate(kotlin)), RunMode.Debug(50125)) }
        Unit
    }

    @Test
    fun `plans with the build system that located the build`() = runBlocking {
        write("pom.xml", "<project/>")
        val file = write("src/main/java/App.java", "class App { public static void main(String[] args) {} }")
        val target = service.targets(file, Files.readString(file)).single()
        val plan = assertIs<RunPlanResult.Ready>(service.plan(target, requireNotNull(service.locate(file)))).plan
        assertEquals(listOf("mvn", "compile", "exec:java", "-Dexec.mainClass=App"), plan.steps.single())
    }
}
