/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.config

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class AppConfigFieldUpdatesTest {

    @Test
    fun `applyFieldUpdate returns null for an unknown section`() {
        assertNull(AppConfigFieldUpdates.applyFieldUpdate(AppConfigData(), "noSuchSection", "x", 1))
    }

    @Test
    fun `applyFieldUpdate routes a section update and leaves other sections untouched`() {
        val current = AppConfigData()

        val updated = AppConfigFieldUpdates.applyFieldUpdate(current, "retry", "attempts", 9)

        assertEquals(current.copy(retry = current.retry.copy(attempts = 9)), updated)
    }

    @Test
    fun `applyFieldUpdate clamps models requestTimeoutInSeconds to the minimum`() {
        val updated = AppConfigFieldUpdates.applyFieldUpdate(AppConfigData(), "models", "requestTimeoutInSeconds", "1")

        assertEquals(MIN_MODEL_TIMEOUT_SECONDS, updated?.models?.requestTimeoutInSeconds)
    }

    @Test
    fun `unknown field keeps the section unchanged`() {
        val config = NotificationsConfig()

        assertSame(config, AppConfigFieldUpdates.updateNotificationsField(config, "nope", true))
    }

    @Test
    fun `notifications and suggestions updaters set their flags`() {
        val notifications = AppConfigFieldUpdates.updateNotificationsField(NotificationsConfig(), "showDetails", false)
        val suggestions = AppConfigFieldUpdates.updateSuggestionsField(SuggestionsConfig(), "aiExtractionEnabled", false)

        assertEquals(false, notifications.isDetailsVisible)
        assertEquals(false, suggestions.isAiExtractionEnabled)
    }

    @Test
    fun `webSearch backend falls back to the current value for an unknown name`() {
        val config = WebSearchConfig()

        val updated = AppConfigFieldUpdates.updateWebSearchField(config, "backend", "NOT_A_BACKEND")

        assertEquals(config.backend, updated.backend)
    }

    @Test
    fun `localLlm updater coerces values into valid ranges`() {
        val config = LocalLlmConfig()

        assertEquals(512, AppConfigFieldUpdates.updateLocalLlmField(config, "ctxSize", 10).ctxSize)
        assertEquals(0, AppConfigFieldUpdates.updateLocalLlmField(config, "nGpuLayers", -3).nGpuLayers)
        assertNull(AppConfigFieldUpdates.updateLocalLlmField(config, "lastSelectedModelFileName", " ").lastSelectedModelFileName)
    }

    @Test
    fun `gitStatus update clamps concurrency into the allowed range`() {
        val updated = AppConfigFieldUpdates.updateGitStatusField(GitStatusConfig(), "maxConcurrentProcesses", 999)

        assertEquals(GitStatusConfig.MAX_CONCURRENT_PROCESSES, updated.maxConcurrentProcesses)
    }

    @Test
    fun `workspaceSearch normalization clamps limits and trims exclude globs`() {
        val normalized = AppConfigFieldUpdates.normalizeWorkspaceSearchConfig(
            WorkspaceSearchConfig(maxResults = 0, extraExcludeGlobs = listOf(" *.log ", "  ")),
        )

        assertEquals(WorkspaceSearchConfig.MIN_RESULTS, normalized.maxResults)
        assertEquals(listOf("*.log"), normalized.extraExcludeGlobs)
    }
}
