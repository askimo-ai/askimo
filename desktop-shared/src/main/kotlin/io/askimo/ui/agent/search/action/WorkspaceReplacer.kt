/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.action

import io.askimo.core.agent.service.AgentWorkspaceFileIO
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.search.workspace.PlannedEdit
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchMode
import io.askimo.core.search.workspace.TextEdit
import io.askimo.core.search.workspace.WorkspaceReplaceEdits
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.search.model.WorkspaceReplaceDiffRow
import io.askimo.ui.agent.search.model.WorkspaceReplaceIssue
import io.askimo.ui.agent.search.model.WorkspaceReplaceProblem
import io.askimo.ui.agent.search.model.diffRows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.regex.Pattern
import kotlin.coroutines.coroutineContext

private val log = currentFileLogger()

/** Longest rendered replacement kept for the inline preview. */
private const val MAX_PREVIEW_REPLACEMENT_CHARS = 200

/** How long Undo Replace waits for a closed document to load. */
private const val DOCUMENT_LOAD_TIMEOUT_MILLIS = 10_000L

/** What to replace: the search's Java pattern and the replacement text. */
internal data class WorkspaceReplaceSpec(
    val pattern: Pattern,
    val replacement: String,
    val mode: SearchMode,
)

/** What Replace will do to one file, read when the preview is built. */
internal data class WorkspaceReplaceFilePreview(
    val path: String,
    /** The open document's text the preview used, or null for a file on disk. */
    val documentText: String?,
    /** For a file on disk, the fingerprint of its bytes when the preview read it. */
    val fingerprint: String?,
    /** Each match's replacement (shortened for display), in match order. Empty when there is an [issue]. */
    val replacements: List<String>,
    val issue: WorkspaceReplaceIssue?,
)

/** The files one Replace All changed, with what Undo Replace needs to restore them. */
internal class WorkspaceReplaceTransaction(
    val entries: List<Entry>,
    val matchCount: Int,
) {
    sealed interface Entry {
        val path: String
    }

    /** A file replaced on disk; [original] is its raw text, [postFingerprint] identifies the replaced bytes. */
    class DiskFile(
        override val path: String,
        val original: String,
        val postFingerprint: String,
    ) : Entry

    /** An open document replaced through the editor; [undoEdits] turn [after] back into [before]. */
    class Document(
        override val path: String,
        val before: String,
        val after: String,
        val undoEdits: List<TextEdit>,
    ) : Entry
}

internal data class WorkspaceReplaceOutcome(
    val replacedPaths: List<String>,
    val replacedMatches: Int,
    val issues: Map<String, WorkspaceReplaceIssue>,
    val transaction: WorkspaceReplaceTransaction?,
)

internal data class WorkspaceUndoOutcome(
    val restoredPaths: List<String>,
    val issues: Map<String, WorkspaceReplaceIssue>,
)

/** What Replace in Files reads of an open document: its editor state when read. */
internal data class WorkspaceReplaceDocumentState(
    val text: String,
    val isLoaded: Boolean,
    val isEditable: Boolean,
    val isDirty: Boolean,
    val hasExternalChanges: Boolean,
    val loadError: String?,
)

/** An open document, which Replace in Files edits through the editor so that the change is one undo step. */
internal interface WorkspaceReplaceDocument {
    /** The document's state now. */
    val state: WorkspaceReplaceDocumentState

    /** Waits until the document has loaded, and returns its state then. */
    suspend fun awaitLoaded(): WorkspaceReplaceDocumentState

    /** Turns [expectedText] into [newText] with [edits] as one undo step; false when the text is no longer [expectedText]. */
    fun applyRecordedEdit(expectedText: String, newText: String, edits: List<TextEdit>): Boolean

    suspend fun reloadFromDisk()

    suspend fun saveNow()
}

/** The open documents, which Replace in Files edits instead of their files on disk. The caller implements it. */
internal interface WorkspaceReplaceDocuments {
    /** The document open at [path], loaded or not, or null when none is. */
    fun find(path: String): WorkspaceReplaceDocument?

    /** The document at [path], opened in the background when none is open. */
    fun get(path: String): WorkspaceReplaceDocument

    /** Closes the document at [path]. */
    fun remove(path: String)
}

/**
 * Replace in Files: builds the preview, applies it, and undoes it. Files on disk are edited on
 * their raw text with a fingerprint guard; open [documents] are edited through the editor so it
 * records one undo step. Call from the UI thread: documents are updated on the caller's thread,
 * and file work moves to the IO dispatcher.
 */
internal class WorkspaceReplacer(private val documents: WorkspaceReplaceDocuments) {

    private fun maxFileBytes(): Long = AppConfig.editor.maxEditableFileSizeKb * 1024L

    /** Reads each file in [results] and checks that its matches are still where the search found them. */
    suspend fun prepare(
        results: List<WorkspaceSearchFileResult>,
        spec: WorkspaceReplaceSpec,
    ): Map<String, WorkspaceReplaceFilePreview> = withContext(Dispatchers.IO) {
        results.associate { result ->
            coroutineContext.ensureActive()
            val preview = try {
                preview(result, spec)
            } catch (e: Exception) {
                log.warn("Replace preview failed for {}", result.path, e)
                WorkspaceReplaceFilePreview(
                    result.path,
                    documentText = null,
                    fingerprint = null,
                    replacements = emptyList(),
                    issue = WorkspaceReplaceIssue(WorkspaceReplaceProblem.UNREADABLE, e.message ?: e.javaClass.simpleName),
                )
            }
            result.path to preview
        }
    }

    private fun preview(result: WorkspaceSearchFileResult, spec: WorkspaceReplaceSpec): WorkspaceReplaceFilePreview {
        fun failed(issue: WorkspaceReplaceIssue, text: String? = null, fingerprint: String? = null) = WorkspaceReplaceFilePreview(result.path, text, fingerprint, emptyList(), issue)

        val document = editableDocument(result.path)
        val (text, fingerprint) = if (document != null) {
            val state = document.state
            if (state.hasExternalChanges) return failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.EXTERNAL_CHANGES))
            state.text to null
        } else {
            when (val read = readFile(result.path)) {
                is AgentWorkspaceFileIO.Unavailable -> return failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.UNREADABLE, read.problem))
                is AgentWorkspaceFileIO.Text -> read.text to read.fingerprint
            }
        }
        val planned = planAgainst(text, result.matches, spec)
            ?: return failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.OUT_OF_DATE), text.takeIf { document != null }, fingerprint)
        return WorkspaceReplaceFilePreview(
            path = result.path,
            documentText = text.takeIf { document != null },
            fingerprint = fingerprint,
            replacements = planned.map { it.edit.newText.take(MAX_PREVIEW_REPLACEMENT_CHARS) },
            issue = null,
        )
    }

    /**
     * Replaces every match of each file in [files], checking each against its preview first. A file
     * that fails a check is left unchanged and reported in the outcome's issues.
     */
    suspend fun apply(
        files: List<Pair<WorkspaceSearchFileResult, WorkspaceReplaceFilePreview>>,
        spec: WorkspaceReplaceSpec,
    ): WorkspaceReplaceOutcome {
        val replaced = mutableListOf<String>()
        val issues = LinkedHashMap<String, WorkspaceReplaceIssue>()
        val entries = mutableListOf<WorkspaceReplaceTransaction.Entry>()
        var replacedMatches = 0
        files.forEach { (result, preview) ->
            coroutineContext.ensureActive()
            val outcome = try {
                applyFile(result, preview, spec)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Replace in Files failed for {}", result.path, e)
                FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.WRITE_FAILED, e.message ?: e.javaClass.simpleName))
            }
            when (outcome) {
                is FileOutcome.Failed -> issues[result.path] = outcome.issue

                is FileOutcome.Replaced -> {
                    replaced += result.path
                    entries += outcome.entry
                    replacedMatches += result.matches.size
                }
            }
        }
        val transaction = entries.takeIf { it.isNotEmpty() }?.let { WorkspaceReplaceTransaction(it, replacedMatches) }
        return WorkspaceReplaceOutcome(replaced, replacedMatches, issues, transaction)
    }

    private sealed interface FileOutcome {
        class Replaced(val entry: WorkspaceReplaceTransaction.Entry) : FileOutcome
        class Failed(val issue: WorkspaceReplaceIssue) : FileOutcome
    }

    private suspend fun applyFile(
        result: WorkspaceSearchFileResult,
        preview: WorkspaceReplaceFilePreview,
        spec: WorkspaceReplaceSpec,
    ): FileOutcome {
        preview.issue?.let { return FileOutcome.Failed(it) }
        val document = editableDocument(result.path)
        if (preview.documentText != null) {
            document ?: return FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.CHANGED))
            return applyDocument(document, result, preview.documentText, spec)
        }
        if (document != null) {
            // Opened after the preview: the editor's text is what gets replaced, if the file is unchanged on disk.
            val isUnchanged = withContext(Dispatchers.IO) { readFile(result.path).fingerprint == preview.fingerprint }
            if (!isUnchanged) return FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.CHANGED))
            return applyDocument(document, result, expectedText = null, spec)
        }
        return withContext(Dispatchers.IO) { applyDisk(result, preview.fingerprint, spec) }
    }

    private suspend fun applyDocument(
        document: WorkspaceReplaceDocument,
        result: WorkspaceSearchFileResult,
        expectedText: String?,
        spec: WorkspaceReplaceSpec,
    ): FileOutcome {
        val state = document.state
        if (state.hasExternalChanges) return FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.EXTERNAL_CHANGES))
        val text = state.text
        if (expectedText != null && text != expectedText) return FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.CHANGED))
        val edits = withContext(Dispatchers.Default) { planAgainst(text, result.matches, spec) }
            ?.map { it.edit }
            ?: return FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.OUT_OF_DATE))
        val newText = WorkspaceReplaceEdits.apply(text, edits)
        if (!document.applyRecordedEdit(text, newText, edits)) {
            return FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.CHANGED))
        }
        return FileOutcome.Replaced(
            WorkspaceReplaceTransaction.Document(result.path, text, newText, WorkspaceReplaceEdits.invert(text, edits)),
        )
    }

    private fun applyDisk(result: WorkspaceSearchFileResult, fingerprint: String?, spec: WorkspaceReplaceSpec): FileOutcome {
        val path = Path.of(result.path)
        val read = when (val current = AgentWorkspaceFileIO.read(path, maxFileBytes())) {
            is AgentWorkspaceFileIO.Unavailable -> return FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.UNREADABLE, current.problem))
            is AgentWorkspaceFileIO.Text -> current
        }
        if (read.fingerprint != fingerprint) return FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.CHANGED))
        val edits = planAgainst(read.text, result.matches, spec)?.map { it.edit }
            ?: return FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.OUT_OF_DATE))
        val bytes = WorkspaceReplaceEdits.apply(read.text, edits).toByteArray(StandardCharsets.UTF_8)
        return when (val written = AgentWorkspaceFileIO.writeIfUnchanged(path, read.fingerprint, bytes, maxFileBytes())) {
            is AgentWorkspaceFileIO.WriteResult.Changed -> FileOutcome.Failed(WorkspaceReplaceIssue(WorkspaceReplaceProblem.CHANGED))

            is AgentWorkspaceFileIO.WriteResult.Written -> FileOutcome.Replaced(
                WorkspaceReplaceTransaction.DiskFile(result.path, read.text, written.fingerprint),
            )
        }
    }

    /**
     * Restores the files [transaction] changed, skipping any that changed after Replace. Open
     * documents are restored through the editor, as one more undo step.
     */
    suspend fun undo(transaction: WorkspaceReplaceTransaction): WorkspaceUndoOutcome {
        val restored = mutableListOf<String>()
        val issues = LinkedHashMap<String, WorkspaceReplaceIssue>()
        transaction.entries.forEach { entry ->
            val issue = try {
                when (entry) {
                    is WorkspaceReplaceTransaction.DiskFile -> undoDisk(entry)
                    is WorkspaceReplaceTransaction.Document -> undoDocument(entry)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Undo Replace failed for {}", entry.path, e)
                WorkspaceReplaceIssue(WorkspaceReplaceProblem.WRITE_FAILED, e.message ?: e.javaClass.simpleName)
            }
            if (issue == null) restored += entry.path else issues[entry.path] = issue
        }
        return WorkspaceUndoOutcome(restored, issues)
    }

    private suspend fun undoDisk(entry: WorkspaceReplaceTransaction.DiskFile): WorkspaceReplaceIssue? {
        val document = documents.find(entry.path)
        if (document != null && document.state.isDirty) return WorkspaceReplaceIssue(WorkspaceReplaceProblem.CHANGED_SINCE_REPLACE)
        val written = withContext(Dispatchers.IO) {
            AgentWorkspaceFileIO.writeIfUnchanged(
                Path.of(entry.path),
                entry.postFingerprint,
                entry.original.toByteArray(StandardCharsets.UTF_8),
                maxFileBytes(),
            )
        }
        if (written is AgentWorkspaceFileIO.WriteResult.Changed) return WorkspaceReplaceIssue(WorkspaceReplaceProblem.CHANGED_SINCE_REPLACE)
        document?.reloadFromDisk()
        return null
    }

    private suspend fun undoDocument(entry: WorkspaceReplaceTransaction.Document): WorkspaceReplaceIssue? {
        val existing = documents.find(entry.path)
        // A closed tab saved the replaced text to disk; reopen it in the background to restore it.
        val document = existing ?: documents.get(entry.path)
        try {
            val state = withTimeoutOrNull(DOCUMENT_LOAD_TIMEOUT_MILLIS) { document.awaitLoaded() }
                ?: return WorkspaceReplaceIssue(WorkspaceReplaceProblem.UNREADABLE)
            if (!state.isEditable) return WorkspaceReplaceIssue(WorkspaceReplaceProblem.UNREADABLE, state.loadError)
            if (state.hasExternalChanges) return WorkspaceReplaceIssue(WorkspaceReplaceProblem.EXTERNAL_CHANGES)
            if (!document.applyRecordedEdit(entry.after, entry.before, entry.undoEdits)) {
                return WorkspaceReplaceIssue(WorkspaceReplaceProblem.CHANGED_SINCE_REPLACE)
            }
            return null
        } finally {
            if (existing == null) {
                document.saveNow()
                documents.remove(entry.path)
            }
        }
    }

    /**
     * The changed lines of [result]'s file after Replace, with [contextLines] around each change,
     * or null when the file can't be read or no longer matches the search.
     */
    suspend fun diff(
        result: WorkspaceSearchFileResult,
        spec: WorkspaceReplaceSpec,
        contextLines: Int = 3,
    ): List<WorkspaceReplaceDiffRow>? = withContext(Dispatchers.IO) { currentDiff(result, spec, contextLines) }

    private fun currentDiff(
        result: WorkspaceSearchFileResult,
        spec: WorkspaceReplaceSpec,
        contextLines: Int,
    ): List<WorkspaceReplaceDiffRow>? {
        val text = editableDocument(result.path)?.run { state.text }
            ?: (readFile(result.path) as? AgentWorkspaceFileIO.Text)?.text
            ?: return null
        val planned = planAgainst(text, result.matches, spec) ?: return null
        return diffRows(text, planned, contextLines)
    }

    private fun editableDocument(path: String): WorkspaceReplaceDocument? = documents.find(path)?.takeIf { document ->
        document.state.let { it.isLoaded && it.isEditable }
    }

    private fun readFile(path: String): AgentWorkspaceFileIO.Read = AgentWorkspaceFileIO.read(Path.of(path), maxFileBytes())

    /** The edits for [text], or null when they are not exactly at [matches]' positions. */
    private fun planAgainst(text: String, matches: List<SearchMatch>, spec: WorkspaceReplaceSpec): List<PlannedEdit>? {
        val planned = WorkspaceReplaceEdits.plan(text, spec.pattern, spec.replacement, spec.mode)
        val isSame = planned.size == matches.size &&
            planned.indices.all { i ->
                val edit = planned[i]
                val match = matches[i]
                edit.line == match.line && edit.startColumn == match.startColumn && edit.endColumn == match.endColumn
            }
        return planned.takeIf { isSame }
    }
}
