/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import com.lemonappdev.konsist.api.declaration.KoImportDeclaration
import com.lemonappdev.konsist.api.verify.KoAssertScope
import com.lemonappdev.konsist.api.verify.assertTrue
import org.junit.jupiter.api.Test

/**
 * Checks the package structure rule, `askimo-app/agents/rules/package-structure.md`, on the production
 * sources of `desktop-shared`. The layer checks cover [NORMALIZED_FEATURES]; add a feature there once it
 * follows the rule. The fully qualified name check covers every UI file, so such a name can't hide an import
 * from the import checks. Outside Compose, only `model`'s libraries are checked: `model` holds pure code, while
 * `state` and `action` may use other libraries.
 *
 * Package cycles need no check of their own: inside a normalized feature, imports point only down a layer
 * and toward `common`, and shared packages never import features.
 */
class UiPackageStructureTest {
    @Test
    fun `every UI package has a kind and normalized features hold only layer packages`() {
        uiFiles.assertTrue(strict = true, additionalMessage = rule("Step 2 and Always layered")) { file ->
            report(packageProblems(file))
        }
    }

    @Test
    fun `layers import only lower layers and the libraries their layer allows`() {
        normalizedFiles.assertTrue(strict = true, additionalMessage = rule("Step 4")) { file ->
            report(layerProblems(file))
        }
    }

    @Test
    fun `features, sub-features and shared packages import only what they may`() {
        uiFiles.assertTrue(strict = true, additionalMessage = rule("Step 2 and Step 3")) { file ->
            report(isolationProblems(file))
        }
    }

    @Test
    fun `UI code refers to UI packages only through imports`() {
        uiFiles.assertTrue(strict = true, additionalMessage = rule("Hard rules: no fully qualified names")) { file ->
            report(qualifiedNameProblems(file))
        }
    }

    private fun KoAssertScope.report(problems: List<String>): Boolean {
        problems.forEach { addFailureReason(it) }
        return problems.isEmpty()
    }

    private companion object {
        const val UI = "io.askimo.ui"
        const val COMMON = "common"

        val COMPOSITION_ROOTS = setOf("shell")
        val FEATURES = setOf(
            "agent", "bookmarks", "chat", "discover", "mcp", "onboarding", "plan", "session", "settings", "terminal",
        )
        val SHARED = setOf("common", "service", "util", "voice")
        val NORMALIZED_FEATURES = setOf("agent")

        val MODEL_COMPOSE = listOf("androidx.compose.ui.text.", "androidx.compose.ui.unit.", "androidx.compose.ui.geometry.")
        const val COMPOSE_RUNTIME = "androidx.compose.runtime."
        const val FOUNDATION = "androidx.compose.foundation."
        val MODEL_LIBRARIES = listOf("io.askimo.core.", "$UI.", "kotlin.", "kotlinx.", "java.", "javax.", "jdk.")

        val uiFiles: List<KoFileDeclaration> by lazy {
            Konsist.scopeFromProduction(moduleName = "desktop-shared").files
                .filter { it.packageName == UI || it.packageName.startsWith("$UI.") }
        }
        val normalizedFiles: List<KoFileDeclaration> by lazy {
            uiFiles.filter { topLevel(it.packageName) in NORMALIZED_FEATURES }.also { files ->
                val missing = NORMALIZED_FEATURES - files.map { topLevel(it.packageName) }.toSet()
                check(missing.isEmpty()) { "No sources found for the normalized features $missing" }
            }
        }

        val qualifiedUiName = Regex("""\bio\.askimo\.ui\.[\w.]+""")

        /** The line of an import, from its location `path:line:column`. */
        val KoImportDeclaration.line: String get() = location.substringBeforeLast(':').substringAfterLast(':')

        fun rule(section: String) = "See askimo-app/agents/rules/package-structure.md, $section."

        val KoFileDeclaration.packageName: String get() = packagee?.name.orEmpty()

        /** `agent` for `io.askimo.ui.agent.git.model` or `io.askimo.ui.agent.git.model.GitRef`. */
        fun topLevel(name: String): String = name.removePrefix("$UI.").substringBefore('.')

        fun packageProblems(file: KoFileDeclaration): List<String> {
            val name = file.packageName
            val top = topLevel(name)
            return when {
                name == UI -> listOf("the file sits directly in $UI")

                top !in COMPOSITION_ROOTS + FEATURES + SHARED ->
                    listOf("$UI.$top has no package kind; add it to the Step 2 table")

                top in NORMALIZED_FEATURES && layerPackage(name) == null ->
                    listOf("$name is not $UI.$top[.<subfeature>|.common].<layer>")

                else -> emptyList()
            }
        }

        fun layerProblems(file: KoFileDeclaration): List<String> {
            val source = layerPackage(file.packageName) ?: return emptyList()
            return file.imports.mapNotNull { import ->
                layerProblem(source, import.name)?.let { "line ${import.line}: imports ${import.name}: $it" }
            }
        }

        fun layerProblem(source: LayerPackage, name: String): String? {
            val layer = source.layer
            val target = if (topLevel(name) == source.feature) layerPackageOfImport(name) else null
            return when {
                target != null && target.layer > layer -> "${layer.segment} imports only ${layer.lowerLayers()}"

                name.startsWith("androidx.compose.") && !layer.allowsCompose(name) ->
                    "${layer.segment} may not import this part of Compose"

                layer == Layer.MODEL && name.startsWith("kotlinx.coroutines.") -> "model holds no coroutines"

                layer == Layer.MODEL && !name.startsWith("androidx.compose.") && MODEL_LIBRARIES.none(name::startsWith) ->
                    "model imports only the core, Kotlin, official kotlinx libraries, the JDK and Compose value types"

                else -> null
            }
        }

        fun isolationProblems(file: KoFileDeclaration): List<String> {
            val source = file.packageName
            return file.imports.filter { it.name.startsWith("$UI.") }.mapNotNull { import ->
                isolationProblem(source, import.name)?.let { "line ${import.line}: imports ${import.name}: $it" }
            }
        }

        fun isolationProblem(source: String, name: String): String? {
            val top = topLevel(source)
            val targetTop = topLevel(name)
            return when {
                targetTop == top -> if (top in NORMALIZED_FEATURES) partProblem(source, name) else null
                targetTop in SHARED -> null
                top in SHARED -> "shared packages import only shared packages and the core"
                top in NORMALIZED_FEATURES -> "features never import each other or shell"
                top in FEATURES && targetTop in NORMALIZED_FEATURES -> "features never import each other"
                else -> null
            }
        }

        fun partProblem(source: String, name: String): String? {
            val from = layerPackage(source) ?: return null
            val to = layerPackageOfImport(name) ?: return null
            return when {
                from.part == null || from.part == to.part -> null
                from.part == COMMON -> "${from.feature}.common imports nothing else from its feature"
                to.part == COMMON -> null
                else -> "a sub-feature imports only itself and ${from.feature}.common, not a sibling or the feature's own layers"
            }
        }

        fun qualifiedNameProblems(file: KoFileDeclaration): List<String> = codeOnly(file.text).lineSequence()
            .withIndex()
            .filterNot { (_, line) -> line.startsWith("package ") || line.startsWith("import ") }
            .flatMap { (index, line) ->
                qualifiedUiName.findAll(line).map { "line ${index + 1}: refers to ${it.value} by its fully qualified name" }
            }
            .toList()

        /** A package `io.askimo.ui.<feature>[.<part>].<layer>`; [part] is a sub-feature, `common`, or null. */
        data class LayerPackage(val feature: String, val part: String?, val layer: Layer)

        enum class Layer {
            MODEL,
            ACTION,
            STATE,
            VIEW,
            ;

            val segment = name.lowercase()

            fun lowerLayers(): String = entries.filter { it <= this }.joinToString { it.segment }

            fun allowsCompose(name: String): Boolean = when (this) {
                MODEL -> MODEL_COMPOSE.any(name::startsWith)
                ACTION -> name.startsWith(COMPOSE_RUNTIME) || MODEL.allowsCompose(name)
                STATE -> ACTION.allowsCompose(name) || (name.startsWith(FOUNDATION) && name.endsWith("State"))
                VIEW -> true
            }
        }

        fun layerPackage(name: String): LayerPackage? {
            if (!name.startsWith("$UI.")) return null
            val segments = name.removePrefix("$UI.").split('.')
            val layers = Layer.entries.associateBy { it.segment }
            return when (segments.size) {
                2 -> layers[segments[1]]?.let { LayerPackage(segments[0], null, it) }
                3 -> if (segments[1] in layers) null else layers[segments[2]]?.let { LayerPackage(segments[0], segments[1], it) }
                else -> null
            }
        }

        /** The layer package an import points into, from the shortest prefix of its name that is one. */
        fun layerPackageOfImport(name: String): LayerPackage? {
            val segments = name.split('.')
            return (1..segments.size).firstNotNullOfOrNull { layerPackage(segments.take(it).joinToString(".")) }
        }

        /** [text] with comments and string literals blanked out, keeping its line breaks. */
        fun codeOnly(text: String): String {
            val code = StringBuilder(text.length)
            var i = 0
            fun skipTo(end: Int) {
                text.substring(i, end).forEach { code.append(if (it == '\n') '\n' else ' ') }
                i = end
            }
            while (i < text.length) {
                when {
                    text.startsWith("//", i) -> skipTo(text.indexOf('\n', i).takeIf { it >= 0 } ?: text.length)
                    text.startsWith("/*", i) -> skipTo(blockCommentEnd(text, i))
                    text.startsWith("\"\"\"", i) -> skipTo(text.indexOf("\"\"\"", i + 3).let { if (it < 0) text.length else it + 3 })
                    text[i] == '"' || text[i] == '\'' -> skipTo(quotedEnd(text, i))
                    else -> code.append(text[i++])
                }
            }
            return code.toString()
        }

        /** The index after the block comment at [start]; Kotlin block comments nest. */
        fun blockCommentEnd(text: String, start: Int): Int {
            var depth = 0
            var i = start
            while (i < text.length) {
                when {
                    text.startsWith("/*", i) -> {
                        depth++
                        i += 2
                    }

                    text.startsWith("*/", i) -> {
                        depth--
                        i += 2
                        if (depth == 0) return i
                    }

                    else -> i++
                }
            }
            return text.length
        }

        /** The index after the string or char literal at [start], which opens with a quote. */
        fun quotedEnd(text: String, start: Int): Int {
            val quote = text[start]
            var i = start + 1
            while (i < text.length && text[i] != quote && text[i] != '\n') i += if (text[i] == '\\') 2 else 1
            return minOf(i + 1, text.length)
        }
    }
}
