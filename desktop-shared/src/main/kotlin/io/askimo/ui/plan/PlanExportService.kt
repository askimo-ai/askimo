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
            if (inputValues.isNotEmpty()) {
                append("## Inputs\n\n")
                inputValues.forEach { (key, value) ->
                    val label = plan.inputs.find { it.key == key }?.label ?: key
                    append("- **$label**: $value\n")
                }
                append("\n")
            }

            val orderedSteps = linkedMapOf<String, PlanStepEvent>()
            stepProgress.forEach { event ->
                if (orderedSteps[event.stepName] == null || event !is PlanStepEvent.Started) {
                    orderedSteps[event.stepName] = event
                }
            }

            // The last completed step's output IS the result — suppress it in the
            // Steps section to avoid duplicating it in the Result section below.
            val lastCompletedStepName = orderedSteps.values
                .filterIsInstance<PlanStepEvent.Completed>()
                .lastOrNull()
                ?.stepName

            if (orderedSteps.isNotEmpty()) {
                append("## Steps\n\n")
                orderedSteps.values.forEach { event ->
                    val status = when (event) {
                        is PlanStepEvent.Completed -> "[OK ${event.durationMs}ms]"
                        is PlanStepEvent.Failed -> "[FAILED ${event.durationMs}ms]"
                        is PlanStepEvent.Started -> "[running]"
                        is PlanStepEvent.WaitingForInput -> "[waiting for input]"
                    }
                    append("### ${event.stepName}  $status\n\n")
                    when (event) {
                        is PlanStepEvent.Completed -> {
                            // Skip output for the last step — it will appear in the Result section
                            if (event.stepName != lastCompletedStepName) {
                                event.output?.toString()?.trim()
                                    ?.takeIf { it.isNotBlank() }?.let { append("$it\n\n") }
                            }
                        }

                        is PlanStepEvent.Failed ->
                            append("> Error: ${event.error.message ?: event.error.javaClass.simpleName}\n\n")

                        is PlanStepEvent.WaitingForInput ->
                            append("> Question: ${event.question}\n\n")

                        is PlanStepEvent.Started -> Unit
                    }
                }
            }
            append("---\n\n## Result\n\n")
        }
        append(result.output)
    }
}
