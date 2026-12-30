/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.RunTarget
import io.askimo.core.run.RunTargetDetector
import io.askimo.core.run.RunTargetDetectorContract
import io.askimo.core.run.RunTargetKind
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmRunTargetDetectorTest : RunTargetDetectorContract() {
    @TempDir
    lateinit var tmp: Path

    private val module: Path get() = tmp.resolve("app")

    override val detector: RunTargetDetector = JvmRunTargetDetector()
    override val otherLanguage: CodeLanguage = CodeLanguage.PYTHON
    override val samples: Map<String, String> = mapOf(
        "CalculatorTest.java" to JAVA_TESTS,
        "App.java" to JAVA_MAIN,
        "CalculatorTest.kt" to KOTLIN_TESTS,
        "App.kt" to KOTLIN_MAIN,
        "Tricky.java" to JAVA_TRICKY,
    )

    private fun detect(fileName: String, text: String): List<RunTarget> {
        val file = Path.of("/work/project/src/test/java").resolve(fileName)
        return detector.detect(file, text, requireNotNull(CodeLanguage.fromPath(file)))
    }

    private fun List<RunTarget>.summary(): List<String> = map { target ->
        listOfNotNull(target.kind.name, target.displayName, target.qualifiedName, target.member).joinToString(" | ")
    }

    private fun sources(relative: String, vararg names: String): Path {
        val folder = Files.createDirectories(module.resolve(relative))
        names.forEach { Files.writeString(folder.resolve(it), "") }
        return folder
    }

    @Test
    fun `offers a package folder under a test source set, read from the folder names`() {
        val packageFolder = sources("src/test/java/com/acme/util", "UtilTest.java")
        val target = requireNotNull(detector.detectTestFolder(packageFolder, module))
        assertEquals(RunTargetKind.TEST_DIRECTORY, target.kind)
        assertEquals(packageFolder, target.file)
        assertEquals("util", target.displayName)
        assertEquals("com.acme.util", target.qualifiedName)
        assertEquals(CodeLanguage.JAVA, target.language)
        assertNull(target.member)
        assertTrue(target.range.isEmpty())

        val kotlin = requireNotNull(detector.detectTestFolder(sources("src/jvmTest/kotlin/com/acme", "A.kt"), module))
        assertEquals("com.acme", kotlin.qualifiedName)
        assertEquals(CodeLanguage.KOTLIN, kotlin.language)
        val parent = requireNotNull(detector.detectTestFolder(module.resolve("src/test/java/com"), module))
        assertEquals("com", parent.qualifiedName)
    }

    @Test
    fun `offers a whole test source set, named after it`() {
        sources("src/test/kotlin/com/acme", "A.kt")
        sources("src/jvmTest/kotlin", "B.kt")
        sources("src/testDebug/java", "C.java")
        sources("src/integrationTest/java/it", "D.java")
        fun detect(relative: String) = requireNotNull(detector.detectTestFolder(module.resolve(relative), module))
        assertEquals(listOf("test", "jvmTest", "testDebug", "integrationTest"), listOf("src/test", "src/jvmTest", "src/testDebug/java", "src/integrationTest").map { detect(it).displayName })
        assertEquals(listOf("", "", "", ""), listOf("src/test", "src/jvmTest/kotlin", "src/testDebug", "src/integrationTest/java").map { detect(it).qualifiedName })
        assertEquals(CodeLanguage.KOTLIN, detect("src/test").language)
        assertEquals(CodeLanguage.JAVA, detect("src/testDebug").language)
    }

    @Test
    fun `offers nothing for main sources, resources, other folders or folders without sources`() {
        val folders = listOf(
            sources("src/main/java/com/acme", "App.java"),
            sources("src/test/resources/data", "A.java"),
            sources("src/test/java/com/not-a-package", "A.java"),
            sources("src/test/java/com/acme/empty", "notes.txt", "build.kts"),
            sources("src/test/java/com/acme/none"),
            sources("scripts", "A.java"),
            module,
        )
        folders.forEach { assertNull(detector.detectTestFolder(it, module), "$it") }
        assertNull(detector.detectTestFolder(tmp.resolve("other/src/test/java"), module))
        assertNull(detector.detectTestFolder(Files.writeString(module.resolve("src/test/java/com/acme/A.java"), ""), module))
        assertNull(detector.detectTestFolder(module.resolve("src/test/java/com/acme/missing"), module))
    }

    @Test
    fun `finds a test folder's tests in its sub-packages`() {
        sources("src/test/java/com/acme/deep/er", "DeepTest.java")
        val target = requireNotNull(detector.detectTestFolder(module.resolve("src/test/java/com/acme"), module))
        assertEquals("com.acme", target.qualifiedName)
    }

    @Test
    fun `finds JUnit test classes and methods in Java, including nested classes`() {
        assertEquals(
            listOf(
                "TEST_CLASS | CalculatorTest | com.acme.CalculatorTest",
                "TEST_METHOD | CalculatorTest.addsNumbers | com.acme.CalculatorTest | addsNumbers",
                "TEST_METHOD | CalculatorTest.addsMany | com.acme.CalculatorTest | addsMany",
                "TEST_CLASS | CalculatorTest.Division | com.acme.CalculatorTest\$Division",
                "TEST_METHOD | CalculatorTest.Division.dividesByZero | com.acme.CalculatorTest\$Division | dividesByZero",
            ),
            detect("CalculatorTest.java", JAVA_TESTS).summary(),
        )
    }

    @Test
    fun `marks nested targets and their outer class`() {
        val nested = detect("CalculatorTest.java", JAVA_TESTS).last()
        assertEquals(JvmTargetExtras("com.acme.CalculatorTest", isNested = true, isSpringBootApplication = false), nested.extras)
    }

    @Test
    fun `finds Java mains, preferring static main with arguments`() {
        assertEquals(
            listOf(
                "APPLICATION | App | com.acme.App",
                "APPLICATION | App.Tool | com.acme.App\$Tool",
                "APPLICATION | Launcher | com.acme.Launcher",
            ),
            detect("App.java", JAVA_MAIN).summary(),
        )
        val main = detect("App.java", JAVA_MAIN).first()
        assertEquals(JAVA_MAIN.indexOf("main(String... args)"), main.nameOffset)
    }

    @Test
    fun `finds Java 25 instance mains and compact source files`() {
        val instance = "class Hello {\n    void main() {\n        IO.println(\"Hi\");\n    }\n}\n"
        assertEquals(listOf("APPLICATION | Hello | Hello"), detect("Hello.java", instance).summary())
        val compact = "void main() {\n    IO.println(\"Hi\");\n}\n"
        assertEquals(listOf("APPLICATION | Script | Script"), detect("Script.java", compact).summary())
        val abstractClass = "abstract class Base {\n    void main() {}\n}\n"
        assertEquals(emptyList(), detect("Base.java", abstractClass))
    }

    @Test
    fun `ignores code inside strings, text blocks, comments and expressions`() {
        assertEquals(listOf("TEST_CLASS | Tricky | Tricky", "TEST_METHOD | Tricky.real | Tricky | real"), detect("Tricky.java", JAVA_TRICKY).summary())
    }

    @Test
    fun `finds Kotlin tests, with backtick names and Kotest specs`() {
        assertEquals(
            listOf(
                "TEST_CLASS | CalculatorTest | com.acme.CalculatorTest",
                "TEST_METHOD | CalculatorTest.adds numbers | com.acme.CalculatorTest | adds numbers",
                "TEST_METHOD | CalculatorTest.subtracts | com.acme.CalculatorTest | subtracts",
                "TEST_CLASS | CalculatorTest.Division | com.acme.CalculatorTest\$Division",
                "TEST_METHOD | CalculatorTest.Division.divides | com.acme.CalculatorTest\$Division | divides",
                "TEST_CLASS | CalculatorSpec | com.acme.CalculatorSpec",
            ),
            detect("CalculatorTest.kt", KOTLIN_TESTS).summary(),
        )
    }

    @Test
    fun `finds Kotlin top-level, object and companion mains`() {
        assertEquals(
            listOf(
                "APPLICATION | Tool | com.acme.Tool",
                "APPLICATION | Server | com.acme.Server",
                "APPLICATION | AppKt | com.acme.AppKt",
            ),
            detect("App.kt", KOTLIN_MAIN).summary(),
        )
    }

    @Test
    fun `names the Kotlin file class after @file JvmName or the file name`() {
        val withJvmName = "@file:JvmName(\"Launcher\")\npackage com.acme\n\nfun main() = println(\"hi\")\n"
        assertEquals(listOf("APPLICATION | Launcher | com.acme.Launcher"), detect("App.kt", withJvmName).summary())
        assertEquals(listOf("APPLICATION | App_mainKt | App_mainKt"), detect("app-main.kt", "fun main() {}\n").summary())
        assertEquals("ÜberKt", JvmRunTargetDetector.kotlinFacadeName("über"))
    }

    @Test
    fun `skips extension mains, mains with other parameters, and scripts`() {
        assertEquals(emptyList(), detect("A.kt", "fun String.main() {}\nfun main(x: Int) {}\n"))
        assertEquals(emptyList(), detect("build.gradle.kts", "fun main() {}\n"))
        assertEquals(emptyList(), detect("A.java", "class A { static int main(String[] a) { return 0; } }"))
    }

    @Test
    fun `skips disabled, abstract and private tests`() {
        val text = """
            import org.junit.jupiter.api.*;

            @Disabled
            class Off { @Test void a() {} }

            abstract class Base { @Test void b() {} }

            class Mixed {
                @Test @Disabled void off() {}
                @Test private void hidden() {}
                @Test void on() {}
            }
        """.trimIndent()
        assertEquals(listOf("TEST_CLASS | Mixed | Mixed", "TEST_METHOD | Mixed.on | Mixed | on"), detect("Off.java", text).summary())
    }

    @Test
    fun `flags the main of a Spring Boot application`() {
        val text = """
            package com.acme

            @SpringBootApplication
            class DemoApplication

            fun main(args: Array<String>) {
                runApplication<DemoApplication>(*args)
            }
        """.trimIndent()
        val target = detect("DemoApplication.kt", text).single()
        assertEquals("com.acme.DemoApplicationKt", target.qualifiedName)
        assertTrue((target.extras as JvmTargetExtras).isSpringBootApplication)
    }

    @Test
    fun `covers the whole declaration, from its first annotation`() {
        val target = detect("CalculatorTest.java", JAVA_TESTS)[1]
        assertEquals(JAVA_TESTS.indexOf("@Test"), target.range.first)
        assertEquals(JAVA_TESTS.indexOf("}", JAVA_TESTS.indexOf("addsNumbers")) + 1, target.range.last)
    }

    private companion object {
        val JAVA_TESTS = """
            package com.acme;

            import org.junit.jupiter.api.Nested;
            import org.junit.jupiter.api.Test;
            import org.junit.jupiter.params.ParameterizedTest;

            class CalculatorTest {
                private final Calculator calculator = new Calculator();

                @Test
                void addsNumbers() {
                    assertEquals(3, calculator.add(1, 2));
                }

                @ParameterizedTest
                @ValueSource(ints = {1, 2, 3})
                public void addsMany(int value) {
                    assertTrue(calculator.add(value, 0) > 0);
                }

                void helper() {}

                @Nested
                class Division {
                    @Test
                    void dividesByZero() {
                        assertThrows(ArithmeticException.class, () -> calculator.divide(1, 0));
                    }
                }
            }
        """.trimIndent()

        val JAVA_MAIN = """
            package com.acme;

            public class App {
                static final String NAME = "app";

                public static void main(String... args) {
                    System.out.println(NAME);
                }

                void main() {}

                static class Tool {
                    public static void main(final java.lang.String args[]) {}
                }
            }

            interface Launcher {
                static void main(String[] args) {}
            }
        """.trimIndent()

        val JAVA_TRICKY = """
            import org.junit.Test;

            // @Test void commented() {}
            /* class Fake { @Test void fake() {} } */
            public class Tricky {
                private static final String TEXT = ""${'"'}
                    class Hidden { @Test void hidden() {} }
                    ""${'"'};
                private final Class<?> type = Tricky.class;
                private final Runnable task = new Runnable() {
                    @Test public void notATest() {}
                    public void run() {}
                };
                private final char brace = '{';

                @Test(expected = IllegalStateException.class)
                public void real() {
                    String s = "}";
                }
            }
        """.trimIndent()

        val KOTLIN_TESTS = """
            package com.acme

            import io.kotest.core.spec.style.FunSpec
            import org.junit.jupiter.api.Nested
            import org.junit.jupiter.api.Test
            import kotlin.test.assertEquals

            /* outer /* nested comment with fun main() */ still comment */
            class CalculatorTest {
                private val calculator = Calculator()
                private val label = "${'$'}{calculator.name} }"
                private val raw = ""${'"'}
                    @Test fun fake() {}
                ""${'"'}

                @Test
                fun `adds numbers`() {
                    assertEquals(3, calculator.add(1, 2))
                }

                @Test fun subtracts() = assertEquals(1, calculator.subtract(2, 1))

                fun helper(): Int = 1

                @Nested
                inner class Division {
                    @Test
                    fun divides() {}
                }
            }

            class CalculatorSpec : FunSpec({
                test("adds") { }
            })
        """.trimIndent()

        val KOTLIN_MAIN = """
            package com.acme

            object Tool {
                @JvmStatic
                fun main(args: Array<String>) {}
            }

            class Server {
                companion object {
                    @JvmStatic fun main(vararg args: String) {}
                }
            }

            suspend fun main() = coroutineScope {
                launch { println("hi") }
            }
        """.trimIndent()
    }
}
