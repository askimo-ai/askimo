/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun

import io.askimo.core.agent.domain.Workspace
import io.askimo.core.util.JsonUtils
import io.askimo.ui.agent.state.ActiveWorkspace
import io.askimo.ui.agent.state.WorkspaceStateContext
import io.askimo.ui.agent.state.WorkspaceStateSection
import io.askimo.ui.agent.state.WorkspaceStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.nio.file.InvalidPathException
import java.nio.file.Paths
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

internal const val QUICK_RUN_MAX_COUNT = 50
internal const val QUICK_RUN_MAX_NAME_LENGTH = 60
internal const val QUICK_RUN_MAX_COMMAND_LENGTH = 4_000
internal const val QUICK_RUN_MAX_ENV_COUNT = 50
internal const val QUICK_RUN_MAX_ENV_VALUE_LENGTH = 4_000

internal data class QuickRun(
    val id: String,
    val name: String,
    val command: String,
    val workingDirectory: String = "",
    val useShellEnvironment: Boolean = true,
    val env: List<EnvVar> = emptyList(),
)

internal data class EnvVar(
    val name: String,
    val value: String,
)

internal data class QuickRunState(
    val items: List<QuickRun> = emptyList(),
)

internal fun newQuickRunId(): String = UUID.randomUUID().toString()

internal data class QuickRunValidationError(
    val quickRunId: String,
    val field: String,
    val message: String,
)

internal data class QuickRunValidationResult(
    val errors: List<QuickRunValidationError>,
) {
    val isValid: Boolean get() = errors.isEmpty()
}

internal fun validateQuickRunState(
    state: QuickRunState,
    workspaceRoot: File,
): QuickRunValidationResult {
    val errors = mutableListOf<QuickRunValidationError>()
    fun error(id: String, field: String, message: String) {
        errors += QuickRunValidationError(id, field, message)
    }

    if (state.items.size > QUICK_RUN_MAX_COUNT) {
        error("", "items", "A workspace can have at most $QUICK_RUN_MAX_COUNT Quick Runs.")
    }

    val ids = mutableSetOf<String>()
    val names = mutableSetOf<String>()
    state.items.forEach { quickRun ->
        if (quickRun.id.isBlank()) {
            error(quickRun.id, "id", "Quick Run id is required.")
        } else if (!ids.add(quickRun.id)) {
            error(quickRun.id, "id", "Quick Run ids must be unique.")
        }

        val trimmedName = quickRun.name.trim()
        if (trimmedName.isEmpty()) {
            error(quickRun.id, "name", "Name is required.")
        } else {
            if (trimmedName.length > QUICK_RUN_MAX_NAME_LENGTH) {
                error(quickRun.id, "name", "Name must be at most $QUICK_RUN_MAX_NAME_LENGTH characters.")
            }
            if (!names.add(trimmedName.lowercase(Locale.ROOT))) {
                error(quickRun.id, "name", "Names must be unique within the workspace.")
            }
        }

        if (quickRun.command.trim().isEmpty()) {
            error(quickRun.id, "command", "Command is required.")
        } else if (quickRun.command.trim().length > QUICK_RUN_MAX_COMMAND_LENGTH) {
            error(quickRun.id, "command", "Command must be at most $QUICK_RUN_MAX_COMMAND_LENGTH characters.")
        }

        val workingDirectory = try {
            resolveQuickRunWorkingDirectory(quickRun.workingDirectory, workspaceRoot)
        } catch (_: InvalidPathException) {
            null
        } catch (_: SecurityException) {
            null
        }
        if (workingDirectory == null || !workingDirectory.isDirectory) {
            error(quickRun.id, "workingDirectory", "Working directory must be an existing folder.")
        }

        errors += validateQuickRunEnv(quickRun.id, quickRun.env)
    }
    return QuickRunValidationResult(errors)
}

/** Errors use the field `env` for the variable count and `env.NAME` for a single variable. */
internal fun validateQuickRunEnv(quickRunId: String, env: List<EnvVar>): List<QuickRunValidationError> {
    val errors = mutableListOf<QuickRunValidationError>()
    if (env.size > QUICK_RUN_MAX_ENV_COUNT) {
        errors += QuickRunValidationError(
            quickRunId,
            "env",
            "A Quick Run can have at most $QUICK_RUN_MAX_ENV_COUNT environment variables.",
        )
    }
    val envNames = mutableSetOf<String>()
    env.forEach { variable ->
        val field = "env.${variable.name}"
        if (!ENV_NAME.matches(variable.name)) {
            errors += QuickRunValidationError(quickRunId, field, "Use a valid environment variable name.")
        }
        if (!envNames.add(variable.name.uppercase(Locale.ROOT))) {
            errors += QuickRunValidationError(quickRunId, field, "Environment variable names must be unique.")
        }
        if (variable.value.length > QUICK_RUN_MAX_ENV_VALUE_LENGTH) {
            errors += QuickRunValidationError(
                quickRunId,
                field,
                "Environment variable values must be at most $QUICK_RUN_MAX_ENV_VALUE_LENGTH characters.",
            )
        }
    }
    return errors
}

/**
 * Stores workspace-contained paths relative to [workspaceRoot], and outside paths absolutely.
 * The returned relative paths always use `/`, independent of the current platform.
 */
internal fun normalizeQuickRunWorkingDirectory(directory: String, workspaceRoot: File): String {
    if (directory.isBlank()) return ""
    val root = workspaceRoot.toPath().toAbsolutePath().normalize()
    val expanded = expandHomeDirectory(directory.trim())
    val input = Paths.get(expanded)
    val resolved = (if (input.isAbsolute) input else root.resolve(input)).normalize()
    return if (resolved.startsWith(root)) {
        root.relativize(resolved).toString().replace(File.separatorChar, '/')
    } else {
        resolved.toString()
    }
}

/** Resolves a stored working directory without silently falling back when it no longer exists. */
internal fun resolveQuickRunWorkingDirectory(directory: String, workspaceRoot: File): File {
    val root = workspaceRoot.toPath().toAbsolutePath().normalize()
    if (directory.isBlank()) return root.toFile()
    val expanded = expandHomeDirectory(directory.trim())
    val path = Paths.get(expanded)
    return (if (path.isAbsolute) path else root.resolve(path)).normalize().toFile()
}

private fun expandHomeDirectory(path: String): String {
    if (path == "~") return System.getProperty("user.home")
    if (path.startsWith("~/") || path.startsWith("~\\")) {
        return System.getProperty("user.home") + path.substring(1)
    }
    return path
}

private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

internal object QuickRunSection : WorkspaceStateSection<QuickRunState> {
    override val key = "quickRuns"
    override val version = 1

    override fun default(context: WorkspaceStateContext) = QuickRunState()

    override fun encode(value: QuickRunState): String = buildJsonObject {
        put(
            "items",
            JsonArray(
                value.items.map { quickRun ->
                    buildJsonObject {
                        put("id", JsonPrimitive(quickRun.id))
                        put("name", JsonPrimitive(quickRun.name))
                        put("command", JsonPrimitive(quickRun.command))
                        put("workingDirectory", JsonPrimitive(quickRun.workingDirectory))
                        put("useShellEnvironment", JsonPrimitive(quickRun.useShellEnvironment))
                        put(
                            "env",
                            JsonArray(
                                quickRun.env.map { variable ->
                                    buildJsonObject {
                                        put("name", JsonPrimitive(variable.name))
                                        put("value", JsonPrimitive(variable.value))
                                    }
                                },
                            ),
                        )
                    }
                },
            ),
        )
    }.toString()

    override fun decode(stateJson: String, version: Int, context: WorkspaceStateContext): QuickRunState {
        require(version == 1) { "Unsupported Quick Run state format v$version." }
        val json = JsonUtils.json.parseToJsonElement(stateJson).jsonObject
        val items = (json["items"] as? JsonArray).orEmpty()
        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        val quickRuns = items
            .mapNotNull { item -> (item as? JsonObject)?.let(::decodeQuickRun) }
            .filter { quickRun ->
                val normalizedName = quickRun.name.lowercase(Locale.ROOT)
                val isUnique = quickRun.id !in ids && normalizedName !in names
                if (isUnique) {
                    ids += quickRun.id
                    names += normalizedName
                }
                isUnique
            }
            .take(QUICK_RUN_MAX_COUNT)
        return QuickRunState(quickRuns)
    }

    private fun decodeQuickRun(json: JsonObject): QuickRun? {
        val id = json.string("id")?.takeIf(String::isNotBlank) ?: return null
        val name = json.string("name")?.run {
            trim().takeIf { it.isNotEmpty() && it.length <= QUICK_RUN_MAX_NAME_LENGTH }
        } ?: return null
        val command = json.string("command")?.run {
            trim().takeIf { it.isNotEmpty() && it.length <= QUICK_RUN_MAX_COMMAND_LENGTH }
        } ?: return null

        val envNames = mutableSetOf<String>()
        val env = (json["env"] as? JsonArray).orEmpty().mapNotNull { item ->
            val variable = item as? JsonObject
            val nameValue = variable?.string("name")?.takeIf(ENV_NAME::matches)
            val value = variable?.string("value").orEmpty()
            if (nameValue == null || !envNames.add(nameValue.uppercase(Locale.ROOT)) || value.length > QUICK_RUN_MAX_ENV_VALUE_LENGTH) {
                null
            } else {
                EnvVar(nameValue, value)
            }
        }.take(QUICK_RUN_MAX_ENV_COUNT)

        return QuickRun(
            id = id,
            name = name,
            command = command,
            workingDirectory = json.string("workingDirectory").orEmpty(),
            useShellEnvironment = json.boolean("useShellEnvironment") != false,
            env = env,
        )
    }

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content

    private fun JsonObject.boolean(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull
}

/**
 * When each Quick Run was last started or restarted (epoch millis by Quick Run id), kept apart
 * from [QuickRunSection] so running a Quick Run never changes its configuration.
 */
internal object QuickRunUsageSection : WorkspaceStateSection<Map<String, Long>> {
    override val key = "quickRuns.usage"
    override val version = 1

    override fun default(context: WorkspaceStateContext): Map<String, Long> = emptyMap()

    override fun encode(value: Map<String, Long>): String = buildJsonObject {
        put(
            "lastRunAt",
            buildJsonObject {
                value.forEach { (id, lastRunAt) -> put(id, JsonPrimitive(lastRunAt)) }
            },
        )
    }.toString()

    override fun decode(stateJson: String, version: Int, context: WorkspaceStateContext): Map<String, Long> {
        require(version == 1) { "Unsupported Quick Run usage format v$version." }
        val json = JsonUtils.json.parseToJsonElement(stateJson).jsonObject
        val entries = json["lastRunAt"] as? JsonObject ?: return emptyMap()
        return entries.mapNotNull { (id, value) ->
            val lastRunAt = (value as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull
            if (id.isBlank() || lastRunAt == null) null else id to lastRunAt
        }.toMap()
    }
}

/** Most recently run first; Quick Runs that never ran keep their saved order after them. */
internal fun List<QuickRun>.sortedByLastRun(lastRunAt: Map<String, Long>): List<QuickRun> = if (lastRunAt.isEmpty()) this else sortedByDescending { lastRunAt[it.id] ?: Long.MIN_VALUE }

internal class QuickRunStore(
    private val workspaceStateStore: WorkspaceStateStore,
    private val activeWorkspace: StateFlow<Workspace?>,
    scope: CoroutineScope,
) {
    private val revision = AtomicLong()
    private val usageLock = Any()
    private val mutableState = MutableStateFlow(QuickRunState())
    private val mutableLastRunAt = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val mutableIsReady = MutableStateFlow(false)
    private val loadedContext = MutableStateFlow<WorkspaceStateContext?>(null)
    val state: StateFlow<QuickRunState> = mutableState

    /** When each Quick Run of the active workspace was last run (epoch millis by id). */
    val lastRunAt: StateFlow<Map<String, Long>> = mutableLastRunAt.asStateFlow()
    val isReady: StateFlow<Boolean> = mutableIsReady.asStateFlow()
    internal val loadedWorkspaceContext: StateFlow<WorkspaceStateContext?> = loadedContext.asStateFlow()

    init {
        scope.launch {
            activeWorkspace.collectLatest { workspace ->
                val context = workspace?.let(::WorkspaceStateContext)
                mutableIsReady.value = false
                loadedContext.value = null
                mutableState.value = QuickRunState()
                mutableLastRunAt.value = emptyMap()
                if (context != null) {
                    val loadRevision = revision.get()
                    val (loaded, usage) = withContext(Dispatchers.IO) {
                        workspaceStateStore.get(QuickRunSection, context) to
                            workspaceStateStore.get(QuickRunUsageSection, context)
                    }
                    if (activeWorkspace.value?.let(::WorkspaceStateContext) == context && revision.get() == loadRevision) {
                        val ids = loaded.items.mapTo(HashSet()) { it.id }
                        mutableLastRunAt.value = usage.filterKeys { it in ids }
                        mutableState.value = loaded
                        loadedContext.value = context
                        mutableIsReady.value = true
                    }
                }
            }
        }
    }

    /** Validates, normalizes, publishes, and persists the current workspace's Quick Run list. */
    fun save(items: List<QuickRun>) {
        val workspace = checkNotNull(activeWorkspace.value) { "Cannot save Quick Runs without an active workspace." }
        val context = WorkspaceStateContext(workspace)
        check(mutableIsReady.value && loadedContext.value == context) {
            "Quick Runs are still loading for the active workspace."
        }
        val original = QuickRunState(items)
        val initialValidation = validateQuickRunState(original, context.root)
        require(initialValidation.isValid) {
            initialValidation.errors.joinToString(separator = "\n") { "${it.field}: ${it.message}" }
        }
        val normalized = QuickRunState(
            items.map { quickRun ->
                quickRun.copy(
                    name = quickRun.name.trim(),
                    command = quickRun.command.trim(),
                    workingDirectory = normalizeQuickRunWorkingDirectory(quickRun.workingDirectory, context.root),
                )
            },
        )
        val validation = validateQuickRunState(normalized, context.root)
        require(validation.isValid) {
            validation.errors.joinToString(separator = "\n") { "${it.field}: ${it.message}" }
        }
        revision.incrementAndGet()
        workspaceStateStore.set(QuickRunSection, context, normalized)
        mutableState.value = normalized
        pruneLastRunAt(context, normalized.items)
    }

    /** Marks [quickRunId] as run now so Quick Run lists show it first; a no-op while loading. */
    fun recordRun(quickRunId: String) {
        val context = activeWorkspace.value?.let(::WorkspaceStateContext) ?: return
        synchronized(usageLock) {
            if (!mutableIsReady.value || loadedContext.value != context) return
            if (mutableState.value.items.none { it.id == quickRunId }) return
            val current = mutableLastRunAt.value
            val now = System.currentTimeMillis()
            // Strictly increasing, so two runs in the same millisecond (or after a clock change) keep their order.
            val runAt = current.values.maxOrNull()?.let { maxOf(now, it + 1) } ?: now
            val updated = current + (quickRunId to runAt)
            mutableLastRunAt.value = updated
            workspaceStateStore.set(QuickRunUsageSection, context, updated)
        }
    }

    private fun pruneLastRunAt(context: WorkspaceStateContext, items: List<QuickRun>) {
        synchronized(usageLock) {
            val current = mutableLastRunAt.value
            val ids = items.mapTo(HashSet()) { it.id }
            val pruned = current.filterKeys { it in ids }
            if (pruned.size == current.size) return
            mutableLastRunAt.value = pruned
            workspaceStateStore.set(QuickRunUsageSection, context, pruned)
        }
    }

    companion object {
        private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        val shared: QuickRunStore by lazy {
            QuickRunStore(WorkspaceStateStore.shared, ActiveWorkspace.workspace, applicationScope)
        }
    }
}
