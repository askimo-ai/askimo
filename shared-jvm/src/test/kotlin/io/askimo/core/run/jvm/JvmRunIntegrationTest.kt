/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.DebugPort
import io.askimo.core.debug.DebugSession
import io.askimo.core.debug.DebugState
import io.askimo.core.debug.jdi.JdiSourceResolver
import io.askimo.core.run.RunCommandRenderer
import io.askimo.core.run.RunMode
import io.askimo.core.run.RunPlanResult
import io.askimo.core.run.RunService
import io.askimo.core.run.RunTarget
import io.askimo.core.run.RunTargetKind
import io.askimo.core.run.ShellSyntax
import io.askimo.core.run.jvm.JvmRunFixtures.write
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds

/**
 * Runs the planned commands with the real Gradle and Maven, so it needs both on the PATH and network access
 * for their plugins and JUnit. Opt in with `./gradlew :shared-jvm:test -Paskimo.run.integration=true
 * --tests '*JvmRunIntegrationTest'`.
 */
@EnabledIfSystemProperty(named = "askimo.run.integration", matches = "true")
@DisabledOnOs(OS.WINDOWS)
class JvmRunIntegrationTest {
    @TempDir
    lateinit var tmp: Path

    private val service by lazy { RunService(listOf(JvmRunSupportFactory(initScriptDirectory = { tmp.resolve("init") }))) }

    @Test
    fun `gradle wrapper runs a main with the terminal's input, a test class, a test method and nested tests`() {
        val root = tmp.resolve("gradle-java")
        copyWrapper(root)
        write(root, "settings.gradle", "rootProject.name = 'demo'\n")
        write(root, "build.gradle", GRADLE_JAVA_BUILD)
        val app = write(root, "src/main/java/demo/App.java", JAVA_APP)
        val test = write(root, "src/test/java/demo/AppTest.java", JAVA_TEST)
        val testMain = write(root, "src/test/java/demo/Fixtures.java", JAVA_TEST_MAIN)

        run(app, stdin = "ping\n") { it.kind == RunTargetKind.APPLICATION }.expect("app-read=ping")
        run(testMain) { it.kind == RunTargetKind.APPLICATION }.expect("fixtures-main")
        run(test) { it.kind == RunTargetKind.TEST_CLASS && it.qualifiedName == "demo.AppTest" }
            .expect("first() PASSED", "second() PASSED", "ran-first")
        run(test) { it.member == "second" }.expect("second() PASSED").reject("first() PASSED")
        run(test) { it.kind == RunTargetKind.TEST_CLASS && it.qualifiedName == "demo.AppTest\$Inner" }
            .expect("inner() PASSED").reject("first() PASSED")
        run(test) { it.member == "inner" }.expect("inner() PASSED").reject("first() PASSED")

        // A build that turns the configuration cache on must still run the main and read input.
        write(root, "gradle.properties", "org.gradle.configuration-cache=true\n")
        repeat(2) {
            run(app, stdin = "cached\n") { it.kind == RunTargetKind.APPLICATION }.expect("app-read=cached")
        }
    }

    @Test
    fun `gradle without a wrapper uses the application plugin's run task`() {
        val root = tmp.resolve("gradle-application")
        write(root, "settings.gradle", "rootProject.name = 'demo'\n")
        write(root, "build.gradle", "plugins {\n    id 'application'\n}\n\napplication {\n    mainClass = 'demo.App'\n}\n")
        val app = write(root, "src/main/java/demo/App.java", JAVA_APP)
        // Gradle on the PATH may not run on the JDK it finds: Gradle 8 on Java 25 can't compile a script that uses JDK classes.
        val probe = write(tmp, "probe.init.gradle", "println System.getProperty('java.version')\n")
        val help = shell("gradle -q -I '$probe' help", root)
        assumeTrue(help.exitCode == 0, "Gradle on the PATH can't build here:\n${help.output.take(OUTPUT_TAIL)}")

        val outcome = run(app, stdin = "plugin\n") { it.kind == RunTargetKind.APPLICATION }
        assertTrue(outcome.command.startsWith("gradle "), outcome.command)
        assertTrue(":run" in outcome.command || " run" in outcome.command, outcome.command)
        outcome.expect("app-read=plugin")
    }

    @Test
    fun `gradle runs a kotlin top-level main in a subproject`() {
        val root = tmp.resolve("gradle-kotlin")
        copyWrapper(root)
        write(root, "settings.gradle.kts", "rootProject.name = \"demo\"\ninclude(\"cli\")\n")
        write(root, "build.gradle.kts", "")
        write(root, "cli/build.gradle.kts", "plugins {\n    kotlin(\"jvm\") version \"$KOTLIN_VERSION\"\n}\n\nrepositories {\n    mavenCentral()\n}\n")
        val main = write(root, "cli/src/main/kotlin/demo/Main.kt", "package demo\n\nfun main() {\n    println(\"kotlin-main \" + readln())\n}\n")

        val outcome = run(main, stdin = "typed\n") { it.kind == RunTargetKind.APPLICATION }
        assertTrue("-Paskimo.run.mainClass=demo.MainKt" in outcome.command, outcome.command)
        outcome.expect("kotlin-main typed")
    }

    @Test
    fun `maven runs a main, a test class, a test method and a nested test class`() {
        val root = tmp.resolve("maven-single")
        write(root, "pom.xml", mavenPom("single", dependencies = JUNIT_DEPENDENCY))
        val app = write(root, "src/main/java/demo/App.java", JAVA_APP)
        val test = write(root, "src/test/java/demo/AppTest.java", JAVA_TEST)
        val testMain = write(root, "src/test/java/demo/Fixtures.java", JAVA_TEST_MAIN)

        run(app, stdin = "maven\n") { it.kind == RunTargetKind.APPLICATION }.expect("app-read=maven")
        run(testMain) { it.kind == RunTargetKind.APPLICATION }.expect("fixtures-main")
        run(test) { it.kind == RunTargetKind.TEST_CLASS && it.qualifiedName == "demo.AppTest" }
            .expect("ran-first", "ran-second", "ran-inner")
        run(test) { it.member == "second" }.expect("ran-second").reject("ran-first")
        run(test) { it.kind == RunTargetKind.TEST_CLASS && it.qualifiedName == "demo.AppTest\$Inner" }.expect("ran-inner")
    }

    @Test
    fun `maven builds a module's dependencies before running its main and tests`() {
        val root = tmp.resolve("maven-multi")
        write(root, "pom.xml", mavenPom("parent", packaging = "pom", modules = listOf("core", "app")))
        write(root, "core/pom.xml", mavenPom("core", parent = true))
        write(root, "core/src/main/java/demo/core/Greeter.java", "package demo.core;\n\npublic class Greeter {\n    public static String greet() {\n        return \"greeted-by-core\";\n    }\n}\n")
        val appDependencies = "$JUNIT_DEPENDENCY\n        <dependency>\n            <groupId>$GROUP_ID</groupId>\n            <artifactId>core</artifactId>\n            <version>1.0</version>\n        </dependency>"
        write(root, "app/pom.xml", mavenPom("app", parent = true, dependencies = appDependencies))
        val app = write(root, "app/src/main/java/demo/app/App.java", "package demo.app;\n\npublic class App {\n    public static void main(String[] args) {\n        System.out.println(demo.core.Greeter.greet());\n    }\n}\n")
        val test = write(root, "app/src/test/java/demo/app/AppTest.java", "package demo.app;\n\nimport org.junit.jupiter.api.Test;\n\nclass AppTest {\n    @Test\n    void greets() {\n        System.out.println(\"ran-\" + demo.core.Greeter.greet());\n    }\n}\n")

        val main = run(app) { it.kind == RunTargetKind.APPLICATION }
        assertTrue("-pl app" in main.command, main.command)
        main.expect("greeted-by-core")
        run(test) { it.kind == RunTargetKind.TEST_CLASS }.expect("ran-greeted-by-core")
    }

    @Test
    fun `gradle and maven run the tests of a package folder with its sub-packages, but not a sibling package`() {
        val gradleRoot = tmp.resolve("gradle-folders")
        copyWrapper(gradleRoot)
        write(gradleRoot, "settings.gradle", "rootProject.name = 'demo'\n")
        write(gradleRoot, "build.gradle", GRADLE_JAVA_BUILD)
        packageTests(gradleRoot)
        runFolder(gradleRoot.resolve("src/test/java/demo/sub")).expect("ran:sub;", "ran:deep;").reject("ran:subway;", "ran:other;")
        runFolder(gradleRoot.resolve("src/test/java")).expect("ran:sub;", "ran:deep;", "ran:subway;", "ran:other;")

        val mavenRoot = tmp.resolve("maven-folders")
        write(mavenRoot, "pom.xml", mavenPom("folders", dependencies = JUNIT_DEPENDENCY))
        packageTests(mavenRoot)
        runFolder(mavenRoot.resolve("src/test/java/demo/sub")).expect("ran:sub;", "ran:deep;").reject("ran:subway;", "ran:other;")
        runFolder(mavenRoot.resolve("src/test")).expect("ran:sub;", "ran:deep;", "ran:subway;", "ran:other;")
    }

    @Test
    fun `maven runs a package folder of one module without the tests of its dependencies`() {
        val root = tmp.resolve("maven-folder-multi")
        write(root, "pom.xml", mavenPom("parent", packaging = "pom", modules = listOf("core", "app")))
        write(root, "core/pom.xml", mavenPom("core", parent = true, dependencies = JUNIT_DEPENDENCY))
        packageTests(root.resolve("core"))
        val appDependencies = "$JUNIT_DEPENDENCY\n        <dependency>\n            <groupId>$GROUP_ID</groupId>\n            <artifactId>core</artifactId>\n            <version>1.0</version>\n        </dependency>"
        write(root, "app/pom.xml", mavenPom("app", parent = true, dependencies = appDependencies))
        write(root, "app/src/test/java/demo/sub/AppSubTest.java", javaTest("demo.sub", "AppSubTest", "ran:app-sub;"))

        val outcome = runFolder(root.resolve("app/src/test/java/demo/sub"))
        assertTrue("-pl app" in outcome.command, outcome.command)
        outcome.expect("ran:app-sub;").reject("ran:sub;", "ran:deep;")
    }

    @Test
    fun `gradle and maven debug plans stop at a breakpoint in a main and in a test, then run on`() {
        val gradleRoot = tmp.resolve("gradle-debug")
        copyWrapper(gradleRoot)
        write(gradleRoot, "settings.gradle", "rootProject.name = 'demo'\n")
        write(gradleRoot, "build.gradle", GRADLE_JAVA_BUILD)
        val gradleApp = write(gradleRoot, "src/main/java/demo/App.java", JAVA_APP)
        val gradleTest = write(gradleRoot, "src/test/java/demo/AppTest.java", JAVA_TEST)
        val gradleTestMain = write(gradleRoot, "src/test/java/demo/Fixtures.java", JAVA_TEST_MAIN)

        debug(gradleRoot, gradleApp, "\"app-read=\"", stdin = "debug-gradle\n") { it.kind == RunTargetKind.APPLICATION }
            .expectStop(gradleApp, "main", "line" to "\"debug-gradle\"")
            .expect("app-read=debug-gradle")
        debug(gradleRoot, gradleTestMain, "fixtures-main") { it.kind == RunTargetKind.APPLICATION }
            .expectStop(gradleTestMain, "main")
            .expect("fixtures-main")
        debug(gradleRoot, gradleTest, "ran-second") { it.member == "second" }
            .expectStop(gradleTest, "second")
            .expect("second() PASSED")
            .reject("first() PASSED")

        // A new port changes the build's inputs, which the configuration cache must take in.
        write(gradleRoot, "gradle.properties", "org.gradle.configuration-cache=true\n")
        repeat(2) {
            debug(gradleRoot, gradleApp, "\"app-read=\"", stdin = "cached\n") { it.kind == RunTargetKind.APPLICATION }
                .expectStop(gradleApp, "main", "line" to "\"cached\"")
                .expect("app-read=cached")
        }

        val mavenRoot = tmp.resolve("maven-debug")
        write(mavenRoot, "pom.xml", mavenPom("debug", dependencies = JUNIT_DEPENDENCY))
        val mavenApp = write(mavenRoot, "src/main/java/demo/App.java", JAVA_APP)
        val mavenTest = write(mavenRoot, "src/test/java/demo/AppTest.java", JAVA_TEST)
        val mavenTestMain = write(mavenRoot, "src/test/java/demo/Fixtures.java", JAVA_TEST_MAIN)

        debug(mavenRoot, mavenApp, "\"app-read=\"", stdin = "debug-maven\n") { it.kind == RunTargetKind.APPLICATION }
            .expectStop(mavenApp, "main", "line" to "\"debug-maven\"")
            .expect("app-read=debug-maven")
        debug(mavenRoot, mavenTestMain, "fixtures-main") { it.kind == RunTargetKind.APPLICATION }
            .expectStop(mavenTestMain, "main")
            .expect("fixtures-main")
        debug(mavenRoot, mavenTest, "ran-second") { it.member == "second" }
            .expectStop(mavenTest, "second")
            .expect("ran-second")
            .reject("ran-first")
    }

    @Test
    fun `gradle debugs kotlin, stopping in an inlined lambda of a main and in a test method`() {
        val root = tmp.resolve("gradle-kotlin-debug")
        copyWrapper(root)
        write(root, "settings.gradle.kts", "rootProject.name = \"demo\"\ninclude(\"cli\")\n")
        write(root, "build.gradle.kts", "")
        write(root, "cli/build.gradle.kts", GRADLE_KOTLIN_BUILD)
        val main = write(root, "cli/src/main/kotlin/demo/Main.kt", KOTLIN_MAIN)
        val test = write(root, "cli/src/test/kotlin/demo/MainTest.kt", KOTLIN_TEST)

        debug(root, main, "\"kotlin-word=") { it.kind == RunTargetKind.APPLICATION }
            .expectStop(main, "main", "word" to "\"debug\"", "words" to null)
            .expect("kotlin-word=debug")
        debug(root, test, "\"kotlin-test-ran\"") { it.member == "greets" }
            .expectStop(test, "greets")
            .expect("kotlin-test-ran")
    }

    private data class Outcome(val command: String, val exitCode: Int, val output: String, val stop: DebugState? = null) {
        fun expect(vararg texts: String): Outcome = apply {
            assertEquals(0, exitCode, describe("exit code"))
            texts.forEach { assertTrue(it in output, describe("expected '$it'")) }
        }

        fun reject(vararg texts: String): Outcome = apply {
            texts.forEach { assertTrue(it !in output, describe("didn't expect '$it'")) }
        }

        /**
         * The debugger stopped at the breakpoint, in [method] of [file], with the [variables] shown as `name to value`;
         * a null value only checks that the variable is shown.
         */
        fun expectStop(file: Path, method: String, vararg variables: Pair<String, String?>): Outcome = apply {
            val paused = stop as? DebugState.Paused ?: fail(describe("the debugger never stopped: $stop"))
            val top = paused.frames.first()
            assertEquals(method, top.method, describe("method"))
            assertEquals(file.toRealPath(), top.file?.toRealPath(), describe("file"))
            for ((name, value) in variables) {
                val shown = paused.variables.firstOrNull { it.name == name } ?: fail(describe("no variable $name in ${paused.variables.map { it.name }}"))
                if (value != null) assertEquals(value, shown.value, describe("variable $name"))
            }
        }

        private fun describe(what: String) = "$what\n$ $command\n${output.takeLast(OUTPUT_TAIL)}"
    }

    /**
     * Runs the debug plan of the target with a breakpoint on the first line of [file] that holds [stopAt], attaches the
     * debugger, and lets the program run on after it has stopped.
     */
    private fun debug(root: Path, file: Path, stopAt: String, stdin: String = "", select: (RunTarget) -> Boolean): Outcome {
        val line = file.readLines().indexOfFirst { stopAt in it } + 1
        assertTrue(line > 0, "No line with $stopAt in ${file.fileName}")
        val port = DebugPort.free()
        val language = service.targets(file, file.readText()).first().language
        val session = requireNotNull(service.debugAdapter(language)).attach(port, JdiSourceResolver(root), MutableStateFlow(listOf(Breakpoint(file, line))))
        try {
            val outcome = run(file, stdin, RunMode.Debug(port), session, select)
            return outcome.expect("Listening for transport dt_socket at address: $port")
        } finally {
            session.close()
        }
    }

    private fun javaTest(packageName: String, className: String, token: String): String = "package $packageName;\n\n" +
        "import org.junit.jupiter.api.Test;\n\n" +
        "class $className {\n    @Test\n    void works() {\n        System.out.println(\"$token\");\n    }\n}\n"

    /** Tests in `demo.sub`, `demo.sub.deep`, `demo.subway` and `demo.other`, each printing its own token. */
    private fun packageTests(root: Path) {
        mapOf("sub" to "SubTest", "sub.deep" to "DeepTest", "subway" to "SubwayTest", "other" to "OtherTest").forEach { (suffix, className) ->
            write(root, "src/test/java/demo/${suffix.replace('.', '/')}/$className.java", javaTest("demo.$suffix", className, "ran:${suffix.substringAfterLast('.')};"))
        }
    }

    private fun runFolder(directory: Path): Outcome {
        val project = runBlocking { service.locateFolder(directory) } ?: fail("No build for ${directory.fileName}")
        val target = service.testFolderTarget(directory, project) ?: fail("${directory.fileName} isn't a test folder")
        val plan = when (val result = runBlocking { service.plan(target, project) }) {
            is RunPlanResult.Ready -> result.plan
            is RunPlanResult.Unavailable -> fail("Can't run ${target.displayName}: ${result.reason}")
        }
        return shell(RunCommandRenderer.render(plan.steps, ShellSyntax.POSIX), plan.workingDirectory)
    }

    private fun run(file: Path, stdin: String = "", mode: RunMode = RunMode.Run, session: DebugSession? = null, select: (RunTarget) -> Boolean): Outcome {
        val targets = service.targets(file, file.readText())
        val target = targets.firstOrNull(select) ?: fail("No matching target in ${file.fileName}: $targets")
        val project = runBlocking { service.locate(file) } ?: fail("No build for ${file.fileName}")
        val plan = when (val result = runBlocking { service.plan(target, project, mode) }) {
            is RunPlanResult.Ready -> result.plan
            is RunPlanResult.Unavailable -> fail("Can't run ${target.displayName}: ${result.reason}")
        }
        return shell(RunCommandRenderer.render(plan.steps, ShellSyntax.POSIX), plan.workingDirectory, stdin, session)
    }

    private fun shell(command: String, directory: Path, stdin: String = "", session: DebugSession? = null): Outcome {
        val process = ProcessBuilder("sh", "-c", command)
            .directory(directory.toFile())
            .redirectErrorStream(true)
            .start()
        process.outputStream.use { it.write(stdin.toByteArray()) }
        val output = StringBuilder()
        val reader = Thread { output.append(process.inputStream.bufferedReader().readText()) }.apply { start() }
        val stop = session?.let { awaitStop(it, process) }
        if (stop is DebugState.Paused) session.resume()
        if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            fail("Timed out: $command")
        }
        reader.join()
        println("$ $command\n$output")
        return Outcome(command, process.exitValue(), output.toString(), stop)
    }

    /** The first stop of the session, or its state when the process ended without one. */
    private fun awaitStop(session: DebugSession, process: Process): DebugState = runBlocking {
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(TIMEOUT_MINUTES)
        var state: DebugState? = null
        while (state == null && process.isAlive && System.nanoTime() < deadline) {
            state = withTimeoutOrNull(POLL_MILLIS.milliseconds) { session.state.first { it is DebugState.Paused || it is DebugState.Ended } }
        }
        state ?: session.state.value
    }

    private fun copyWrapper(root: Path) {
        val repo = generateSequence(Path.of("").toAbsolutePath()) { it.parent }.first { Files.exists(it.resolve("gradlew")) }
        for (relative in listOf("gradlew", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties")) {
            val target = root.resolve(relative)
            Files.createDirectories(target.parent)
            Files.copy(repo.resolve(relative), target, StandardCopyOption.COPY_ATTRIBUTES)
        }
    }

    companion object {
        private const val TIMEOUT_MINUTES = 10L
        private const val OUTPUT_TAIL = 4000
        private const val POLL_MILLIS = 500L
        private const val KOTLIN_VERSION = "2.5.0"
        private const val GROUP_ID = "io.askimo.runit"

        /** `mvn install` puts the multi-module build's artifacts in the local repository; take them out again. */
        @JvmStatic
        @AfterAll
        fun removeInstalledArtifacts() {
            val installed = Path.of(System.getProperty("user.home"), ".m2", "repository", *GROUP_ID.split('.').toTypedArray())
            if (Files.exists(installed)) installed.toFile().deleteRecursively()
        }

        private val GRADLE_JAVA_BUILD = """
            plugins {
                id 'java'
            }

            repositories {
                mavenCentral()
            }

            dependencies {
                testImplementation platform('org.junit:junit-bom:5.11.4')
                testImplementation 'org.junit.jupiter:junit-jupiter'
                testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
            }

            test {
                useJUnitPlatform()
            }
        """.trimIndent()

        private val JAVA_APP = """
            package demo;

            import java.io.BufferedReader;
            import java.io.InputStreamReader;

            public class App {
                public static void main(String[] args) throws Exception {
                    String line = new BufferedReader(new InputStreamReader(System.in)).readLine();
                    System.out.println("app-read=" + line);
                }
            }
        """.trimIndent()

        private val JAVA_TEST_MAIN = """
            package demo;

            public class Fixtures {
                public static void main(String[] args) {
                    System.out.println("fixtures-main");
                }
            }
        """.trimIndent()

        private val GRADLE_KOTLIN_BUILD = """
            plugins {
                kotlin("jvm") version "$KOTLIN_VERSION"
            }

            repositories {
                mavenCentral()
            }

            dependencies {
                testImplementation(platform("org.junit:junit-bom:5.11.4"))
                testImplementation("org.junit.jupiter:junit-jupiter")
                testRuntimeOnly("org.junit.platform:junit-platform-launcher")
            }

            tasks.test {
                useJUnitPlatform()
            }
        """.trimIndent()

        private val KOTLIN_MAIN = """
            package demo

            fun main() {
                val words = listOf("debug")
                words.forEach { word ->
                    println("kotlin-word=" + word)
                }
            }
        """.trimIndent()

        private val KOTLIN_TEST = """
            package demo

            import org.junit.jupiter.api.Test

            class MainTest {
                @Test
                fun greets() {
                    val greeting = listOf("kotlin", "test", "ran").joinToString("-") { it }
                    println("kotlin-test-ran")
                    check(greeting.isNotEmpty())
                }
            }
        """.trimIndent()

        private val JAVA_TEST = """
            package demo;

            import org.junit.jupiter.api.Nested;
            import org.junit.jupiter.api.Test;

            class AppTest {
                @Test
                void first() {
                    System.out.println("ran-first");
                }

                @Test
                void second() {
                    System.out.println("ran-second");
                }

                @Nested
                class Inner {
                    @Test
                    void inner() {
                        System.out.println("ran-inner");
                    }
                }
            }
        """.trimIndent()

        private const val JUNIT_DEPENDENCY = """<dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <version>5.11.4</version>
            <scope>test</scope>
        </dependency>"""

        private fun mavenPom(
            artifactId: String,
            packaging: String = "jar",
            parent: Boolean = false,
            modules: List<String> = emptyList(),
            dependencies: String = "",
        ): String = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                ${if (parent) "<parent><groupId>$GROUP_ID</groupId><artifactId>parent</artifactId><version>1.0</version></parent>" else ""}
                <groupId>$GROUP_ID</groupId>
                <artifactId>$artifactId</artifactId>
                <version>1.0</version>
                <packaging>$packaging</packaging>
                <properties>
                    <maven.compiler.release>17</maven.compiler.release>
                    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                </properties>
                ${if (modules.isEmpty()) "" else modules.joinToString("", "<modules>", "</modules>") { "<module>$it</module>" }}
                <dependencies>
                    $dependencies
                </dependencies>
                <build>
                    <plugins>
                        <plugin>
                            <artifactId>maven-surefire-plugin</artifactId>
                            <version>3.5.2</version>
                        </plugin>
                    </plugins>
                </build>
            </project>
        """.trimIndent()
    }
}
