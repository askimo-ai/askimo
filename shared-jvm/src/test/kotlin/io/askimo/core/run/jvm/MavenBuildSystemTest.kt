/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

import io.askimo.core.run.BuildProject
import io.askimo.core.run.RunPlan
import io.askimo.core.run.RunTargetKind
import io.askimo.core.run.RunUnavailable
import io.askimo.core.run.jvm.JvmRunFixtures.executable
import io.askimo.core.run.jvm.JvmRunFixtures.ready
import io.askimo.core.run.jvm.JvmRunFixtures.reason
import io.askimo.core.run.jvm.JvmRunFixtures.target
import io.askimo.core.run.jvm.JvmRunFixtures.write
import io.askimo.core.run.jvm.maven.MavenBuildSystem
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals

class MavenBuildSystemTest {
    @TempDir
    lateinit var tmp: Path

    private val root: Path get() = tmp.resolve("project")
    private val maven = MavenBuildSystem(isWindows = false)
    private val testFlags = listOf("-Dsurefire.failIfNoSpecifiedTests=false", "-DfailIfNoTests=false")

    private fun multiModule(): Path {
        write(root, "pom.xml", "<project><modules><module>core</module></modules></project>")
        write(root, "core/pom.xml", "<project><parent/></project>")
        return root.resolve("core")
    }

    private fun plan(file: Path, kind: RunTargetKind, qualifiedName: String, member: String? = null, nested: Boolean = false, springBoot: Boolean = false): RunPlan = maven.plan(target(file, kind, qualifiedName, member, nested, springBoot), requireNotNull(maven.locate(file))).ready()

    @Test
    fun `locates the module and climbs to the aggregator that lists modules`() {
        val module = multiModule()
        val file = write(module, "src/main/java/com/acme/App.java")
        assertEquals(BuildProject("maven", root, module), maven.locate(file))
        val single = tmp.resolve("single")
        write(single, "pom.xml", "<project/>")
        assertEquals(BuildProject("maven", single, single), maven.locate(write(single, "src/main/java/App.java")))
    }

    @Test
    fun `runs a test class or method with Surefire`() {
        write(root, "pom.xml", "<project/>")
        val file = write(root, "src/test/java/com/acme/FooTest.java")
        assertEquals(listOf("mvn", "test", "-Dtest=com.acme.FooTest") + testFlags, plan(file, RunTargetKind.TEST_CLASS, "com.acme.FooTest").steps.single())
        assertEquals("-Dtest=com.acme.FooTest#adds*numbers", plan(file, RunTargetKind.TEST_METHOD, "com.acme.FooTest", "adds numbers").steps.single()[2])
    }

    @Test
    fun `runs the outer class for tests in a nested class`() {
        write(root, "pom.xml", "<project/>")
        val file = write(root, "src/test/java/com/acme/FooTest.java")
        assertEquals("-Dtest=com.acme.FooTest", plan(file, RunTargetKind.TEST_METHOD, "com.acme.FooTest\$Inner", "divides", nested = true).steps.single()[2])
    }

    @Test
    fun `selects the module and builds what it needs in a multi-module build`() {
        val file = write(multiModule(), "src/test/java/FooTest.java")
        val plan = plan(file, RunTargetKind.TEST_CLASS, "FooTest")
        assertEquals(listOf("mvn", "-pl", "core", "-am", "test", "-Dtest=FooTest") + testFlags, plan.steps.single())
        assertEquals(root, plan.workingDirectory)
    }

    @Test
    fun `compiles and runs a main with exec java`() {
        write(root, "pom.xml", "<project/>")
        executable(root, "mvnw")
        assertEquals(
            listOf("./mvnw", "compile", "exec:java", "-Dexec.mainClass=com.acme.App"),
            plan(write(root, "src/main/java/com/acme/App.java"), RunTargetKind.APPLICATION, "com.acme.App").steps.single(),
        )
        assertEquals(
            listOf("./mvnw", "test-compile", "exec:java", "-Dexec.mainClass=com.acme.Tool", "-Dexec.classpathScope=test"),
            plan(write(root, "src/test/java/com/acme/Tool.java"), RunTargetKind.APPLICATION, "com.acme.Tool").steps.single(),
        )
    }

    @Test
    fun `installs the module's dependencies before running a main in a multi-module build`() {
        val file = write(multiModule(), "src/main/java/App.java")
        assertEquals(
            listOf(
                listOf("mvn", "-pl", "core", "-am", "install", "-DskipTests"),
                listOf("mvn", "-pl", "core", "exec:java", "-Dexec.mainClass=App"),
            ),
            plan(file, RunTargetKind.APPLICATION, "App").steps,
        )
    }

    @Test
    fun `uses spring-boot run when the module has the plugin`() {
        write(root, "pom.xml", "<project><build><plugins><plugin><artifactId>spring-boot-maven-plugin</artifactId></plugin></plugins></build></project>")
        val file = write(root, "src/main/java/com/acme/Api.java")
        assertEquals(
            listOf("mvn", "spring-boot:run", "-Dspring-boot.run.main-class=com.acme.Api"),
            plan(file, RunTargetKind.APPLICATION, "com.acme.Api", springBoot = true).steps.single(),
        )
        assertEquals("exec:java", plan(file, RunTargetKind.APPLICATION, "com.acme.Api", springBoot = false).steps.single()[2])
    }

    @Test
    fun `uses mvnw cmd on Windows`() {
        write(root, "pom.xml", "<project/>")
        write(root, "mvnw.cmd")
        val file = write(root, "src/test/java/FooTest.java")
        val windows = MavenBuildSystem(isWindows = true)
        assertEquals(".\\mvnw.cmd", windows.plan(target(file, RunTargetKind.TEST_CLASS, "FooTest"), requireNotNull(windows.locate(file))).ready().steps.single().first())
    }

    @Test
    fun `refuses tests in main and other source sets`() {
        write(root, "pom.xml", "<project/>")
        val inMain = write(root, "src/main/java/FooTest.java")
        assertEquals(RunUnavailable(JvmRunMessages.TESTS_IN_MAIN, listOf("FooTest.java")), maven.plan(target(inMain, RunTargetKind.TEST_CLASS, "FooTest"), requireNotNull(maven.locate(inMain))).reason())
        val inIt = write(root, "src/it/java/FooIT.java")
        assertEquals(RunUnavailable(JvmRunMessages.UNKNOWN_SOURCE_SET, listOf("FooIT.java")), maven.plan(target(inIt, RunTargetKind.TEST_CLASS, "FooIT"), requireNotNull(maven.locate(inIt))).reason())
    }
}
