/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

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
    fun `plans with the build system that located the build`() = runBlocking {
        write("pom.xml", "<project/>")
        val file = write("src/main/java/App.java", "class App { public static void main(String[] args) {} }")
        val target = service.targets(file, Files.readString(file)).single()
        val plan = assertIs<RunPlanResult.Ready>(service.plan(target, requireNotNull(service.locate(file)))).plan
        assertEquals(listOf("mvn", "compile", "exec:java", "-Dexec.mainClass=App"), plan.steps.single())
    }
}
