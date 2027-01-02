/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import io.askimo.core.chat.service.DirectiveImportResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText

class DirectiveFileOperationsTest {
    @Test
    fun `import reads the selected file and returns callback counts`(@TempDir dir: Path) = runBlocking {
        val source = dir.resolve("directives.json").apply { writeText("""{"directives":[]}""") }
        val counts = DirectiveImportResult(imported = 2, renamed = 1, skipped = 3)
        var imported: String? = null

        val outcome = importDirectiveFile({ source.toString() }) { json ->
            imported = json
            counts
        }

        assertEquals(DirectiveImportOutcome.Success(counts), outcome)
        assertEquals("""{"directives":[]}""", imported)
    }

    @Test
    fun `import handles cancelled selection and file or callback errors`(@TempDir dir: Path) = runBlocking {
        var called = false
        val cancelled = importDirectiveFile({ null }) {
            called = true
            DirectiveImportResult(0, 0, 0)
        }
        assertEquals(DirectiveImportOutcome.Cancelled, cancelled)
        assertFalse(called)
        assertEquals(DirectiveImportOutcome.Failure, importDirectiveFile({ dir.resolve("missing.json").toString() }) { error("not called") })
        val source = dir.resolve("directives.json").apply { writeText("{}") }
        assertEquals(DirectiveImportOutcome.Failure, importDirectiveFile({ source.toString() }) { error("invalid JSON") })
    }

    @Test
    fun `import propagates cancellation and picker errors`(@TempDir dir: Path) {
        val source = dir.resolve("directives.json").apply { writeText("{}") }
        assertThrows(CancellationException::class.java) {
            runBlocking { importDirectiveFile({ source.toString() }) { throw CancellationException("cancelled") } }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { importDirectiveFile({ error("picker failed") }) { DirectiveImportResult(0, 0, 0) } }
        }
    }

    @Test
    fun `export writes the callback result only after file selection`(@TempDir dir: Path) = runBlocking {
        var calls = 0
        exportDirectives({ null }) {
            calls++
            "unused"
        }
        assertEquals(0, calls)

        val target = dir.resolve("directives.json")
        exportDirectives({ target.toFile() }) {
            calls++
            """{"directives":[]}"""
        }
        assertEquals(1, calls)
        assertEquals("""{"directives":[]}""", target.readText())
    }

    @Test
    fun `export propagates write failures`(@TempDir dir: Path) {
        assertThrows(Exception::class.java) {
            runBlocking { exportDirectives({ dir.toFile() }) { "{}" } }
        }
    }
}
