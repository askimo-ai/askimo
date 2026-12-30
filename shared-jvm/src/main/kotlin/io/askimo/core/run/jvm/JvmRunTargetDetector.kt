/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.RunTarget
import io.askimo.core.run.RunTargetDetector
import io.askimo.core.run.RunTargetKind
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Finds mains and tests in Java and Kotlin files: JUnit 4 and 5, TestNG, and Kotest specs; Java `static void main`,
 * Java 25 instance and compact-file mains, Kotlin top-level `main`, and `@JvmStatic main` in objects.
 */
class JvmRunTargetDetector : RunTargetDetector {
    private class Scope(
        val file: Path,
        val language: CodeLanguage,
        val packageName: String,
        val isSpringBoot: Boolean,
    ) {
        val targets = mutableListOf<RunTarget>()

        fun qualify(binaryName: String): String = if (packageName.isEmpty()) binaryName else "$packageName.$binaryName"
    }

    /** A type and the types it is nested in, outermost first. */
    private class TypePath(val chain: List<JvmTypeDecl>) {
        val type: JvmTypeDecl get() = chain.last()
        val binaryName: String get() = chain.joinToString("$") { it.name }
        val displayName: String get() = chain.joinToString(".") { it.name }
        val isNested: Boolean get() = chain.size > 1

        fun child(type: JvmTypeDecl): TypePath = TypePath(chain + type)
    }

    override fun detect(file: Path, text: String, language: CodeLanguage): List<RunTarget> {
        if (language != CodeLanguage.JAVA && language != CodeLanguage.KOTLIN) return emptyList()
        val fileName = file.fileName?.toString() ?: return emptyList()
        if (fileName.endsWith(".kts", ignoreCase = true)) return emptyList()
        val outline = JvmSourceScanner.scan(text, isKotlin = language == CodeLanguage.KOTLIN)
        val scope = Scope(file, language, outline.packageName, isSpringBoot = outline.types.any { SPRING_BOOT_APPLICATION in it.annotations })
        for (type in outline.types) {
            collectType(TypePath(listOf(type)), disabled = false, scope)
        }
        collectTopLevelMain(outline, fileName.substringBeforeLast('.'), isKotlin = language == CodeLanguage.KOTLIN, scope)
        return scope.targets.sortedWith(compareBy<RunTarget> { it.range.first }.thenByDescending { it.range.last })
    }

    /**
     * A folder is a test folder when it is a test source set (`src/test`, `src/jvmTest`, `src/testDebug`) or a
     * package folder under its `java` or `kotlin` root, and it holds at least one Java or Kotlin file. The package
     * is read from the folder names, as Gradle and Maven do for a filter.
     */
    override fun detectTestFolder(directory: Path, module: Path): RunTarget? {
        val folder = directory.toAbsolutePath().normalize()
        val moduleRoot = module.toAbsolutePath().normalize()
        if (!folder.startsWith(moduleRoot) || !Files.isDirectory(folder)) return null
        val names = moduleRoot.relativize(folder).map { it.toString() }
        if (names.size < 2 || names[0] != "src" || !isTestSourceSet(names[1])) return null
        if (names.size > 2 && names[2] != "java" && names[2] != "kotlin") return null
        val packageNames = names.drop(3)
        if (!packageNames.all(::isPackageName) || !hasSources(folder)) return null
        val sourceSet = names[1]
        val isKotlin = if (names.size > 2) names[2] == "kotlin" else Files.isDirectory(folder.resolve("kotlin"))
        return RunTarget(
            kind = RunTargetKind.TEST_DIRECTORY,
            file = folder,
            language = if (isKotlin) CodeLanguage.KOTLIN else CodeLanguage.JAVA,
            displayName = packageNames.lastOrNull() ?: sourceSet,
            qualifiedName = packageNames.joinToString("."),
            range = IntRange.EMPTY,
            nameOffset = 0,
        )
    }

    private fun isTestSourceSet(name: String): Boolean = name == "test" || name.endsWith("Test") || TEST_PREFIXED_SOURCE_SET.matches(name)

    private fun isPackageName(name: String): Boolean = name.isNotEmpty() &&
        Character.isJavaIdentifierStart(name.first()) &&
        name.all { Character.isJavaIdentifierPart(it) }

    private fun hasSources(folder: Path): Boolean = try {
        Files.walk(folder).use { entries ->
            entries.limit(MAX_FOLDER_ENTRIES).anyMatch { Files.isRegularFile(it) && it.fileName.toString().substringAfterLast('.', "") in SOURCE_EXTENSIONS }
        }
    } catch (_: IOException) {
        false
    } catch (_: UncheckedIOException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun collectType(path: TypePath, disabled: Boolean, scope: Scope) {
        val type = path.type
        val isDisabled = disabled || type.annotations.any { it in DISABLED_ANNOTATIONS }
        if (!isDisabled && isTestClass(type)) addTests(path, scope)
        collectMain(path, scope)
        for (nested in type.types) {
            collectType(path.child(nested), isDisabled, scope)
        }
    }

    private fun isRunnableTestType(type: JvmTypeDecl): Boolean = type.kind == JvmTypeKind.CLASS && "abstract" !in type.modifiers && "sealed" !in type.modifiers

    private fun isKotestSpec(type: JvmTypeDecl): Boolean = type.headerNames.any { it in KOTEST_SPECS }

    private fun testFunctions(type: JvmTypeDecl): List<JvmFunctionDecl> = type.functions.filter { function ->
        function.annotations.any { it in TEST_ANNOTATIONS } &&
            function.annotations.none { it in DISABLED_ANNOTATIONS } &&
            "private" !in function.modifiers
    }

    /** It, or a class nested in it, has tests. */
    private fun isTestClass(type: JvmTypeDecl): Boolean {
        if (!isRunnableTestType(type)) return false
        if (isKotestSpec(type) || testFunctions(type).isNotEmpty()) return true
        return type.types.any { it.annotations.none { annotation -> annotation in DISABLED_ANNOTATIONS } && isTestClass(it) }
    }

    private fun addTests(path: TypePath, scope: Scope) {
        val type = path.type
        val extras = extras(path, scope, isApplication = false)
        val qualifiedName = scope.qualify(path.binaryName)
        scope.targets += RunTarget(
            kind = RunTargetKind.TEST_CLASS,
            file = scope.file,
            language = scope.language,
            displayName = path.displayName,
            qualifiedName = qualifiedName,
            range = type.range,
            nameOffset = type.nameOffset,
            extras = extras,
        )
        if (isKotestSpec(type)) return
        for (function in testFunctions(type)) {
            scope.targets += RunTarget(
                kind = RunTargetKind.TEST_METHOD,
                file = scope.file,
                language = scope.language,
                displayName = "${path.displayName}.${function.name}",
                qualifiedName = qualifiedName,
                member = function.name,
                range = function.range,
                nameOffset = function.nameOffset,
                extras = extras,
            )
        }
    }

    private fun collectMain(path: TypePath, scope: Scope) {
        val type = path.type
        val main = if (scope.language == CodeLanguage.JAVA) {
            javaMain(type, topLevel = !path.isNested)
        } else {
            type.functions.firstOrNull { type.kind == JvmTypeKind.OBJECT && isKotlinStaticMain(it) }
        } ?: return
        // A companion's main runs as a static method of the class that holds it.
        val owner = if ("companion" in type.modifiers && path.isNested) TypePath(path.chain.dropLast(1)) else path
        addMain(owner, main, scope)
    }

    private fun addMain(owner: TypePath, main: JvmFunctionDecl, scope: Scope) {
        scope.targets += RunTarget(
            kind = RunTargetKind.APPLICATION,
            file = scope.file,
            language = scope.language,
            displayName = owner.displayName,
            qualifiedName = scope.qualify(owner.binaryName),
            range = main.range,
            nameOffset = main.nameOffset,
            extras = extras(owner, scope, isApplication = true),
        )
    }

    /**
     * The main the JVM would launch: `static void main(String[])` first, then the Java 25 forms. Instance mains
     * need a top-level, non-abstract class.
     */
    private fun javaMain(type: JvmTypeDecl, topLevel: Boolean): JvmFunctionDecl? {
        val candidates = type.functions.filter { isJavaMainShape(it) }
        val canRunInstance = topLevel && type.kind == JvmTypeKind.CLASS && "abstract" !in type.modifiers
        return candidates.sortedBy { javaMainRank(it) }
            .firstOrNull { "static" in it.modifiers || canRunInstance }
    }

    private fun javaMainRank(function: JvmFunctionDecl): Int {
        val static = if ("static" in function.modifiers) 0 else 2
        val args = if (function.parameters.isEmpty()) 1 else 0
        return static + args
    }

    private fun isJavaMainShape(function: JvmFunctionDecl): Boolean = function.name == "main" &&
        function.returnType == "void" &&
        "private" !in function.modifiers &&
        (function.parameters.isEmpty() || (function.parameters.size == 1 && isJavaStringArray(function.parameters[0])))

    /** `String[] args`, `String... args` or `String args[]`, optionally `final` and with `java.lang.`. */
    private fun isJavaStringArray(parameter: List<String>): Boolean {
        val tokens = stripPrefix(withoutAnnotations(parameter).filterNot { it == "final" }, JAVA_LANG_PREFIX)
        if (tokens.firstOrNull() != "String") return false
        val rest = tokens.drop(1)
        return when (rest.size) {
            3 -> rest.take(2) == BRACKETS || rest.drop(1) == BRACKETS
            4 -> rest.take(3) == ELLIPSIS
            else -> false
        }
    }

    private fun collectTopLevelMain(outline: JvmOutline, baseName: String, isKotlin: Boolean, scope: Scope) {
        val main = if (isKotlin) {
            outline.functions.firstOrNull { isKotlinTopLevelMain(it) }
        } else {
            outline.functions.filter { isJavaMainShape(it) }.minByOrNull { javaMainRank(it) }
        } ?: return
        val className = if (isKotlin) outline.jvmName ?: kotlinFacadeName(baseName) else baseName
        scope.targets += RunTarget(
            kind = RunTargetKind.APPLICATION,
            file = scope.file,
            language = scope.language,
            displayName = className,
            qualifiedName = scope.qualify(className),
            range = main.range,
            nameOffset = main.nameOffset,
            extras = JvmTargetExtras(scope.qualify(className), isNested = false, isSpringBootApplication = scope.isSpringBoot),
        )
    }

    private fun isKotlinTopLevelMain(function: JvmFunctionDecl): Boolean = function.name == "main" &&
        !function.hasReceiver &&
        (function.parameters.isEmpty() || (function.parameters.size == 1 && isKotlinStringArray(function.parameters[0])))

    private fun isKotlinStaticMain(function: JvmFunctionDecl): Boolean = function.name == "main" &&
        !function.hasReceiver &&
        JVM_STATIC in function.annotations &&
        function.parameters.size == 1 &&
        isKotlinStringArray(function.parameters[0])

    /** `args: Array<String>` or `vararg args: String`, with or without `kotlin.`. */
    private fun isKotlinStringArray(parameter: List<String>): Boolean {
        val tokens = withoutAnnotations(parameter).filterNot { it == "kotlin" || it == "." }
        val array = listOf(":", "Array", "<", "String", ">")
        val vararg = listOf(":", "String")
        return when {
            tokens.firstOrNull() == "vararg" -> tokens.size == 4 && tokens.drop(2) == vararg
            else -> tokens.size == 6 && tokens.drop(1) == array
        }
    }

    private fun withoutAnnotations(parameter: List<String>): List<String> {
        val result = mutableListOf<String>()
        var index = 0
        while (index < parameter.size) {
            if (parameter[index] == "@") {
                index += 2
                if (parameter.getOrNull(index) == "(") index = skipParens(parameter, index)
            } else {
                result += parameter[index]
                index++
            }
        }
        return result
    }

    private fun skipParens(parameter: List<String>, from: Int): Int {
        var depth = 0
        var index = from
        while (index < parameter.size) {
            if (parameter[index] == "(") depth++
            if (parameter[index] == ")") depth--
            index++
            if (depth == 0) break
        }
        return index
    }

    private fun stripPrefix(tokens: List<String>, prefix: List<String>): List<String> = if (tokens.take(prefix.size) == prefix) tokens.drop(prefix.size) else tokens

    private fun extras(path: TypePath, scope: Scope, isApplication: Boolean) = JvmTargetExtras(
        topLevelClass = scope.qualify(path.chain.first().name),
        isNested = path.isNested,
        isSpringBootApplication = isApplication && scope.isSpringBoot,
    )

    companion object {
        private val TEST_ANNOTATIONS = setOf("Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate")
        private val DISABLED_ANNOTATIONS = setOf("Disabled", "Ignore")
        private val KOTEST_SPECS = setOf(
            "FunSpec", "StringSpec", "DescribeSpec", "BehaviorSpec", "ShouldSpec", "WordSpec", "FreeSpec",
            "FeatureSpec", "ExpectSpec", "AnnotationSpec",
        )
        private val SOURCE_EXTENSIONS = setOf("java", "kt")
        private val TEST_PREFIXED_SOURCE_SET = Regex("test[A-Z].*")
        private const val MAX_FOLDER_ENTRIES = 10_000L
        private const val SPRING_BOOT_APPLICATION = "SpringBootApplication"
        private const val JVM_STATIC = "JvmStatic"
        private val JAVA_LANG_PREFIX = listOf("java", ".", "lang", ".")
        private val BRACKETS = listOf("[", "]")
        private val ELLIPSIS = listOf(".", ".", ".")

        /** The class Kotlin compiles a file's top-level functions into: `app-main.kt` becomes `App_mainKt`. */
        fun kotlinFacadeName(baseName: String): String {
            val cleaned = baseName.replace(Regex("[^\\p{L}\\p{Digit}]"), "_")
            return cleaned.replaceFirstChar { it.uppercaseChar() } + "Kt"
        }
    }
}
