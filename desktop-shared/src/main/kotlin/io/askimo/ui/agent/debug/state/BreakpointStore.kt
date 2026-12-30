/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.util.JsonUtils
import io.askimo.ui.agent.debug.model.BREAKPOINT_MAX_COUNT
import io.askimo.ui.agent.debug.model.BreakpointEntry
import io.askimo.ui.agent.debug.model.WorkspaceBreakpoints
import io.askimo.ui.common.workspace.ActiveWorkspace
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateSection
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Path

/** What [BreakpointStore.toggle] did. */
enum class BreakpointToggle {
    ADDED,
    REMOVED,

    /** Adding would pass [BREAKPOINT_MAX_COUNT]. */
    LIMIT_REACHED,

    /** The file isn't in the active workspace, the line doesn't exist, or the workspace's breakpoints are still loading. */
    UNAVAILABLE,
}

/**
 * The saved breakpoints: `{"files":[{"path":"src/App.java","lines":[4,10],"disabled":[10]}]}`, where `disabled` lists
 * the lines that are off and is left out when none is. Version 1 had no `disabled`.
 */
internal object BreakpointSection : WorkspaceStateSection<WorkspaceBreakpoints> {
    override val key = "breakpoints"
    override val version = 2

    override fun default(context: WorkspaceStateContext) = WorkspaceBreakpoints()

    override fun encode(value: WorkspaceBreakpoints): String = buildJsonObject {
        put(
            "files",
            JsonArray(
                value.files.entries.sortedBy { it.key }.map { (path, lines) ->
                    buildJsonObject {
                        put("path", JsonPrimitive(path))
                        put("lines", JsonArray(lines.sorted().map { JsonPrimitive(it) }))
                        val disabled = value.disabled[path].orEmpty().intersect(lines)
                        if (disabled.isNotEmpty()) put("disabled", JsonArray(disabled.sorted().map { JsonPrimitive(it) }))
                    }
                },
            ),
        )
    }.toString()

    override fun decode(stateJson: String, version: Int, context: WorkspaceStateContext): WorkspaceBreakpoints {
        require(version in 1..2) { "Unsupported breakpoint state format v$version." }
        val json = JsonUtils.json.parseToJsonElement(stateJson).jsonObject
        var remaining = BREAKPOINT_MAX_COUNT
        val files = LinkedHashMap<String, Set<Int>>()
        val disabled = LinkedHashMap<String, Set<Int>>()
        for (item in (json["files"] as? JsonArray).orEmpty()) {
            val file = item as? JsonObject ?: continue
            val path = file["path"].asString()?.takeIf(::isWorkspaceRelative)
            val lines = file["lines"].asLines().take(remaining).toSet()
            if (path != null && lines.isNotEmpty() && path !in files) {
                files[path] = lines
                file["disabled"].asLines().intersect(lines).takeIf { it.isNotEmpty() }?.let { disabled[path] = it }
                remaining -= lines.size
            }
        }
        return WorkspaceBreakpoints(files, disabled)
    }

    private fun JsonElement?.asString(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonElement?.asLines(): Set<Int> = (this as? JsonArray).orEmpty().mapNotNull { it.asLine() }.toSortedSet()

    private fun JsonElement.asLine(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it >= 1 }

    /** A path under the root with `/` separators and no `.` or `..` part, so a stored path can't leave the workspace. */
    private fun isWorkspaceRelative(path: String): Boolean = path.isNotBlank() &&
        !path.startsWith("/") &&
        !path.contains('\\') &&
        path.split('/').none { it.isEmpty() || it == "." || it == ".." }
}

/**
 * The line breakpoints of the active workspace, saved with its other state. [entries] are all of them, on or off, for
 * the editor and the breakpoints dialog; [breakpoints] are the ones that are on, and are what a debug session is given,
 * so turning one off takes it out of a running program. Both have absolute paths; the saved form is relative to the
 * workspace root.
 */
class BreakpointStore internal constructor(
    private val workspaceStateStore: WorkspaceStateStore,
    private val activeWorkspace: StateFlow<Workspace?>,
    scope: CoroutineScope,
) {
    private val lock = Any()
    private val mutableEntries = MutableStateFlow<List<BreakpointEntry>>(emptyList())
    private val mutableBreakpoints = MutableStateFlow<List<Breakpoint>>(emptyList())
    private val mutableStatuses = MutableStateFlow<Map<Breakpoint, BreakpointStatus>>(emptyMap())
    private val mutableIsReady = MutableStateFlow(false)

    // Guarded by `lock`: the workspace the state was loaded for (null while loading) and the state.
    private var loadedContext: WorkspaceStateContext? = null
    private var state = WorkspaceBreakpoints()

    /** Every breakpoint of the active workspace, on or off, by path and line. Empty while they load. */
    val entries: StateFlow<List<BreakpointEntry>> = mutableEntries.asStateFlow()

    /** The breakpoints of the active workspace that are on, by path and line. Empty while they load. */
    val breakpoints: StateFlow<List<Breakpoint>> = mutableBreakpoints.asStateFlow()

    /** What the running debug session reported for [breakpoints]; empty when none runs. */
    val statuses: StateFlow<Map<Breakpoint, BreakpointStatus>> = mutableStatuses.asStateFlow()

    val isReady: StateFlow<Boolean> = mutableIsReady.asStateFlow()

    init {
        scope.launch {
            activeWorkspace.collectLatest { workspace ->
                reset()
                if (workspace != null) {
                    val context = WorkspaceStateContext(workspace)
                    val loaded = withContext(Dispatchers.IO) { workspaceStateStore.get(BreakpointSection, context) }
                    synchronized(lock) {
                        if (activeWorkspace.value?.let(::WorkspaceStateContext) == context) {
                            loadedContext = context
                            state = loaded
                            publish(context)
                            mutableIsReady.value = true
                        }
                    }
                }
            }
        }
    }

    /** Adds a breakpoint, turned on, on the 1-based [line] of [file], or removes the one that is there, on or off. */
    fun toggle(file: File, line: Int): BreakpointToggle = synchronized(lock) {
        val context = loadedContext ?: return BreakpointToggle.UNAVAILABLE
        val path = relativePath(context.root, file)
        if (path == null || line < 1) return BreakpointToggle.UNAVAILABLE
        val hasBreakpoint = state.has(path, line)
        if (!hasBreakpoint && state.count >= BREAKPOINT_MAX_COUNT) return BreakpointToggle.LIMIT_REACHED
        update(context, state.toggled(path, line))
        if (hasBreakpoint) BreakpointToggle.REMOVED else BreakpointToggle.ADDED
    }

    /** Turns [targets] on or off; one that isn't a breakpoint of the workspace is ignored. */
    fun setEnabled(targets: Collection<Breakpoint>, isEnabled: Boolean) {
        edit(targets) { path, lines -> withEnabled(path, lines, isEnabled) }
    }

    /** Removes [targets], on or off. */
    fun remove(targets: Collection<Breakpoint>) {
        edit(targets) { path, lines -> without(path, lines) }
    }

    /** Removes every breakpoint of the workspace. */
    fun removeAll() {
        synchronized(lock) {
            val context = loadedContext ?: return
            if (state.count > 0) update(context, WorkspaceBreakpoints())
        }
    }

    /** Moves the breakpoints of [file] with its lines after its text changed from [oldText] to [newText]. */
    fun onTextChanged(file: File, oldText: String, newText: String) {
        synchronized(lock) {
            val context = loadedContext ?: return
            val path = relativePath(context.root, file) ?: return
            val shifted = state.shifted(path, oldText, newText)
            if (shifted != state) update(context, shifted)
        }
    }

    /** Shows what a debug session found for each breakpoint, such as one whose class hasn't loaded. */
    fun reportStatuses(statuses: Map<Breakpoint, BreakpointStatus>) {
        mutableStatuses.value = statuses
    }

    fun clearStatuses() {
        mutableStatuses.value = emptyMap()
    }

    private fun reset() {
        synchronized(lock) {
            loadedContext = null
            state = WorkspaceBreakpoints()
            mutableIsReady.value = false
            mutableEntries.value = emptyList()
            mutableBreakpoints.value = emptyList()
            mutableStatuses.value = emptyMap()
        }
    }

    /** Applies [change] to the lines of [targets] in each file of the workspace, and saves the result. */
    private fun edit(targets: Collection<Breakpoint>, change: WorkspaceBreakpoints.(path: String, lines: Set<Int>) -> WorkspaceBreakpoints) {
        synchronized(lock) {
            val context = loadedContext ?: return
            var updated = state
            for ((file, lines) in targets.groupBy({ it.path }, { it.line })) {
                val path = relativePath(context.root, file.toFile()) ?: continue
                updated = updated.change(path, lines.toSet())
            }
            if (updated != state) update(context, updated)
        }
    }

    private fun update(context: WorkspaceStateContext, updated: WorkspaceBreakpoints) {
        state = updated
        workspaceStateStore.set(BreakpointSection, context, updated)
        publish(context)
    }

    private fun publish(context: WorkspaceStateContext) {
        val root = rootPath(context.root)
        val entries = state.files.entries.sortedBy { it.key }.flatMap { (path, lines) ->
            val file = root.resolve(path)
            val disabled = state.disabled[path].orEmpty()
            lines.sorted().map { BreakpointEntry(Breakpoint(file, it), isEnabled = it !in disabled) }
        }
        mutableEntries.value = entries
        mutableBreakpoints.value = entries.filter { it.isEnabled }.map { it.breakpoint }
    }

    private fun rootPath(root: File): Path = root.toPath().toAbsolutePath().normalize()

    /** [file] relative to [root] with `/` separators, or null when it is the root or outside it. */
    private fun relativePath(root: File, file: File): String? {
        val rootPath = rootPath(root)
        val filePath = file.toPath().toAbsolutePath().normalize()
        if (filePath == rootPath || !filePath.startsWith(rootPath)) return null
        return rootPath.relativize(filePath).joinToString("/")
    }
}

/** The breakpoints of one Agent host, following [activeWorkspace]. */
@Composable
fun rememberBreakpointStore(activeWorkspace: ActiveWorkspace): BreakpointStore {
    val scope = remember(activeWorkspace) { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    DisposableEffect(scope) {
        onDispose { scope.cancel() }
    }
    return remember(activeWorkspace, scope) {
        BreakpointStore(WorkspaceStateStore.shared, activeWorkspace.workspace, scope)
    }
}
