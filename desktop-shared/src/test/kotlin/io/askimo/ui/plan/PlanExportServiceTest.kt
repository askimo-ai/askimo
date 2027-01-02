/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.plan.PlanInputChannel
import io.askimo.core.plan.PlanRunResult
import io.askimo.core.plan.PlanStepEvent
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanInput
import io.askimo.core.plan.domain.WorkflowNode
import io.askimo.ui.common.export.ExportFormat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class PlanExportServiceTest {
    private val plan = PlanDef(
        id = "p",
        name = "Plan",
        inputs = listOf(PlanInput("topic", "Topic")),
        steps = emptyMap(),
        workflow = WorkflowNode.Step("first"),
    )
    private val result = PlanRunResult("run", "Final result")

    @Test
    fun `result only export is exactly the result`(@TempDir dir: Path) = runTest {
        val target = dir.resolve("result.md").toFile()
        PlanExportService.export(plan, mapOf("topic" to "ignored"), emptyList(), result, PlanExportService.ExportMode.RESULT_ONLY, ExportFormat.MARKDOWN, target)
        assertEquals("Final result", target.readText())
    }

    @Test
    fun `full export preserves step order latest status and omits the last completed output`(@TempDir dir: Path) = runTest {
        val target = dir.resolve("full.md").toFile()
        val events = listOf(
            PlanStepEvent.Started("p", "first", "run"),
            PlanStepEvent.Completed("p", "first", "run", " first output ", durationMs = 10),
            PlanStepEvent.Started("p", "first", "run"),
            PlanStepEvent.Completed("p", "last", "run", "duplicate result", durationMs = 20),
            PlanStepEvent.Failed("p", "failed", "run", IllegalStateException("broken"), durationMs = 30),
            PlanStepEvent.WaitingForInput("p", "question", "run", "Continue?", "answer", PlanInputChannel()),
            PlanStepEvent.Started("p", "running", "run"),
        )
        PlanExportService.export(plan, linkedMapOf("topic" to "Kotlin", "other" to "value"), events, result, PlanExportService.ExportMode.FULL_RUN, ExportFormat.MARKDOWN, target)
        assertEquals(
            "## Inputs\n\n- **Topic**: Kotlin\n- **other**: value\n\n" +
                "## Steps\n\n### first  [OK 10ms]\n\nfirst output\n\n" +
                "### last  [OK 20ms]\n\n### failed  [FAILED 30ms]\n\n> Error: broken\n\n" +
                "### question  [waiting for input]\n\n> Question: Continue?\n\n" +
                "### running  [running]\n\n---\n\n## Result\n\nFinal result",
            target.readText(),
        )
    }

    @Test
    fun `empty full export retains result heading`(@TempDir dir: Path) = runTest {
        val target = dir.resolve("empty.md").toFile()
        PlanExportService.export(plan, emptyMap(), emptyList(), result, PlanExportService.ExportMode.FULL_RUN, ExportFormat.MARKDOWN, target)
        assertEquals("---\n\n## Result\n\nFinal result", target.readText())
    }
}
