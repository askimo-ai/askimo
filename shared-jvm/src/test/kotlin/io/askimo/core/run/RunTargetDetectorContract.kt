/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import io.askimo.core.language.CodeLanguage
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Checks every [RunTargetDetector] must pass. A language's detector test extends this class and lists sample
 * files; the checks then run against each sample and against broken, half-typed copies of it.
 */
abstract class RunTargetDetectorContract {
    protected abstract val detector: RunTargetDetector

    /** Source files with at least one target each, by file name, such as `CalculatorTest.java`. */
    protected abstract val samples: Map<String, String>

    /** A language the detector does not handle. */
    protected abstract val otherLanguage: CodeLanguage

    private fun detect(fileName: String, text: String): List<RunTarget> {
        val file = Path.of("/work/project/src/main/java").resolve(fileName)
        val language = requireNotNull(CodeLanguage.fromPath(file)) { "No language for $fileName" }
        return detector.detect(file, text, language)
    }

    @Test
    fun `finds targets in every sample`() {
        for ((name, text) in samples) {
            assertTrue(detect(name, text).isNotEmpty(), "No targets in $name")
        }
    }

    @Test
    fun `keeps ranges and name offsets inside the text`() {
        for ((name, text) in samples) {
            for (target in detect(name, text)) {
                assertTrue(target.range.first >= 0 && target.range.last <= text.length, "$name: ${target.displayName} range ${target.range}")
                assertTrue(target.nameOffset in target.range, "$name: ${target.displayName} name offset ${target.nameOffset} outside ${target.range}")
            }
        }
    }

    @Test
    fun `lists targets in source order, an enclosing target first`() {
        for ((name, text) in samples) {
            val targets = detect(name, text)
            val sorted = targets.sortedWith(compareBy<RunTarget> { it.range.first }.thenByDescending { it.range.last })
            assertEquals(sorted, targets, name)
        }
    }

    @Test
    fun `never fails on half-typed code`() {
        for ((name, text) in samples) {
            for (end in text.indices step 7) {
                detect(name, text.substring(0, end))
                detect(name, text.removeRange(end, minOf(text.length, end + 3)))
            }
        }
    }

    @Test
    fun `finds nothing in empty files or other languages`() {
        for ((name, text) in samples) {
            assertEquals(emptyList(), detect(name, ""))
            assertEquals(emptyList(), detector.detect(Path.of("/work/$name"), text, otherLanguage))
        }
    }
}
