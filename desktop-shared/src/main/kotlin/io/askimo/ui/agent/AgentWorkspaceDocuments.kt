/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import io.askimo.core.config.AppConfig
import io.askimo.core.logging.currentFileLogger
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
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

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

    val state: StateFlow<AgentWorkspaceDocumentState> = mutableState

    init {
        scope.launch {
            loadInitial()
            while (isActive) {
                delay(AppConfig.editor.externalChangePollMillis.toLong())
                checkForExternalChanges()
            }
        }
    }

    fun updateText(text: String) {
        val current = mutableState.value
        if (!current.isLoaded || !current.isEditable || current.text == text) return
        mutableState.value = current.copy(text = text, saveError = null)
        scheduleAutosave()
    }

    fun replaceTextFromHead(text: String): Boolean {
        val current = mutableState.value
        if (!current.isLoaded || !current.isEditable || current.hasExternalChanges) return false
        if (current.text == text) return true
        mutableState.value = current.copy(text = text, saveError = null)
        scheduleAutosave()
        return true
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
                mutableState.value = AgentWorkspaceDocumentState(
                    text = disk.text.orEmpty(),
                    savedText = disk.text.orEmpty(),
                    isLoaded = true,
                    isEditable = disk.text != null,
                    loadError = disk.problem,
                )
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
                        mutableState.value = AgentWorkspaceDocumentState(
                            text = disk.text.orEmpty(),
                            savedText = disk.text.orEmpty(),
                            isLoaded = true,
                            isEditable = disk.text != null,
                            loadError = disk.problem,
                        )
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
                    mutableState.value = AgentWorkspaceDocumentState(
                        text = disk.text.orEmpty(),
                        savedText = disk.text.orEmpty(),
                        isLoaded = true,
                        isEditable = disk.text != null,
                        loadError = disk.problem,
                    )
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
                mutableState.value = AgentWorkspaceDocumentState(
                    text = disk.text.orEmpty(),
                    savedText = disk.text.orEmpty(),
                    isLoaded = true,
                    isEditable = disk.text != null,
                    loadError = disk.problem,
                )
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
                delay(AppConfig.editor.autosaveDelayMillis.toLong())
                synchronized(this@AgentWorkspaceDocumentSession) {
                    saveJob = null
                }
                persistChanges()
            }
        }
    }

    private suspend fun persistChanges(): AgentWorkspaceSaveResult = lock.withLock {
        val beforeSave = mutableState.value
        if (!beforeSave.isDirty) return@withLock AgentWorkspaceSaveResult.SAVED
        if (!beforeSave.isEditable) return@withLock AgentWorkspaceSaveResult.FAILED
        if (beforeSave.hasExternalChanges) return@withLock AgentWorkspaceSaveResult.CONFLICT
        val knownBaseline = baseline ?: return@withLock AgentWorkspaceSaveResult.FAILED

        mutableState.value = beforeSave.copy(isSaving = true, saveError = null)
        try {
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
        } catch (exception: Exception) {
            if (exception is CancellationException) throw exception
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

private fun readDiskSnapshot(
    path: Path,
    maxEditableFileBytes: Long,
): DiskSnapshot {
    if (!Files.exists(path)) {
        return DiskSnapshot(fingerprint = "missing", text = null, lineEnding = "\n", problem = "File not found")
    }

    val size = Files.size(path)
    if (size > maxEditableFileBytes) {
        val modified = Files.getLastModifiedTime(path).toString()
        return DiskSnapshot(
            fingerprint = "large:$size:$modified",
            text = null,
            lineEnding = "\n",
            problem = "File is too large to edit",
        )
    }

    val bytes = Files.readAllBytes(path)
    val fingerprint = bytes.sha256()
    if (bytes.any { it == 0.toByte() }) {
        return DiskSnapshot(fingerprint, text = null, lineEnding = "\n", problem = "Binary file")
    }

    val decoded = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        return DiskSnapshot(fingerprint, text = null, lineEnding = "\n", problem = "File is not UTF-8 text")
    }
    val lineEnding = when {
        "\r\n" in decoded -> "\r\n"
        '\r' in decoded -> "\r"
        else -> "\n"
    }
    val normalizedText = decoded.replace("\r\n", "\n").replace("\r", "\n")
    return DiskSnapshot(fingerprint, normalizedText, lineEnding)
}

private fun writeIfUnchanged(
    path: Path,
    baseline: DiskSnapshot,
    text: String,
    maxEditableFileBytes: Long,
): WriteAttempt {
    val current = readDiskSnapshot(path, maxEditableFileBytes)
    if (current.fingerprint != baseline.fingerprint) return WriteAttempt.ChangedOnDisk(current)

    val parent = path.parent ?: error("File has no parent directory")
    val bytes = text.replace("\n", baseline.lineEnding).toByteArray(StandardCharsets.UTF_8)
    val temporary = Files.createTempFile(parent, ".${path.fileName}.", ".askimo-tmp")
    try {
        Files.write(
            temporary,
            bytes,
            StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING,
        )
        val permissions = if (Files.exists(path)) {
            try {
                Files.getPosixFilePermissions(path)
            } catch (_: UnsupportedOperationException) {
                null
            }
        } else {
            null
        }
        if (permissions != null) Files.setPosixFilePermissions(temporary, permissions)

        val beforeCommit = readDiskSnapshot(path, maxEditableFileBytes)
        if (beforeCommit.fingerprint != baseline.fingerprint) return WriteAttempt.ChangedOnDisk(beforeCommit)

        try {
            Files.move(
                temporary,
                path,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
        }

        return WriteAttempt.Saved(
            DiskSnapshot(
                fingerprint = if (bytes.size > maxEditableFileBytes) {
                    "large:${bytes.size}:${Files.getLastModifiedTime(path)}"
                } else {
                    bytes.sha256()
                },
                text = text,
                lineEnding = baseline.lineEnding,
            ),
        )
    } finally {
        Files.deleteIfExists(temporary)
    }
}

private fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256")
    .digest(this)
    .joinToString("") { byte -> "%02x".format(byte) }
