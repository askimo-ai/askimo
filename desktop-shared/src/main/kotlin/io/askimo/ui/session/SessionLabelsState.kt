/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.domain.Label
import io.askimo.core.chat.domain.toggledLabelIds
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Session labels for [SessionsViewModel]: the label catalog, per-session assignments, usage
 * counts, the sidebar label filter and the "Manage labels" dialog. `recentSessionIds` is read
 * whenever a label change needs a reload; errors go to `onError`.
 */
internal class SessionLabelsState(
    private val scope: CoroutineScope,
    private val sessionService: ChatSessionService,
    private val ioDispatcher: CoroutineDispatcher,
    private val recentSessionIds: () -> List<String>,
    private val onError: (String) -> Unit,
) {
    private val log = logger<SessionLabelsState>()

    /** All labels the user has defined, ordered by name. */
    var allLabels by mutableStateOf<List<Label>>(emptyList())
        private set

    /** sessionId → assigned labels, bulk-loaded for the sessions currently visible in the sidebar. */
    var labelsBySessionId by mutableStateOf<Map<String, List<Label>>>(emptyMap())
        private set

    /** labelId → total number of sessions carrying that label, across all sessions. */
    var labelUsageCounts by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    /** Label ids currently selected in the sidebar's filter-by-label chip row ("any of" semantics). */
    var selectedLabelFilterIds by mutableStateOf<Set<String>>(emptySet())
        private set

    var isManageLabelsDialogVisible by mutableStateOf(false)
        private set

    /** Per-session chain of in-flight label-assignment writes — each new write joins the previous
     *  one before running, so persisted snapshots land in the same order the user toggled them
     *  instead of racing on the IO dispatcher and letting an older snapshot overwrite a newer one. */
    private val labelWriteJobs = mutableMapOf<String, Job>()

    fun toggleLabelFilter(labelId: String) {
        selectedLabelFilterIds = if (labelId in selectedLabelFilterIds) {
            selectedLabelFilterIds - labelId
        } else {
            selectedLabelFilterIds + labelId
        }
    }

    fun clearLabelFilter() {
        selectedLabelFilterIds = emptySet()
    }

    fun openManageLabelsDialog() {
        isManageLabelsDialogVisible = true
    }

    fun closeManageLabelsDialog() {
        isManageLabelsDialogVisible = false
    }

    /**
     * Loads [allLabels] and [labelUsageCounts] (across all sessions), and rebuilds
     * [labelsBySessionId]: cached entries are reconciled against the fresh catalog (dropping
     * deleted labels, refreshing renamed/recolored ones), then every id in [sessionIds] is
     * overwritten with its current labels — including an empty list — since the bulk lookup omits
     * unlabeled sessions and would otherwise leave stale entries behind.
     */
    fun loadLabels(sessionIds: List<String>) {
        scope.launch {
            try {
                val (labels, bySession, usageCounts) = withContext(ioDispatcher) {
                    val labels = sessionService.listLabels()
                    val bySession = sessionService.labelsForSessions(sessionIds)
                    val usageCounts = labels.associate { it.id to sessionService.sessionIdsForLabel(it.id).size }
                    Triple(labels, bySession, usageCounts)
                }
                allLabels = labels

                val freshById = labels.associateBy { it.id }
                // Drop deleted labels, refresh renamed/recolored ones in cached entries.
                val reconciled = labelsBySessionId.mapValues { (_, sessionLabels) ->
                    sessionLabels.mapNotNull { freshById[it.id] }
                }
                // Overwrite every queried session (even to empty) so removed labels disappear.
                val queried = sessionIds.associateWith { id -> bySession[id].orEmpty() }
                labelsBySessionId = reconciled + queried

                labelUsageCounts = usageCounts
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to load labels: ${e.message ?: e.javaClass.simpleName}", e)
            }
        }
    }

    fun createLabel(name: String, color: String) {
        scope.launch {
            try {
                withContext(ioDispatcher) { sessionService.createLabel(name, color) }
                loadLabels(recentSessionIds())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(ExceptionHandler.handle(e, "creating label", LocalizationManager.getString("label.error.saving")))
            }
        }
    }

    fun updateLabel(label: Label) {
        scope.launch {
            try {
                withContext(ioDispatcher) { sessionService.updateLabel(label) }
                loadLabels(recentSessionIds())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(ExceptionHandler.handle(e, "updating label", LocalizationManager.getString("label.error.saving")))
            }
        }
    }

    fun deleteLabel(labelId: String) {
        scope.launch {
            try {
                withContext(ioDispatcher) { sessionService.deleteLabel(labelId) }
                selectedLabelFilterIds = selectedLabelFilterIds - labelId
                loadLabels(recentSessionIds())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(ExceptionHandler.handle(e, "deleting label", LocalizationManager.getString("label.error.deleting")))
            }
        }
    }

    /** Toggles whether [labelId] is assigned to [sessionId], applied optimistically then persisted. */
    fun toggleSessionLabel(sessionId: String, labelId: String) {
        val current = labelsBySessionId[sessionId].orEmpty()
        val isAssigned = current.any { it.id == labelId }
        val newIds = current.toggledLabelIds(labelId)

        // Optimistic local update so the chip/menu reflects the change instantly.
        val label = allLabels.find { it.id == labelId }
        labelsBySessionId = if (isAssigned || label == null) {
            labelsBySessionId + (sessionId to current.filterNot { it.id == labelId })
        } else {
            labelsBySessionId + (sessionId to current + label)
        }

        // Captured synchronously (before any suspension), so the chain preserves call order.
        val previousWrite = labelWriteJobs[sessionId]
        val write = scope.launch {
            previousWrite?.join()
            try {
                withContext(ioDispatcher) { sessionService.setSessionLabels(sessionId, newIds) }
                val delta = if (isAssigned) -1 else 1
                labelUsageCounts = labelUsageCounts +
                    (labelId to ((labelUsageCounts[labelId] ?: 0) + delta).coerceAtLeast(0))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to toggle label {} on session {}: {}", labelId, sessionId, e.message)
                loadLabels(recentSessionIds())
            }
        }
        labelWriteJobs[sessionId] = write
    }
}
