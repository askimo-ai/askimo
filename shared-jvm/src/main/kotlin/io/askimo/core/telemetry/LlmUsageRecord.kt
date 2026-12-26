/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.telemetry

import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Persisted record of a single LLM call (success or error).
 *
 * @property id         Auto-generated primary key (AUTOINCREMENT, 0 = not yet persisted).
 * @property timestamp  When the call completed.
 * @property provider   Provider identifier (e.g. "openai", "anthropic").
 * @property model      Model name as reported by the provider.
 * @property instanceId Optional instance key — "$instanceId:$model" composite used by TelemetryCollector.
 * @property promptTokens Input token count (0 when unknown).
 * @property outputTokens Output/completion token count (0 when unknown).
 * @property totalTokens Combined token count (0 when unknown).
 * @property durationMs Wall-clock duration of the call in milliseconds.
 * @property isError    true when the call ended with an error instead of a response.
 */
data class LlmUsageRecord(
    val id: Long = 0,
    val timestamp: Instant = Clock.System.now(),
    val provider: String,
    val model: String,
    val instanceId: String? = null,
    val promptTokens: Int = 0,
    val outputTokens: Int = 0,
    val totalTokens: Int = 0,
    val durationMs: Long = 0,
    val isError: Boolean = false,
)

/**
 * Aggregated LLM usage stats for a single instance+model combination within a time range.
 *
 * Returned by [LlmUsageRepository.queryGroupedByInstance] — one row per unique
 * `(COALESCE(instance_id, provider), model)` pair.
 *
 * @property instanceKey The grouping key — `instanceId` when present, otherwise `provider`.
 * @property provider  Raw provider identifier (e.g. "openai").
 * @property model     Model name as reported by the provider.
 * @property calls     Total number of calls in the period (success + error).
 * @property tokens    Sum of [LlmUsageRecord.totalTokens] for all calls.
 * @property avgDurationMs Average wall-clock duration across all calls (0 if no calls).
 * @property errors    Number of calls where [LlmUsageRecord.isError] = true.
 */
data class LlmInstanceStats(
    val instanceKey: String,
    val provider: String,
    val model: String,
    val calls: Int,
    val tokens: Long,
    val avgDurationMs: Long,
    val errors: Int,
)
