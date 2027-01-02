/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.logging.logger
import io.askimo.core.plan.PlanRunResult
import io.askimo.core.plan.PlanStepEvent
import io.askimo.core.plan.domain.PlanDef
import io.askimo.ui.common.export.ExportFormat
import io.askimo.ui.service.MarkdownExportService
import java.io.File

/**
 * Builds the markdown for a plan run and exports it through [MarkdownExportService]
 * in any of [ExportFormat.documentFormats].
 */
object PlanExportService {

    private val log = logger<PlanExportService>()

    enum class ExportMode { RESULT_ONLY, FULL_RUN }

    suspend fun export(
        plan: PlanDef,
        inputValues: Map<String, String>,
        stepProgress: List<PlanStepEvent>,
        result: PlanRunResult,
        mode: ExportMode,
        format: ExportFormat,
        targetFile: File,
    ) {
        val markdown = buildMarkdown(plan, inputValues, stepProgress, result, mode)
        MarkdownExportService.export(markdown, format, targetFile)
        log.info("Exported plan '{}' ({}, {}) to {}", plan.id, mode, format, targetFile.absolutePath)
    }

    private fun buildMarkdown(
        plan: PlanDef,
        inputValues: Map<String, String>,
        stepProgress: List<PlanStepEvent>,
        result: PlanRunResult,
        mode: ExportMode,
    ): String = buildString {
        if (mode == ExportMode.FULL_RUN) {
            appendInputs(plan, inputValues)
            appendSteps(stepProgress)
            append("---\n\n## Result\n\n")
        }
        append(result.output)
    }

    private fun StringBuilder.appendInputs(plan: PlanDef, inputValues: Map<String, String>) {
        if (inputValues.isEmpty()) return
        append("## Inputs\n\n")
        inputValues.forEach { (key, value) ->
            val label = plan.inputs.find { it.key == key }?.label ?: key
            append("- **$label**: $value\n")
        }
        append("\n")
    }

    private fun StringBuilder.appendSteps(stepProgress: List<PlanStepEvent>) {
        val orderedSteps = linkedMapOf<String, PlanStepEvent>()
        stepProgress.forEach { event ->
            if (orderedSteps[event.stepName] == null || event !is PlanStepEvent.Started) {
                orderedSteps[event.stepName] = event
            }
        }
        if (orderedSteps.isEmpty()) return
        val lastCompletedStepName = orderedSteps.values.filterIsInstance<PlanStepEvent.Completed>().lastOrNull()?.stepName
        append("## Steps\n\n")
        orderedSteps.values.forEach { appendStep(it, lastCompletedStepName) }
    }

    private fun StringBuilder.appendStep(event: PlanStepEvent, lastCompletedStepName: String?) {
        val status = when (event) {
            is PlanStepEvent.Completed -> "[OK ${event.durationMs}ms]"
            is PlanStepEvent.Failed -> "[FAILED ${event.durationMs}ms]"
            is PlanStepEvent.Started -> "[running]"
            is PlanStepEvent.WaitingForInput -> "[waiting for input]"
        }
        append("### ${event.stepName}  $status\n\n")
        when (event) {
            is PlanStepEvent.Completed -> if (event.stepName != lastCompletedStepName) {
                event.output?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { append("$it\n\n") }
            }

            is PlanStepEvent.Failed -> append("> Error: ${event.error.message ?: event.error.javaClass.simpleName}\n\n")

            is PlanStepEvent.WaitingForInput -> append("> Question: ${event.question}\n\n")

            is PlanStepEvent.Started -> Unit
        }
    }
}
