/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.state

import io.askimo.core.agent.service.AgentWorkspaceFileIO
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.search.workspace.TextEdit
import io.askimo.ui.agent.common.model.AgentRecordedEdit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

private val log = currentFileLogger()

private fun configuredMaxEditableFileBytes(): Long = AppConfig.editor.maxEditableFileSizeKb * 1024L

internal data class AgentWorkspaceDocumentState(
    val text: String = "",
    val savedText: String = "",
    val isLoaded: Boolean = false,
    val isEditable: Boolean = false,
    val isSaving: Boolean = false,
    val hasExternalChanges: Boolean = false,
    val saveError: String? = null,
    val loadError: String? = null,
) {
    val isDirty: Boolean get() = text != savedText
}

internal enum class AgentWorkspaceSaveResult {
    SAVED,
    CONFLICT,
    FAILED,
}

internal class AgentWorkspaceDocumentSession(
    path: String,
    parentScope: CoroutineScope,
) {
    private var file = File(path).absoluteFile.normalize()
    private val maxEditableFileBytes = configuredMaxEditableFileBytes()
    private val lock = Mutex()
    private val job = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + job)
    private val mutableState = MutableStateFlow(AgentWorkspaceDocumentState())
    private var baseline: DiskSnapshot? = null
    private var externalSnapshot: DiskSnapshot? = null
    private var saveJob: Job? = null
    private val recordedEdits = ArrayDeque<AgentRecordedEdit>()

    val state: StateFlow<AgentWorkspaceDocumentState> = mutableState

    init {
        scope.launch {
            loadInitial()
            while (isActive) {
                delay(AppConfig.editor.externalChangePollMillis.toLong().milliseconds)
                checkForExternalChanges()
            }
        }
    }

    /** Called by the editor for its own changes (typing, undo); the editor and session then agree. */
    fun updateText(text: String) {
        val current = mutableState.value
        if (!current.isLoaded || !current.isEditable || current.text == text) return
        clearRecordedEdits()
        mutableState.value = current.copy(text = text, saveError = null)
        scheduleAutosave()
    }

    fun replaceTextFromHead(text: String): Boolean {
        val current = mutableState.value
        if (!current.isLoaded || !current.isEditable || current.hasExternalChanges) return false
        if (current.text == text) return true
        clearRecordedEdits()
        mutableState.value = current.copy(text = text, saveError = null)
        scheduleAutosave()
        return true
    }

    /**
     * Changes the text from [expectedText] to [newText] and records the change, so the editor
     * shows it as one undo step. Fails, changing nothing, unless the document is loaded, editable,
     * has no unresolved changes on disk, and its text is still [expectedText]. [edits] turn
     * [expectedText] into [newText].
     */
    fun applyRecordedEdit(expectedText: String, newText: String, edits: List<TextEdit>): Boolean {
        val current = mutableState.value
        if (!current.isLoaded || !current.isEditable || current.hasExternalChanges || current.text != expectedText) return false
        if (newText == expectedText) return true
        synchronized(recordedEdits) {
            recordedEdits.addLast(AgentRecordedEdit(expectedText, newText, edits))
            val limit = AppConfig.editor.undoHistoryLimit.coerceAtLeast(1)
            val maxChars = AppConfig.editor.undoHistoryMaxChars.toLong()
            var totalChars = recordedEdits.sumOf { it.before.length.toLong() }
            while (recordedEdits.size > 1 && (recordedEdits.size > limit || totalChars > maxChars)) {
                totalChars -= recordedEdits.removeFirst().before.length
            }
        }
        mutableState.value = current.copy(text = newText, saveError = null)
        scheduleAutosave()
        return true
    }

    /**
     * The recorded edits that lead from [from] to [to], oldest first, or null when no unbroken
     * chain of recorded edits connects them.
     */
    fun recordedEditChain(from: String, to: String): List<AgentRecordedEdit>? {
        synchronized(recordedEdits) {
            val chain = ArrayDeque<AgentRecordedEdit>()
            var target = to
            for (edit in recordedEdits.asReversed()) {
                if (edit.after != target) break
                chain.addFirst(edit)
                if (edit.before == from) return chain.toList()
                target = edit.before
            }
            return null
        }
    }

    private fun clearRecordedEdits() {
        synchronized(recordedEdits) { recordedEdits.clear() }
    }

    /** Replaces the whole state with text read from disk; recorded edits no longer apply. */
    private fun showDiskText(disk: DiskSnapshot) {
        clearRecordedEdits()
        mutableState.value = AgentWorkspaceDocumentState(
            text = disk.text.orEmpty(),
            savedText = disk.text.orEmpty(),
            isLoaded = true,
            isEditable = disk.text != null,
            loadError = disk.problem,
        )
    }

    suspend fun saveNow(): AgentWorkspaceSaveResult {
        synchronized(this) {
            saveJob?.cancel()
            saveJob = null
        }
        state.first { it.isLoaded }
        return persistChanges()
    }

    suspend fun reloadFromDisk() {
        lock.withLock {
            try {
                val disk = withContext(Dispatchers.IO) { readDiskSnapshot(file.toPath(), maxEditableFileBytes) }
                baseline = disk
                externalSnapshot = null
                showDiskText(disk)
            } catch (exception: Exception) {
                if (exception is CancellationException) throw exception
                log.warn("Failed to reload agent workspace file: {}", file, exception)
                mutableState.value = mutableState.value.copy(
                    isLoaded = true,
                    loadError = exception.message ?: "Unable to reload file",
                )
            }
        }
    }

    suspend fun retarget(newPath: String) {
        lock.withLock {
            val newFile = File(newPath).absoluteFile.normalize()
            file = newFile
            try {
                val disk = withContext(Dispatchers.IO) { readDiskSnapshot(newFile.toPath(), maxEditableFileBytes) }
                val current = mutableState.value
                val oldBaseline = baseline
                if (oldBaseline != null && disk.fingerprint != oldBaseline.fingerprint && current.isDirty) {
                    externalSnapshot = disk
                    mutableState.value = current.copy(hasExternalChanges = true)
                } else {
                    baseline = disk
                    externalSnapshot = null
                    if (!current.isDirty) {
                        showDiskText(disk)
                    }
                }
            } catch (exception: Exception) {
                if (exception is CancellationException) throw exception
                log.warn("Failed to track renamed agent workspace file: {}", newFile, exception)
                mutableState.value = mutableState.value.copy(
                    loadError = exception.message ?: "Unable to reload renamed file",
                )
            }
        }
    }

    suspend fun keepLocalChanges() {
        lock.withLock {
            val disk = externalSnapshot ?: return
            baseline = disk
            externalSnapshot = null
            val current = mutableState.value
            mutableState.value = current.copy(
                savedText = disk.text ?: current.text + "\u0000",
                hasExternalChanges = false,
                saveError = null,
            )
        }
        scheduleAutosave()
    }

    suspend fun checkForExternalChanges() {
        lock.withLock {
            val knownBaseline = baseline ?: return
            try {
                val disk = withContext(Dispatchers.IO) { readDiskSnapshot(file.toPath(), maxEditableFileBytes) }
                if (disk.fingerprint == knownBaseline.fingerprint) return

                val current = mutableState.value
                if (current.isDirty) {
                    externalSnapshot = disk
                    mutableState.value = current.copy(hasExternalChanges = true)
                } else {
                    baseline = disk
                    externalSnapshot = null
                    showDiskText(disk)
                }
            } catch (exception: Exception) {
                if (exception is CancellationException) throw exception
                log.warn("Failed to check agent workspace file for external changes: {}", file, exception)
                mutableState.value = mutableState.value.copy(
                    loadError = exception.message ?: "Unable to check file for changes",
                )
            }
        }
    }

    fun dispose() {
        synchronized(this) {
            saveJob?.cancel()
            saveJob = null
        }
        scope.cancel()
    }

    private suspend fun loadInitial() {
        lock.withLock {
            try {
                val disk = withContext(Dispatchers.IO) { readDiskSnapshot(file.toPath(), maxEditableFileBytes) }
                baseline = disk
                showDiskText(disk)
            } catch (exception: Exception) {
                if (exception is CancellationException) throw exception
                log.warn("Failed to load agent workspace file: {}", file, exception)
                mutableState.value = AgentWorkspaceDocumentState(
                    isLoaded = true,
                    loadError = exception.message ?: "Unable to load file",
                )
            }
        }
    }

    private fun scheduleAutosave() {
        synchronized(this) {
            saveJob?.cancel()
            if (!mutableState.value.isDirty || mutableState.value.hasExternalChanges) return
            saveJob = scope.launch {
                delay(AppConfig.editor.autosaveDelayMillis.toLong().milliseconds)
                synchronized(this@AgentWorkspaceDocumentSession) {
                    saveJob = null
                }
                persistChanges()
            }
        }
    }

    private suspend fun persistChanges(): AgentWorkspaceSaveResult = lock.withLock { persistChangesLocked() }

    /** Must only be called while holding [lock]. */
    private suspend fun persistChangesLocked(): AgentWorkspaceSaveResult {
        val beforeSave = mutableState.value
        if (!beforeSave.isDirty) return AgentWorkspaceSaveResult.SAVED
        if (!beforeSave.isEditable) return AgentWorkspaceSaveResult.FAILED
        if (beforeSave.hasExternalChanges) return AgentWorkspaceSaveResult.CONFLICT
        val knownBaseline = baseline ?: return AgentWorkspaceSaveResult.FAILED

        mutableState.value = beforeSave.copy(isSaving = true, saveError = null)
        return try {
            val savedText = beforeSave.text
            val attempt = withContext(Dispatchers.IO) {
                writeIfUnchanged(
                    file.toPath(),
                    knownBaseline,
                    savedText,
                    maxEditableFileBytes,
                )
            }
            when (attempt) {
                is WriteAttempt.ChangedOnDisk -> {
                    externalSnapshot = attempt.snapshot
                    mutableState.value = mutableState.value.copy(
                        isSaving = false,
                        hasExternalChanges = true,
                    )
                    AgentWorkspaceSaveResult.CONFLICT
                }

                is WriteAttempt.Saved -> {
                    baseline = attempt.snapshot
                    externalSnapshot = null
                    AgentWorkspaceUserWrites.record(file, attempt.snapshot.fingerprint)
                    val current = mutableState.value
                    mutableState.value = current.copy(
                        savedText = savedText,
                        isSaving = false,
                        hasExternalChanges = false,
                        saveError = null,
                    )
                    if (mutableState.value.isDirty) scheduleAutosave()
                    AgentWorkspaceSaveResult.SAVED
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            log.warn("Failed to save agent workspace file: {}", file, exception)
            mutableState.value = mutableState.value.copy(
                isSaving = false,
                saveError = exception.message ?: "Unable to save file",
            )
            AgentWorkspaceSaveResult.FAILED
        }
    }
}

internal object AgentWorkspaceDocumentSessions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessions = ConcurrentHashMap<String, AgentWorkspaceDocumentSession>()

    fun get(path: String): AgentWorkspaceDocumentSession {
        val normalized = File(path).absoluteFile.normalize().path
        return sessions.computeIfAbsent(normalized) {
            AgentWorkspaceDocumentSession(normalized, scope)
        }
    }

    /** The session for [path] if one exists; never creates one. */
    fun find(path: String): AgentWorkspaceDocumentSession? = sessions[File(path).absoluteFile.normalize().path]

    fun remove(path: String) {
        val normalized = File(path).absoluteFile.normalize().path
        sessions.remove(normalized)?.dispose()
    }

    /**
     * Saves the open buffer for [path] if it has unsaved edits. Never creates a session, so a
     * file that isn't open in the editor is left alone. Returns null when there was nothing to save.
     */
    suspend fun saveIfDirty(path: String): AgentWorkspaceSaveResult? {
        val session = sessions[File(path).absoluteFile.normalize().path] ?: return null
        return if (session.state.value.isDirty) session.saveNow() else null
    }

    suspend fun rename(oldPath: String, newPath: String) {
        val oldKey = File(oldPath).absoluteFile.normalize().path
        val newKey = File(newPath).absoluteFile.normalize().path
        val session = sessions[oldKey] ?: return
        if (oldKey == newKey) return
        session.retarget(newKey)
        sessions.remove(oldKey, session)
        sessions.putIfAbsent(newKey, session)
    }

    /** Live sessions for [path] and the files below it, including sessions without an open tab. */
    fun sessionsAtOrBelow(path: String): List<Pair<String, AgentWorkspaceDocumentSession>> {
        val root = File(path).toPath().toAbsolutePath().normalize()
        return sessions.entries
            .filter { (key, _) -> Path.of(key).toAbsolutePath().normalize().startsWith(root) }
            .map { (key, session) -> key to session }
    }

    /**
     * Saves every session with unsaved edits at or below [path], open in a tab or not. Returns the
     * paths that couldn't be saved (a conflict with the disk or a write error).
     */
    suspend fun saveDirtyAtOrBelow(path: String): List<Path> = buildList {
        for ((key, session) in sessionsAtOrBelow(path)) {
            if (session.state.value.isDirty && session.saveNow() != AgentWorkspaceSaveResult.SAVED) add(Path.of(key))
        }
    }

    fun removeAtOrBelow(path: String) {
        val root = File(path).toPath().toAbsolutePath().normalize()
        sessions.keys.filter { Path.of(it).toAbsolutePath().normalize().startsWith(root) }
            .forEach(::remove)
    }

    fun removeCleanAtOrBelow(path: String) {
        val root = File(path).toPath().toAbsolutePath().normalize()
        sessions.entries
            .filter { (key, session) ->
                Path.of(key).toAbsolutePath().normalize().startsWith(root) && !session.state.value.isDirty
            }
            .forEach { (key, session) ->
                if (sessions.remove(key, session)) session.dispose()
            }
    }

    fun invalidateCleanSessions() {
        sessions.entries
            .filter { (_, session) -> !session.state.value.isDirty }
            .forEach { (key, session) ->
                if (sessions.remove(key, session)) session.dispose()
            }
    }
}

private data class DiskSnapshot(
    val fingerprint: String,
    val text: String?,
    val lineEnding: String,
    val problem: String? = null,
)

private sealed interface WriteAttempt {
    data class Saved(val snapshot: DiskSnapshot) : WriteAttempt
    data class ChangedOnDisk(val snapshot: DiskSnapshot) : WriteAttempt
}

/** Editor documents use `\n` internally and save with the file's detected line ending. */
private fun AgentWorkspaceFileIO.Read.toSnapshot(): DiskSnapshot = when (this) {
    is AgentWorkspaceFileIO.Unavailable -> DiskSnapshot(fingerprint, text = null, lineEnding = "\n", problem = problem)

    is AgentWorkspaceFileIO.Text -> {
        val lineEnding = when {
            "\r\n" in text -> "\r\n"
            '\r' in text -> "\r"
            else -> "\n"
        }
        DiskSnapshot(fingerprint, text.replace("\r\n", "\n").replace("\r", "\n"), lineEnding)
    }
}

private fun readDiskSnapshot(
    path: Path,
    maxEditableFileBytes: Long,
): DiskSnapshot = AgentWorkspaceFileIO.read(path, maxEditableFileBytes).toSnapshot()

private fun writeIfUnchanged(
    path: Path,
    baseline: DiskSnapshot,
    text: String,
    maxEditableFileBytes: Long,
): WriteAttempt {
    val bytes = text.replace("\n", baseline.lineEnding).toByteArray(StandardCharsets.UTF_8)
    return when (val result = AgentWorkspaceFileIO.writeIfUnchanged(path, baseline.fingerprint, bytes, maxEditableFileBytes)) {
        is AgentWorkspaceFileIO.WriteResult.Changed -> WriteAttempt.ChangedOnDisk(result.current.toSnapshot())
        is AgentWorkspaceFileIO.WriteResult.Written -> WriteAttempt.Saved(DiskSnapshot(result.fingerprint, text, baseline.lineEnding))
    }
}
