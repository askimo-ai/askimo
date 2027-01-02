/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.changes.service

import io.askimo.core.agent.changes.domain.AgentFileChange
import io.askimo.core.agent.changes.domain.ChangeTrackingResult
import io.askimo.core.agent.changes.domain.RestoreResult
import io.askimo.core.agent.changes.domain.SnapshotFile
import io.askimo.core.agent.changes.domain.UntrackedArea
import io.askimo.core.agent.changes.domain.UntrackedReason
import io.askimo.core.config.AgentChangesConfig
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.util.AskimoHome
import io.askimo.core.vcs.git.GitCommandRunner
import io.askimo.core.vcs.git.GitOutcome
import io.askimo.core.vcs.git.GitRepoLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.invariantSeparatorsPathString

/**
 * Finds the files an agent changes in a workspace during a turn, and puts them back on request.
 *
 * [begin] snapshots the workspace before the agent runs and [finish] snapshots it again and lists the differences.
 * Each git repository in the workspace is one area ([GitSnapshotArea]); the rest of the workspace is copied
 * ([CopySnapshotArea]). Without git 2.40 the whole workspace is copied. An area that fails or exceeds its limits is
 * reported in [ChangeTrackingResult.untrackedAreas] and the others still count.
 *
 * Snapshots stay available until [close], so a change can be restored turns later. One tracker per conversation.
 */
class WorkspaceChangeTracker internal constructor(
    workspaceRoot: Path,
    private val storeDir: Path,
    private val limits: () -> AgentChangesConfig,
    private val runner: GitCommandRunner,
) : AutoCloseable {
    private val log = logger<WorkspaceChangeTracker>()
    private val workspace: Path = workspaceRoot.toAbsolutePath().normalize()
    private val mutex = Mutex()
    private val areasByKey = LinkedHashMap<String, SnapshotArea>()
    private val areasById = ConcurrentHashMap<String, SnapshotArea>()
    private var isGitSupported: Boolean? = null
    private var nextAreaNumber = 0

    @Volatile
    private var isClosed = false

    private var ownerChannel: FileChannel? = null
    private var ownerLock: FileLock? = null

    /** The workspace at the start of a turn; pass it to [finish]. */
    class TurnBaseline internal constructor(
        internal val snapshots: Map<String, AreaSnapshot>,
        val untrackedAreas: List<UntrackedArea>,
    )

    suspend fun begin(): TurnBaseline = mutex.withLock {
        check(!isClosed) { "Tracker is closed" }
        val areas = withContext(Dispatchers.IO) {
            claimStore()
            discoverAreas()
        }
        val (snapshots, untracked) = snapshotAll(areas)
        log.debug("[agent-changes] baseline of {} area(s), {} untracked", snapshots.size, untracked.size)
        TurnBaseline(snapshots, untracked)
    }

    suspend fun finish(baseline: TurnBaseline): ChangeTrackingResult = mutex.withLock {
        check(!isClosed) { "Tracker is closed" }
        val areas = baseline.snapshots.keys.mapNotNull { areasById[it] }
        val (after, untracked) = snapshotAll(areas)
        val untrackedAreas = (baseline.untrackedAreas + untracked).toMutableList()
        val changes = mutableListOf<AgentFileChange>()
        for (area in areas) {
            val from = baseline.snapshots[area.id]
            val to = after[area.id]
            if (from == null || to == null) continue
            try {
                val areaChanges = runInterruptible(Dispatchers.IO) { area.diff(from, to) }
                withContext(Dispatchers.IO) { areaChanges.mapNotNullTo(changes) { toFileChange(area, it) } }
            } catch (e: AreaUnavailableException) {
                log.warn("[agent-changes] could not list changes in {}: {}", area.root, e.message)
                untrackedAreas += UntrackedArea(relative(area.root), e.reason)
            }
        }
        log.debug("[agent-changes] {} changed file(s), {} untracked area(s)", changes.size, untrackedAreas.size)
        ChangeTrackingResult(changes.sortedBy { it.path }, untrackedAreas.distinct())
    }

    /** The bytes of [file], or `null` when they are over [maxBytes] or no longer available. */
    suspend fun readSnapshot(file: SnapshotFile, maxBytes: Long): ByteArray? = withContext(Dispatchers.IO) {
        areasById[file.areaId]?.let { area -> readSnapshotIn(area, file, maxBytes) }
    }

    private fun readSnapshotIn(area: SnapshotArea, file: SnapshotFile, maxBytes: Long): ByteArray? {
        val temporary = Files.createTempFile(Files.createDirectories(storeDir), "read", ".tmp")
        return try {
            area.copyTo(file, temporary)
            if (Files.size(temporary) > maxBytes) null else Files.readAllBytes(temporary)
        } catch (e: IOException) {
            log.warn("[agent-changes] could not read a snapshot of {}", file.areaId, e)
            null
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** The [FileDigests] value of [file]'s content, comparable with [AgentFileChange.currentDigest]; `null` when unavailable. */
    suspend fun digestOf(file: SnapshotFile): String? = withContext(Dispatchers.IO) {
        areasById[file.areaId]?.let { area -> digestIn(area, file) }
    }

    private fun digestIn(area: SnapshotArea, file: SnapshotFile): String? {
        val temporary = Files.createTempFile(Files.createDirectories(storeDir), "digest", ".tmp")
        return try {
            area.copyTo(file, temporary)
            if (file.isSymlink) FileDigests.ofLinkTarget(Files.readAllBytes(temporary)) else FileDigests.sha256(temporary)
        } catch (e: IOException) {
            log.warn("[agent-changes] could not read a snapshot of {}", file.areaId, e)
            null
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /**
     * Puts [change]'s file back as it was before the turn: writes its old content, or deletes it when the turn
     * added it. Unless [force], does nothing when the file no longer has the content the review recorded.
     */
    suspend fun restore(change: AgentFileChange, force: Boolean = false): RestoreResult = mutex.withLock {
        withContext(Dispatchers.IO) { restoreLocked(change, force) }
    }

    override fun close() {
        isClosed = true
        runner.killAll()
        areasById.values.forEach { it.close() }
        areasById.clear()
        releaseStore()
        val _ = runCatching { storeDir.toFile().deleteRecursively() }
            .onFailure { log.warn("[agent-changes] could not delete {}", storeDir, it) }
    }

    /** Locks [storeDir] so that [deleteLeftovers] in another Askimo process leaves it alone. */
    @Synchronized
    private fun claimStore() {
        if (ownerLock != null || isClosed) return
        val channel = FileChannel.open(
            Files.createDirectories(storeDir).resolve(OWNER_FILE),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        )
        ownerLock = runCatching { channel.tryLock() }.getOrNull()
        if (ownerLock == null) channel.close() else ownerChannel = channel
    }

    @Synchronized
    private fun releaseStore() {
        val _ = runCatching { ownerLock?.release() }
        val _ = runCatching { ownerChannel?.close() }
        ownerLock = null
        ownerChannel = null
    }

    private fun restoreLocked(change: AgentFileChange, force: Boolean): RestoreResult {
        val target = resolve(change.path) ?: return RestoreResult.Failed("Path is outside the workspace: ${change.path}")
        return try {
            if (!force && FileDigests.of(target) != change.currentDigest) return RestoreResult.ChangedSinceReview
            val baseline = change.baseline
            if (baseline == null) {
                Files.deleteIfExists(target)
            } else {
                val area = areasById[baseline.areaId] ?: return RestoreResult.Failed("The snapshot of ${change.path} is no longer available")
                writeBaseline(area, baseline, target)
            }
            log.debug("[agent-changes] restored a {} file", change.kind)
            RestoreResult.Restored
        } catch (e: IOException) {
            log.warn("[agent-changes] could not restore {}", change.path, e)
            RestoreResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun writeBaseline(area: SnapshotArea, baseline: SnapshotFile, target: Path) {
        val parent = Files.createDirectories(target.parent)
        val temporary = Files.createTempFile(parent, ".${target.fileName}.", ".askimo-tmp")
        try {
            area.copyTo(baseline, temporary)
            if (baseline.isSymlink) {
                val linkTarget = String(Files.readAllBytes(temporary), Charsets.UTF_8)
                Files.deleteIfExists(target)
                Files.createSymbolicLink(target, Path.of(linkTarget))
                return
            }
            applyPermissions(temporary, target, baseline.isExecutable)
            if (Files.isSymbolicLink(target)) Files.delete(target)
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** Keeps [target]'s permissions (a new file gets `rw-r--r--`) with the execute bits of the snapshot. */
    private fun applyPermissions(temporary: Path, target: Path, isExecutable: Boolean) {
        val permissions = try {
            if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) Files.getPosixFilePermissions(target).toMutableSet() else DEFAULT_PERMISSIONS.toMutableSet()
        } catch (_: UnsupportedOperationException) {
            return
        }
        permissions.removeAll(EXECUTE_FOR_READ.values.toSet())
        if (isExecutable) EXECUTE_FOR_READ.forEach { (read, execute) -> if (read in permissions) permissions += execute }
        Files.setPosixFilePermissions(temporary, permissions)
    }

    private fun toFileChange(area: SnapshotArea, change: AreaChange): AgentFileChange? {
        val path = relative(area.root.resolve(change.path))
        if (path.isEmpty() || path.startsWith("..")) return null
        val currentDigest = if (change.after == null) null else FileDigests.of(workspace.resolve(path))
        if (change.before == null && currentDigest == null) return null
        return AgentFileChange(path, change.before, currentDigest)
    }

    private suspend fun snapshotAll(areas: List<SnapshotArea>): Pair<Map<String, AreaSnapshot>, List<UntrackedArea>> = coroutineScope {
        val timeout = limits().snapshotTimeoutMillis.toLong()
        val results = areas.map { area ->
            async {
                val outcome = try {
                    withTimeoutOrNull(timeout) { runInterruptible(Dispatchers.IO) { area.snapshot() } }
                        ?: AreaUnavailableException(UntrackedReason.TIMEOUT, "Snapshot of ${area.root} timed out")
                } catch (e: AreaUnavailableException) {
                    e
                } catch (e: IOException) {
                    AreaUnavailableException(UntrackedReason.FAILED, "Snapshot of ${area.root} failed: ${e.message.orEmpty()}")
                }
                area to outcome
            }
        }.awaitAll()
        val snapshots = mutableMapOf<String, AreaSnapshot>()
        val untracked = mutableListOf<UntrackedArea>()
        for ((area, outcome) in results) {
            if (outcome is AreaSnapshot) {
                snapshots[area.id] = outcome
            } else if (outcome is AreaUnavailableException) {
                log.warn("[agent-changes] not tracking {}: {}", area.root, outcome.message)
                untracked += UntrackedArea(relative(area.root), outcome.reason)
            }
        }
        snapshots to untracked
    }

    /** The areas that cover the workspace now; existing ones are reused so their snapshots stay valid. */
    private fun discoverAreas(): List<SnapshotArea> {
        val isGitUsable = isGitSupported ?: checkGit().also { isGitSupported = it }
        if (!isGitUsable) return listOf(copyArea(workspace, emptySet()))
        val repos = GitRepoLocator(workspace) { runner.showToplevel(it) }.repoRoots().map { it.toAbsolutePath().normalize() }
        val enclosing = repos.singleOrNull()?.takeIf { workspace.startsWith(it) }
        if (enclosing != null) return listOf(gitArea(enclosing, enclosing.relativize(workspace).invariantSeparatorsPathString))
        return repos.map { gitArea(it, "") } + copyArea(workspace, repos.toSet())
    }

    private fun checkGit(): Boolean {
        if (runner.gitExecutable == null) return false
        val outcome = runner.output(workspace, listOf("version"), limits().snapshotTimeoutMillis.toLong(), failureExpected = true)
        val isSupported = outcome is GitOutcome.Success && GitSnapshotArea.isSupportedVersion(outcome.output)
        if (!isSupported) log.info("[agent-changes] git {} or newer not available; copying the workspace instead", GitSnapshotArea.MIN_GIT_VERSION)
        return isSupported
    }

    private fun gitArea(repoRoot: Path, scope: String): SnapshotArea = areasByKey.getOrPut("git:$repoRoot:$scope") {
        val id = newAreaId()
        GitSnapshotArea(id, runner, repoRoot, scope, storeDir.resolve(id), limits).also { areasById[id] = it }
    }

    private fun copyArea(root: Path, excluded: Set<Path>): SnapshotArea {
        val area = areasByKey.getOrPut("copy:$root") {
            val id = newAreaId()
            CopySnapshotArea(id, root, excluded, storeDir.resolve(id), limits).also { areasById[id] = it }
        }
        (area as CopySnapshotArea).excluded = excluded
        return area
    }

    private fun newAreaId(): String = "area-${++nextAreaNumber}"

    private fun relative(path: Path): String = workspace.relativize(path.toAbsolutePath().normalize()).invariantSeparatorsPathString

    private fun resolve(path: String): Path? {
        val resolved = try {
            workspace.resolve(path).normalize()
        } catch (_: InvalidPathException) {
            return null
        }
        return resolved.takeIf { it.startsWith(workspace) && it != workspace }
    }

    companion object {
        private const val OWNER_FILE = ".owner"
        private val leftoversChecked = AtomicBoolean(false)

        private val DEFAULT_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.GROUP_READ,
            PosixFilePermission.OTHERS_READ,
        )

        private val EXECUTE_FOR_READ = mapOf(
            PosixFilePermission.OWNER_READ to PosixFilePermission.OWNER_EXECUTE,
            PosixFilePermission.GROUP_READ to PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_READ to PosixFilePermission.OTHERS_EXECUTE,
        )

        /**
         * A tracker for [workspace] that keeps its snapshots in a new folder under [AskimoHome.agentChangesDir]. The
         * first call in a process also runs [deleteLeftovers].
         */
        fun create(workspace: Path): WorkspaceChangeTracker {
            if (leftoversChecked.compareAndSet(false, true)) deleteLeftovers()
            val limits = { AppConfig.agentChanges }
            return WorkspaceChangeTracker(
                workspace,
                AskimoHome.agentChangesDir().resolve(UUID.randomUUID().toString()),
                limits,
                GitCommandRunner(limits().snapshotTimeoutMillis.toLong()),
            )
        }

        /**
         * Deletes snapshots left by earlier runs that ended without closing their trackers. Skips the stores of
         * trackers that are still open, in this process or another.
         */
        fun deleteLeftovers() {
            deleteLeftoversIn(AskimoHome.agentChangesDir())
        }

        internal fun deleteLeftoversIn(dir: Path) {
            val log = logger<WorkspaceChangeTracker>()
            val stores = runCatching { if (Files.isDirectory(dir)) dir.toFile().listFiles().orEmpty().toList() else emptyList() }
                .getOrElse { emptyList() }
            for (store in stores) {
                if (isStoreInUse(store.toPath())) continue
                val _ = runCatching { store.deleteRecursively() }
                    .onFailure { log.warn("[agent-changes] could not delete {}", store, it) }
            }
        }

        private fun isStoreInUse(store: Path): Boolean {
            val owner = store.resolve(OWNER_FILE)
            if (!Files.exists(owner)) return false
            return try {
                FileChannel.open(owner, StandardOpenOption.WRITE).use { channel ->
                    val lock = channel.tryLock() ?: return true
                    lock.release()
                    false
                }
            } catch (_: OverlappingFileLockException) {
                true
            } catch (_: IOException) {
                true
            }
        }
    }
}
