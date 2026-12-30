/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsOperationStep
import io.askimo.core.vcs.VcsOutputLine
import io.askimo.core.vcs.VcsPullMode
import io.askimo.core.vcs.VcsRef
import io.askimo.core.vcs.VcsResetMode
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsWriteBlock
import io.askimo.core.vcs.VcsWriteResult
import io.askimo.core.vcs.git.GitFileHistory.Companion.isObjectId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * The write actions of [GitWorkspaceRepository]. They run one at a time on the provider's write thread
 * ([dispatcher]) with no prompts, and a failure carries git's message and the command to run again in a terminal.
 * [environment] reads the app's environment variables, which git inherits.
 */
internal class GitRepoWriter(
    private val runner: GitCommandRunner,
    private val dispatcher: CoroutineDispatcher,
    private val isClosed: () -> Boolean,
    private val environment: (String) -> String? = System::getenv,
) {
    private val log = logger<GitRepoWriter>()

    /** What `git version` printed, once it could be read. */
    @Volatile
    private var versionOutput: String? = null

    /** `git fetch --progress`; [onOutput] gets its lines, progress included, as they arrive. */
    suspend fun fetch(repoRoot: Path, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = onWriteThread("fetch", repoRoot) { root ->
        val outcome = runner.write(root, FETCH_ARGS, FETCH_IDLE_TIMEOUT_MILLIS, idle = true, env = remoteEnvironment(root), onOutput = onOutput)
        resultOf(outcome, FETCH_TERMINAL_COMMAND, FETCH_IDLE_TIMEOUT_MILLIS, idle = true)
    }

    /**
     * `git push --progress`, with `--set-upstream origin HEAD` when the branch has no upstream yet. The upstream is
     * `branch.<name>.merge` in git's config, so a branch whose remote branch was deleted is pushed there again. On a
     * detached `HEAD` plain `git push` runs, and git says why it refuses. The `pre-push` hook may stay silent for long,
     * hence [PUSH_IDLE_TIMEOUT_MILLIS].
     *
     * With [force] and an upstream, `--force-with-lease`, which refuses when the remote branch is not where the
     * remote-tracking branch says, plus `--force-if-includes` (git 2.30), which also refuses when a fetch brought commits
     * the local branch does not have. Without an upstream there is nothing to replace, and [force] is ignored.
     */
    suspend fun push(repoRoot: Path, force: Boolean = false, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = onWriteThread("push", repoRoot) { root ->
        val branch = check(root, CURRENT_BRANCH_ARGS)?.trim().orEmpty().ifEmpty { null }
        val hasUpstream = branch == null || check(root, listOf("config", "--get", "branch.$branch.merge")) != null
        if (force && !hasUpstream) log.warn("[git-write] push in {}: force asked for branch {} without an upstream; pushing plainly", root, branch)
        val args = when {
            !hasUpstream -> SET_UPSTREAM_ARGS
            force && supportsForceIfIncludes(root) -> FORCE_WITH_LEASE_ARGS + FORCE_IF_INCLUDES
            force -> FORCE_WITH_LEASE_ARGS
            else -> emptyList()
        }
        log.debug("[git-write] push in {}: branch {}, upstream {}, args {}", root, branch, if (hasUpstream) "set" else "not set; setting origin", args)
        val outcome = runner.write(root, listOf("push", "--progress") + args, PUSH_IDLE_TIMEOUT_MILLIS, idle = true, env = remoteEnvironment(root), onOutput = onOutput)
        resultOf(outcome, terminalCommand(listOf("git", "push") + args), PUSH_IDLE_TIMEOUT_MILLIS, idle = true)
    }

    /**
     * `git pull --progress` in [mode], given on the command line so that `pull.rebase`, `pull.ff` and `merge.ff` cannot
     * change it. A merge or a rebase rewrites files and hooks may run, hence [PULL_IDLE_TIMEOUT_MILLIS] of silence, as
     * for a switch: a pull stopped halfway is worse than a wait. [autostash] adds `--autostash` to a rebase only.
     */
    suspend fun pull(repoRoot: Path, mode: VcsPullMode, autostash: Boolean = false, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = onWriteThread("pull", repoRoot) { root ->
        val args = buildList {
            addAll(PULL_ARGS)
            addAll(pullModeArgs(mode))
            addAll(listOfNotNull(AUTOSTASH.takeIf { autostash && mode == VcsPullMode.REBASE }))
        }
        log.debug("[git-write] pull in {}: {}, autostash {}", root, mode, autostash)
        val outcome = runner.write(root, listOf("pull", "--progress") + args, PULL_IDLE_TIMEOUT_MILLIS, idle = true, env = remoteEnvironment(root), onOutput = onOutput)
        resultOf(outcome, terminalCommand(listOf("git", "pull") + args), PULL_IDLE_TIMEOUT_MILLIS, idle = true)
    }

    /**
     * `git rebase --autostash <ontoOid> [branch]`: git checks [branch] out first when it is given, and the uncommitted
     * changes come along. No editor opens ([NO_EDITOR]). Commits are replayed and hooks may run, so only
     * [PULL_IDLE_TIMEOUT_MILLIS] of silence stops git, as for a pull.
     */
    suspend fun rebase(repoRoot: Path, ontoOid: String, branch: String? = null, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = onWriteThread("rebase", repoRoot) { root ->
        when {
            !ontoOid.isObjectId() -> {
                log.warn("[git-write] rebase in {}: onto {} is not an object id", root, ontoOid)
                UNAVAILABLE
            }

            branch != null && !isLocalBranch(root, branch) -> VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)

            else -> {
                val args = buildList {
                    addAll(listOf("rebase"))
                    add(AUTOSTASH)
                    add(ontoOid)
                    addAll(listOfNotNull(branch))
                }
                log.debug("[git-write] rebase in {}: {} onto {}", root, branch ?: "current branch", ontoOid)
                val outcome = runner.write(root, args, PULL_IDLE_TIMEOUT_MILLIS, idle = true, env = NO_EDITOR, onOutput = onOutput)
                resultOf(outcome, terminalCommand(listOf("git") + args), PULL_IDLE_TIMEOUT_MILLIS, idle = true)
            }
        }
    }

    /**
     * `git cherry-pick <commitOid>`: the commit's changes on top of `HEAD`, as a new commit with the commit's author
     * and message. [recordOrigin] adds `-x`, which appends "(cherry picked from commit …)" to the message; [noCommit]
     * adds `-n`, which leaves the changes in the index and the working tree and makes no commit, so [recordOrigin] has
     * nothing to add to and is ignored. No editor opens ([NO_EDITOR]). Hooks may run, so only [PULL_IDLE_TIMEOUT_MILLIS]
     * of silence stops git, as for a rebase. Git refuses a merge commit, which needs `-m`, and a pick that would
     * overwrite uncommitted changes.
     */
    suspend fun cherryPick(
        repoRoot: Path,
        commitOid: String,
        recordOrigin: Boolean = false,
        noCommit: Boolean = false,
        onOutput: (VcsOutputLine) -> Unit = {},
    ): VcsWriteResult = onWriteThread("cherry-pick", repoRoot) { root ->
        if (!commitOid.isObjectId()) {
            log.warn("[git-write] cherry-pick in {}: {} is not an object id", root, commitOid)
            UNAVAILABLE
        } else {
            val args = buildList {
                add("cherry-pick")
                if (noCommit) {
                    add("--no-commit")
                } else if (recordOrigin) {
                    add("-x")
                }
                add(commitOid)
            }
            log.debug("[git-write] cherry-pick in {}: {}, no commit: {}, record origin: {}", root, commitOid, noCommit, recordOrigin)
            val outcome = runner.write(root, args, PULL_IDLE_TIMEOUT_MILLIS, idle = true, env = NO_EDITOR, onOutput = onOutput)
            resultOf(outcome, terminalCommand(listOf("git") + args), PULL_IDLE_TIMEOUT_MILLIS, idle = true)
        }
    }

    /**
     * `git revert <commitOid>`: a new commit on top of `HEAD` that undoes the commit's changes, with the message
     * `Revert "<subject>"` and the commit's ID. [noCommit] adds `--no-commit`, which leaves the undone changes in the
     * index and the working tree and makes no commit. Git then leaves `REVERT_HEAD` even when it succeeded, so
     * `git revert --quit` forgets that, and nothing stays in progress, as for `cherry-pick --no-commit`; the staged
     * changes, or the conflicts, stay. No editor opens ([NO_EDITOR]). Hooks may run, so only [PULL_IDLE_TIMEOUT_MILLIS]
     * of silence stops git, as for a rebase. Git refuses a merge commit, which needs `-m`, a revert that would
     * overwrite uncommitted changes, and one whose changes are in `HEAD` already.
     */
    suspend fun revert(
        repoRoot: Path,
        commitOid: String,
        noCommit: Boolean = false,
        onOutput: (VcsOutputLine) -> Unit = {},
    ): VcsWriteResult = onWriteThread("revert", repoRoot) { root ->
        if (!commitOid.isObjectId()) {
            log.warn("[git-write] revert in {}: {} is not an object id", root, commitOid)
            UNAVAILABLE
        } else {
            val args = listOf("revert", if (noCommit) "--no-commit" else "--no-edit", commitOid)
            log.debug("[git-write] revert in {}: {}, no commit: {}", root, commitOid, noCommit)
            val outcome = runner.write(root, args, PULL_IDLE_TIMEOUT_MILLIS, idle = true, env = NO_EDITOR, onOutput = onOutput)
            if (noCommit) forgetRevert(root)
            resultOf(outcome, terminalCommand(listOf("git") + args), PULL_IDLE_TIMEOUT_MILLIS, idle = true)
        }
    }

    /** After `revert --no-commit`: `git revert --quit` removes `REVERT_HEAD` and leaves the index and the working tree as they are. */
    private fun forgetRevert(root: Path) {
        val gitDir = GitRepoLocator.gitDirOf(root)
        if (gitDir != null && GitOperationFiles.isReverting(gitDir)) {
            runner.write(root, listOf("revert", "--quit"), PULL_IDLE_TIMEOUT_MILLIS, idle = true, env = NO_EDITOR)
        }
    }

    /**
     * `git reset --soft`, `--mixed` or `--hard <commitOid>`: the checked-out branch goes to the commit, and the index and
     * the working tree follow as [mode] says. No hook runs, but `--hard` writes files and filters such as Git LFS may run
     * then, so it gets [RESTORE_TIMEOUT_MILLIS] in all, as a discard does. Git refuses a soft reset in the middle of a
     * merge, and only moves `HEAD` itself on a detached `HEAD`, which callers should not offer.
     */
    suspend fun reset(repoRoot: Path, commitOid: String, mode: VcsResetMode, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = onWriteThread("reset", repoRoot) { root ->
        if (!commitOid.isObjectId()) {
            log.warn("[git-write] reset in {}: {} is not an object id", root, commitOid)
            UNAVAILABLE
        } else {
            val args = listOf("reset", resetFlag(mode), commitOid)
            log.debug("[git-write] reset in {}: {} to {}", root, mode, commitOid)
            val outcome = runner.write(root, args, RESTORE_TIMEOUT_MILLIS, idle = false, onOutput = onOutput)
            resultOf(outcome, terminalCommand(listOf("git") + args), RESTORE_TIMEOUT_MILLIS, idle = false)
        }
    }

    /**
     * `git rebase`, `git merge`, `git cherry-pick` or `git revert` with `--continue`, `--skip` or `--abort`, chosen by
     * the files in the git dir: a rebase comes first, as for the summary, since it leaves the cherry-pick files too.
     * `git am` uses the rebase folder too and is left to the terminal.
     */
    suspend fun operationStep(repoRoot: Path, step: VcsOperationStep, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = onWriteThread("operation step", repoRoot) { root ->
        val gitDir = GitRepoLocator.gitDirOf(root)
        val command = when {
            gitDir == null -> null
            GitOperationFiles.isRebasing(gitDir) -> "rebase"
            GitOperationFiles.isMerging(gitDir) && step != VcsOperationStep.SKIP -> "merge"
            GitOperationFiles.isCherryPicking(gitDir) -> "cherry-pick"
            GitOperationFiles.isReverting(gitDir) -> "revert"
            else -> null
        }
        if (command == null) {
            log.info("[git-write] {} in {}: no rebase, merge, cherry-pick or revert with that step in progress", step, root)
            VcsWriteResult.Blocked(VcsWriteBlock.NO_OPERATION)
        } else {
            val args = listOf(command, "--" + step.name.lowercase())
            log.debug("[git-write] {} in {}", args, root)
            val outcome = runner.write(root, args, PULL_IDLE_TIMEOUT_MILLIS, idle = true, env = NO_EDITOR, onOutput = onOutput)
            resultOf(outcome, terminalCommand(listOf("git") + args), PULL_IDLE_TIMEOUT_MILLIS, idle = true)
        }
    }

    /** `git add` for conflicted [paths]: it records each file as it is, or its deletion when it is gone. */
    suspend fun markResolved(repoRoot: Path, paths: List<String>): VcsWriteResult = onWriteThread("mark resolved", repoRoot) { root ->
        if (paths.isEmpty()) {
            log.warn("[git-write] mark resolved: no paths")
            UNAVAILABLE
        } else {
            addPaths(root, paths) {} ?: VcsWriteResult.Done()
        }
    }

    /**
     * `git restore --source HEAD --staged --worktree` for [paths]: the index and the working tree go back to `HEAD`,
     * and a path that `HEAD` does not have leaves both. Git 2.23 added `restore`.
     */
    suspend fun discardChanges(repoRoot: Path, paths: List<String>): VcsWriteResult = onWriteThread("discard changes", repoRoot) { root ->
        when {
            paths.isEmpty() -> {
                log.warn("[git-write] discard changes: no paths")
                UNAVAILABLE
            }

            !supportsSwitchAndRestore(root) -> VcsWriteResult.Blocked(VcsWriteBlock.GIT_TOO_OLD_FOR_RESTORE)

            else -> {
                val args = buildList {
                    addAll(LITERAL_PATHSPECS)
                    addAll(RESTORE_ARGS)
                    add("--")
                    addAll(paths)
                }
                log.debug("[git-write] discard changes in {}: {} path(s)", root, paths.size)
                val outcome = runner.write(root, args, RESTORE_TIMEOUT_MILLIS, idle = false)
                resultOf(outcome, terminalCommand(listOf("git") + args), RESTORE_TIMEOUT_MILLIS, idle = false)
            }
        }
    }

    /**
     * Deletes [path] from the disk, a folder with everything in it, without following symbolic links. When the
     * index had the file and `HEAD` did not, `git add` then drops it from the index. A path outside the repository, the
     * repository itself and its `.git` are refused.
     */
    suspend fun removePath(repoRoot: Path, path: String): VcsWriteResult = onWriteThread("remove", repoRoot) { root ->
        val target = root.resolve(path).normalize()
        if (path.isBlank() || target == root || !target.startsWith(root) || root.relativize(target).first().toString().equals(GIT_DIR, ignoreCase = true)) {
            log.warn("[git-write] remove: {} is not a path inside {}", path, root)
            UNAVAILABLE
        } else {
            val isOnlyInIndex = isOnlyInIndex(root, path)
            log.debug("[git-write] remove in {}: 1 path, dropping it from the index: {}", root, isOnlyInIndex)
            val failure = deleteTree(target)
            when {
                failure != null -> failure
                isOnlyInIndex -> addPaths(root, listOf(path)) {} ?: VcsWriteResult.Done()
                else -> VcsWriteResult.Done()
            }
        }
    }

    /** Whether the index has a file at [path] that `HEAD` does not: a staged new file, or the new name of a rename. */
    private fun isOnlyInIndex(root: Path, path: String): Boolean {
        val indexed = check(root, LITERAL_PATHSPECS + listOf("ls-files", "--cached", "-z", "--", path))?.split('\u0000').orEmpty()
        return path in indexed && check(root, listOf("cat-file", "-e", "HEAD:$path")) == null
    }

    /** Deletes [target], and everything in it when it is a folder, without following symbolic links; the failure, or null. */
    private fun deleteTree(target: Path): VcsWriteResult? = try {
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) Files.walkFileTree(target, DeletingVisitor)
        null
    } catch (e: IOException) {
        log.warn("[git-write] remove: could not delete {}", target, e)
        VcsWriteResult.Failed("Could not delete ${target.fileName}: ${e.message ?: e.javaClass.simpleName}", terminalCommand = null)
    }

    /**
     * `git switch` to [target] once git accepts its branch names. `--progress` keeps git printing while it updates many
     * files, so only [SWITCH_IDLE_TIMEOUT_MILLIS] of silence stops it: a checkout stopped halfway is worse than a wait.
     */
    suspend fun switchBranch(repoRoot: Path, target: VcsSwitchTarget): VcsWriteResult = onWriteThread("switch", repoRoot) { root ->
        val args = switchArgs(target)
        when {
            args == null -> UNAVAILABLE

            !supportsSwitchAndRestore(root) -> VcsWriteResult.Blocked(VcsWriteBlock.GIT_TOO_OLD)

            !hasValidNames(root, target) -> VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)

            else -> {
                val outcome = runner.write(root, listOf("switch", "--progress") + args, SWITCH_IDLE_TIMEOUT_MILLIS, idle = true)
                resultOf(outcome, terminalCommand(listOf("git", "switch") + args), SWITCH_IDLE_TIMEOUT_MILLIS, idle = true)
            }
        }
    }

    /**
     * `git branch -D <name>`: deletes the branch even when its commits are on no other branch. Git still refuses while
     * it is checked out here or in another worktree, and says so. A missing branch is git's to report too.
     */
    suspend fun deleteBranch(repoRoot: Path, name: String): VcsWriteResult = onWriteThread("delete branch", repoRoot) { root ->
        if (!isBranchName(root, name)) {
            VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
        } else {
            val args = listOf("branch", "-D", name)
            log.debug("[git-write] delete branch in {}: {}", root, name)
            val outcome = runner.write(root, args, DELETE_BRANCH_TIMEOUT_MILLIS, idle = false)
            resultOf(outcome, terminalCommand(listOf("git") + args), DELETE_BRANCH_TIMEOUT_MILLIS, idle = false)
        }
    }

    /**
     * `git branch -m <oldName> <newName>`: renames a local branch, the checked-out one too, and moves its reflog and
     * its `branch.<name>.*` settings along, so an upstream stays set. `-m`, not `-M`: git refuses, changing nothing,
     * when [newName] is a branch already, and says so. A missing [oldName] is git's to report as well.
     */
    suspend fun renameBranch(repoRoot: Path, oldName: String, newName: String): VcsWriteResult = onWriteThread("rename branch", repoRoot) { root ->
        if (!isBranchName(root, oldName) || !isBranchName(root, newName)) {
            VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
        } else {
            val args = listOf("branch", "-m", oldName, newName)
            log.debug("[git-write] rename branch in {}: {} to {}", root, oldName, newName)
            val outcome = runner.write(root, args, DELETE_BRANCH_TIMEOUT_MILLIS, idle = false)
            resultOf(outcome, terminalCommand(listOf("git") + args), DELETE_BRANCH_TIMEOUT_MILLIS, idle = false)
        }
    }

    /**
     * `git push --delete --force-with-lease=<name>:<id> <remote> <name>` for the remote-tracking branch [ref]. The
     * lease refuses when the remote branch moved since the last fetch. `<name>` is short on purpose: for a branch that
     * is already gone, git then says "remote ref does not exist", where `refs/heads/<name>` gives "stale info". Like a
     * push, it may wait for a silent `pre-push` hook, and SSH runs in batch mode.
     */
    suspend fun deleteRemoteBranch(repoRoot: Path, ref: VcsRef, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = onWriteThread("delete remote branch", repoRoot) { root ->
        if (!ref.oid.isObjectId()) {
            log.warn("[git-write] delete remote branch in {}: {} is not an object id", root, ref.oid)
            UNAVAILABLE
        } else {
            when (val target = remoteBranchOf(root, ref.fullName)) {
                null -> VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)

                else -> {
                    val (remote, name) = target
                    val args = listOf("push", "--delete", "--force-with-lease=$name:${ref.oid}", remote, name)
                    log.debug("[git-write] delete remote branch in {}: {} on {}", root, name, remote)
                    val outcome = runner.write(root, args, PUSH_IDLE_TIMEOUT_MILLIS, idle = true, env = remoteEnvironment(root), onOutput = onOutput)
                    resultOf(outcome, terminalCommand(listOf("git") + args), PUSH_IDLE_TIMEOUT_MILLIS, idle = true)
                }
            }
        }
    }

    /**
     * `git push <remote> refs/tags/<name>`, never forced: git refuses when [remote] has the tag at another commit. Like a
     * push, it may wait for a silent `pre-push` hook, and SSH runs in batch mode.
     */
    suspend fun pushTag(repoRoot: Path, remote: String, name: String, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = onWriteThread("push tag", repoRoot) { root ->
        if (!isTagName(root, name) || !isRemote(root, remote)) {
            log.warn("[git-write] push tag in {}: {} on {} is not a valid tag and remote", root, name, remote)
            VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
        } else {
            val args = listOf("push", remote, "$TAGS_PREFIX$name")
            log.debug("[git-write] push tag in {}: {} to {}", root, name, remote)
            val outcome = runner.write(root, listOf("push", "--progress", remote, "$TAGS_PREFIX$name"), PUSH_IDLE_TIMEOUT_MILLIS, idle = true, env = remoteEnvironment(root), onOutput = onOutput)
            resultOf(outcome, terminalCommand(listOf("git") + args), PUSH_IDLE_TIMEOUT_MILLIS, idle = true)
        }
    }

    /**
     * `git tag <name> <oid>`, or `git tag -a <name> -m <message> <oid>` when [message] is not blank, so git never opens
     * an editor. [oid] must be a full object id (`UNAVAILABLE` otherwise) and [name] a tag name git accepts
     * (`INVALID_NAME`). A name that is taken is git's to refuse.
     */
    suspend fun createTag(repoRoot: Path, name: String, oid: String, message: String? = null): VcsWriteResult = onWriteThread("create tag", repoRoot) { root ->
        when {
            !oid.isObjectId() -> {
                log.warn("[git-write] create tag in {}: {} is not an object id", root, oid)
                UNAVAILABLE
            }

            !isTagName(root, name) -> {
                log.warn("[git-write] create tag in {}: {} is not a valid tag name", root, name)
                VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
            }

            else -> {
                val note = message?.run { trim().takeIf { it.isNotEmpty() } }
                val args = buildList {
                    addAll(listOf("tag"))
                    addAll(note?.let { listOf("-a", "-m", it) }.orEmpty())
                    addAll(listOf(name, oid))
                }
                log.debug("[git-write] create tag in {}: {} at {}, annotated: {}", root, name, oid, note != null)
                val outcome = runner.write(root, args, DELETE_BRANCH_TIMEOUT_MILLIS, idle = false)
                resultOf(outcome, terminalCommand(listOf("git") + args), DELETE_BRANCH_TIMEOUT_MILLIS, idle = false)
            }
        }
    }

    /** `git tag -d <name>`; a missing tag is git's to report. */
    suspend fun deleteTag(repoRoot: Path, name: String): VcsWriteResult = onWriteThread("delete tag", repoRoot) { root ->
        if (!isTagName(root, name)) {
            log.warn("[git-write] delete tag in {}: {} is not a valid tag name", root, name)
            VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
        } else {
            val args = listOf("tag", "-d", name)
            log.debug("[git-write] delete tag in {}: {}", root, name)
            val outcome = runner.write(root, args, DELETE_BRANCH_TIMEOUT_MILLIS, idle = false)
            resultOf(outcome, terminalCommand(listOf("git") + args), DELETE_BRANCH_TIMEOUT_MILLIS, idle = false)
        }
    }

    /** `git push --delete <remote> refs/tags/<name>`; one already gone gets only a warning. Runs like [pushTag]. */
    suspend fun deleteRemoteTag(repoRoot: Path, remote: String, name: String, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = onWriteThread("delete remote tag", repoRoot) { root ->
        if (!isTagName(root, name) || !isRemote(root, remote)) {
            log.warn("[git-write] delete remote tag in {}: {} on {} is not a valid tag and remote", root, name, remote)
            VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
        } else {
            val args = listOf("push", "--delete", remote, "$TAGS_PREFIX$name")
            log.debug("[git-write] delete remote tag in {}: {} on {}", root, name, remote)
            val outcome = runner.write(root, args, PUSH_IDLE_TIMEOUT_MILLIS, idle = true, env = remoteEnvironment(root), onOutput = onOutput)
            resultOf(outcome, terminalCommand(listOf("git") + args), PUSH_IDLE_TIMEOUT_MILLIS, idle = true)
        }
    }

    /** Whether [name] is a tag name git accepts, and can't be read as an option. */
    private fun isTagName(root: Path, name: String): Boolean = name.isNotEmpty() && !name.startsWith('-') && check(root, listOf("check-ref-format", "$TAGS_PREFIX$name")) != null

    /** Whether [remote] is a configured remote. */
    private fun isRemote(root: Path, remote: String): Boolean = !remote.startsWith('-') && check(root, REMOTE_LIST_ARGS)?.lines().orEmpty().any { it.trim() == remote }

    /**
     * The remote and the branch name on it of the remote-tracking branch [fullName], as git's default fetch refspec
     * names them: the configured remote whose `refs/remotes/<remote>/` holds it (a remote's name may have a `/`), and
     * the rest, which must be a branch name. Null when no remote holds it, or, after a hand-edited config, two do: git
     * refuses to add a remote whose name starts with another's.
     */
    private fun remoteBranchOf(root: Path, fullName: String): Pair<String, String>? {
        val isRemoteRef = fullName.startsWith(REMOTES_PREFIX) && check(root, listOf("check-ref-format", fullName)) != null
        val remote = if (isRemoteRef) {
            check(root, REMOTE_LIST_ARGS)?.lines().orEmpty()
                .map(String::trim)
                .singleOrNull { it.isNotEmpty() && !it.startsWith('-') && fullName.startsWith("$REMOTES_PREFIX$it/") }
        } else {
            null
        }
        val name = remote?.let { fullName.removePrefix("$REMOTES_PREFIX$it/").takeIf { rest -> isBranchName(root, rest) } }
        if (remote == null || name == null) {
            log.warn("[git-write] delete remote branch in {}: no configured remote holds {}", root, fullName)
            return null
        }
        return remote to name
    }

    /**
     * Runs a stash [command]. When there is nothing to stash, git exits 0 and says so only in the user's language, so
     * the newest stash is compared before and after instead. Apply, pop and drop first check that `stash@{n}` is still
     * the listed stash.
     */
    suspend fun stash(repoRoot: Path, command: VcsStashCommand): VcsWriteResult = onWriteThread("stash", repoRoot) { root ->
        when (command) {
            is VcsStashCommand.Push -> pushStash(root, command)
            is VcsStashCommand.Apply -> useStash(root, "apply", command.stash)
            is VcsStashCommand.Pop -> useStash(root, "pop", command.stash)
            is VcsStashCommand.Drop -> useStash(root, "drop", command.stash)
        }
    }

    private fun pushStash(root: Path, push: VcsStashCommand.Push): VcsWriteResult {
        val args = listOfNotNull("push", "--include-untracked".takeIf { push.shouldIncludeUntracked }) + push.message?.let { listOf("-m", it) }.orEmpty()
        val before = newestStash(root)
        val outcome = runner.write(root, listOf("stash") + args, STASH_TIMEOUT_MILLIS, idle = false)
        val result = resultOf(outcome, terminalCommand(listOf("git", "stash") + args), STASH_TIMEOUT_MILLIS, idle = false)
        val isNothingSaved = result is VcsWriteResult.Done && before != null && newestStash(root) == before
        return if (isNothingSaved) VcsWriteResult.Blocked(VcsWriteBlock.NOTHING_TO_STASH) else result
    }

    /**
     * `git stash <subcommand> stash@{n}` for [stash], once `stash@{n}` still names its commit: a stash saved or dropped
     * since the list was read moves the others. Apply and pop report a conflict on stdout, after `git status`, whose
     * hints are turned off.
     */
    private fun useStash(root: Path, subcommand: String, stash: VcsStash): VcsWriteResult {
        val name = "stash@{${stash.index}}"
        return when {
            stash.index < 0 || !stash.oid.isObjectId() -> {
                log.warn("[git-write] stash {}: {} has no valid object id", subcommand, name)
                UNAVAILABLE
            }

            check(root, listOf("rev-parse", "-q", "--verify", name))?.trim() != stash.oid -> VcsWriteResult.Blocked(VcsWriteBlock.STASH_MOVED)

            else -> {
                val args = listOf(subcommand, name)
                val outcome = runner.write(root, NO_STATUS_HINTS + "stash" + args, STASH_TIMEOUT_MILLIS, idle = false)
                resultOf(outcome, terminalCommand(listOf("git", "stash") + args), STASH_TIMEOUT_MILLIS, idle = false)
            }
        }
    }

    /**
     * `git commit --only` for [paths], after `git add` for [addFirst]. The message goes on stdin, so git opens no
     * editor and keeps it as written; the hooks run, which is why the limit is [COMMIT_TIMEOUT_MILLIS] in total. When
     * the paths do not fit one command line, git reads them from a file instead (`--pathspec-from-file`, git 2.25),
     * and there is no command to run again in a terminal. [onOutput] gets the lines of `git add` and `git commit`, the
     * hooks' output included, as they arrive.
     */
    suspend fun commit(
        repoRoot: Path,
        message: String,
        paths: List<String>,
        addFirst: List<String>,
        onOutput: (VcsOutputLine) -> Unit = {},
    ): VcsWriteResult = onWriteThread("commit", repoRoot) { root ->
        if (paths.isEmpty()) {
            log.warn("[git-write] commit: no paths to commit")
            UNAVAILABLE
        } else {
            addPaths(root, addFirst, onOutput) ?: commitPaths(root, message, paths, onOutput)
        }
    }

    /** `git add` for [paths], a command line at a time: the first failure, or null when every path was added. */
    private fun addPaths(root: Path, paths: List<String>, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult? {
        for (chunk in runner.chunk(paths).filter(List<String>::isNotEmpty)) {
            val outcome = runner.write(root, LITERAL_PATHSPECS + "add" + "--" + chunk, COMMIT_TIMEOUT_MILLIS, idle = false, onOutput = onOutput)
            if (outcome is GitWriteOutcome.Failed) {
                return resultOf(outcome, terminalCommand(listOf("git") + LITERAL_PATHSPECS + "add" + "--" + paths), COMMIT_TIMEOUT_MILLIS, idle = false)
            }
        }
        return null
    }

    private fun commitPaths(root: Path, message: String, paths: List<String>, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        val stdin = message.toByteArray(Charsets.UTF_8)
        if (runner.chunk(paths).size == 1) {
            val outcome = runner.write(root, COMMIT_ARGS + "--" + paths, COMMIT_TIMEOUT_MILLIS, idle = false, stdin = stdin, onOutput = onOutput)
            return resultOf(outcome, commitCommand(message, paths), COMMIT_TIMEOUT_MILLIS, idle = false)
        }
        val pathFile = try {
            Files.createTempFile("askimo-commit-", ".paths").also { Files.write(it, paths.joinToString("\u0000").toByteArray(Charsets.UTF_8)) }
        } catch (e: IOException) {
            log.warn("[git-write] commit: could not write the list of {} paths", paths.size, e)
            return VcsWriteResult.Failed("Could not write the list of files to commit: ${e.message ?: e.javaClass.simpleName}", null)
        }
        return try {
            val outcome = runner.write(
                root,
                COMMIT_ARGS + "--pathspec-from-file=$pathFile" + "--pathspec-file-nul",
                COMMIT_TIMEOUT_MILLIS,
                idle = false,
                stdin = stdin,
                onOutput = onOutput,
            )
            resultOf(outcome, null, COMMIT_TIMEOUT_MILLIS, idle = false)
        } finally {
            val _ = runCatching { Files.deleteIfExists(pathFile) }
        }
    }

    /** The newest stash's id, "" when there is no stash, or null when git could not tell. */
    private fun newestStash(root: Path): String? = when (val outcome = runner.output(root, NEWEST_STASH_ARGS, CHECK_TIMEOUT_MILLIS, failureExpected = true)) {
        is GitOutcome.Success -> outcome.output.trim()
        is GitOutcome.Failure -> if (outcome.failure.isExit(1)) "" else null
    }

    /** The arguments after `git switch`; null, with a warning, when a new branch's start or a commit is not an object id. */
    private fun switchArgs(target: VcsSwitchTarget): List<String>? = when (target) {
        is VcsSwitchTarget.Local -> listOf("--no-guess", target.name)

        is VcsSwitchTarget.Remote -> listOf("--track", target.fullName)

        is VcsSwitchTarget.New -> if (target.startOid.isObjectId()) {
            listOf("-c", target.name, target.startOid)
        } else {
            log.warn("[git-write] switch: start point {} is not an object id", target.startOid)
            null
        }

        is VcsSwitchTarget.Detached -> if (target.oid.isObjectId()) {
            listOf("--detach", target.oid)
        } else {
            log.warn("[git-write] switch: commit {} is not an object id", target.oid)
            null
        }
    }

    private fun hasValidNames(root: Path, target: VcsSwitchTarget): Boolean = when (target) {
        is VcsSwitchTarget.Local -> isBranchName(root, target.name)
        is VcsSwitchTarget.New -> isBranchName(root, target.name)
        is VcsSwitchTarget.Detached -> true
        is VcsSwitchTarget.Remote -> target.fullName.startsWith(REMOTES_PREFIX) && check(root, listOf("check-ref-format", target.fullName)) != null
    }

    /**
     * Whether `git check-ref-format --branch` accepts [name] and gives it back unchanged: it also accepts `@{-1}`, which
     * names the previous branch instead of being a name.
     */
    private fun isBranchName(root: Path, name: String): Boolean = check(root, listOf("check-ref-format", "--branch", name))?.trimEnd('\r', '\n') == name

    /** Whether [name] is a branch name and `refs/heads/<name>` exists. */
    private fun isLocalBranch(root: Path, name: String): Boolean = isBranchName(root, name) && check(root, listOf("rev-parse", "-q", "--verify", "$LOCAL_PREFIX$name")) != null

    /** What `git version` prints, read once; null while it cannot be read. */
    private fun gitVersion(root: Path): String? = versionOutput ?: check(root, VERSION_ARGS)?.also { versionOutput = it }

    /** Whether git is 2.23 or newer, which added `switch` and `restore`. When the version cannot be read, git is let try. */
    private fun supportsSwitchAndRestore(root: Path): Boolean = gitVersion(root)?.let(::hasSwitch) != false

    /** Whether git is 2.30 or newer. When the version cannot be read, the option is left out: an older git would refuse it. */
    private fun supportsForceIfIncludes(root: Path): Boolean = gitVersion(root)?.let { isAtLeast(it, FORCE_IF_INCLUDES_MAJOR, FORCE_IF_INCLUDES_MINOR) } == true

    /** The output of a quick read-only git command, or null when it failed. */
    private fun check(root: Path, args: List<String>): String? = (runner.output(root, args, CHECK_TIMEOUT_MILLIS, failureExpected = true) as? GitOutcome.Success)?.output

    /**
     * `GIT_SSH_COMMAND=ssh -o BatchMode=yes`, so SSH fails at once instead of waiting for a passphrase nobody can type.
     * Empty when the user chose their own SSH command: `GIT_SSH_COMMAND` or `GIT_SSH` in the environment (the first
     * would override the second), or `core.sshCommand` in git's config. For the commands that reach a remote.
     */
    fun remoteEnvironment(repoRoot: Path): Map<String, String> = remoteEnvironment(runner, repoRoot, environment)

    /** Runs [block] on the write thread, or returns [UNAVAILABLE] when the provider closed or git is missing. */
    private suspend fun onWriteThread(action: String, repoRoot: Path, block: (Path) -> VcsWriteResult): VcsWriteResult {
        if (isClosed()) return UNAVAILABLE
        val root = repoRoot.toAbsolutePath().normalize()
        val result = try {
            runInterruptible(dispatcher) {
                if (isClosed() || runner.gitExecutable == null) UNAVAILABLE else block(root)
            }
        } catch (e: RejectedExecutionException) {
            log.debug("[git-write] {} rejected; provider closed", action, e)
            UNAVAILABLE
        }
        log.debug("[git-write] {} in {}: {}", action, root, result.javaClass.simpleName)
        return result
    }

    companion object {
        private val UNAVAILABLE = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

        /** `--progress`: without a terminal git prints nothing while it downloads, and the idle timeout would stop it. */
        private val FETCH_ARGS = listOf("fetch", "--progress", "--prune", "--no-recurse-submodules")
        private const val FETCH_TERMINAL_COMMAND = "git fetch --prune --no-recurse-submodules"
        private const val FETCH_IDLE_TIMEOUT_MILLIS = 120_000L

        /** A `pre-push` hook may run a whole test suite and print nothing until it ends. */
        private const val PUSH_IDLE_TIMEOUT_MILLIS = 600_000L
        private val CURRENT_BRANCH_ARGS = listOf("symbolic-ref", "-q", "--short", "HEAD")
        private val SET_UPSTREAM_ARGS = listOf("--set-upstream", "origin", "HEAD")
        private val FORCE_WITH_LEASE_ARGS = listOf("--force-with-lease")
        private const val FORCE_IF_INCLUDES = "--force-if-includes"
        private const val FORCE_IF_INCLUDES_MAJOR = 2
        private const val FORCE_IF_INCLUDES_MINOR = 30
        private const val AUTOSTASH = "--autostash"

        /** Continue keeps each commit's message; `true` also runs in the shell that Git for Windows uses for editors. */
        private val NO_EDITOR = mapOf("GIT_EDITOR" to "true")
        private const val LOCAL_PREFIX = "refs/heads/"

        private val PULL_ARGS = listOf("--no-recurse-submodules")
        private const val PULL_IDLE_TIMEOUT_MILLIS = 300_000L

        /**
         * `--no-rebase` and `--rebase` override `pull.rebase`; `--ff` overrides `pull.ff=only` and `merge.ff=false`, and
         * `--no-edit` takes git's merge message without an editor.
         */
        private fun pullModeArgs(mode: VcsPullMode): List<String> = when (mode) {
            VcsPullMode.FAST_FORWARD_ONLY -> listOf("--no-rebase", "--ff-only")
            VcsPullMode.MERGE -> listOf("--no-rebase", "--ff", "--no-edit")
            VcsPullMode.REBASE -> listOf("--rebase")
        }

        private fun resetFlag(mode: VcsResetMode): String = when (mode) {
            VcsResetMode.SOFT -> "--soft"
            VcsResetMode.MIXED -> "--mixed"
            VcsResetMode.HARD -> "--hard"
        }

        private const val SWITCH_IDLE_TIMEOUT_MILLIS = 300_000L
        private const val STASH_TIMEOUT_MILLIS = 300_000L

        /** The hooks run inside the commit, and some run a whole test suite. */
        private const val COMMIT_TIMEOUT_MILLIS = 600_000L
        private val LITERAL_PATHSPECS = listOf("--literal-pathspecs")

        /** `--source HEAD` in two words, which the terminal's shells take unquoted. */
        private val RESTORE_ARGS = listOf("restore", "--source", "HEAD", "--staged", "--worktree")

        /** Filters such as Git LFS may run while git writes the files back. */
        private const val RESTORE_TIMEOUT_MILLIS = 300_000L
        private const val GIT_DIR = ".git"
        private const val REMOTES_PREFIX = "refs/remotes/"
        private const val TAGS_PREFIX = "refs/tags/"
        private val REMOTE_LIST_ARGS = listOf("remote")

        /** `git branch -d` changes one ref; only a `reference-transaction` hook could make it slow. */
        private const val DELETE_BRANCH_TIMEOUT_MILLIS = 60_000L
        private val NEWEST_STASH_ARGS = listOf("rev-parse", "-q", "--verify", "refs/stash")
        private val NO_STATUS_HINTS = listOf("-c", "advice.statusHints=false")

        /** With nothing to commit, git prints the status on stdout, without its hints. */
        private val COMMIT_ARGS = buildList {
            addAll(LITERAL_PATHSPECS)
            addAll(NO_STATUS_HINTS)
            addAll(listOf("commit", "--only", "-F", "-"))
        }
        private val VERSION_ARGS = listOf("version")
        private val GIT_VERSION = Regex("""(\d+)\.(\d+)""")
        private const val SWITCH_MAJOR = 2
        private const val SWITCH_MINOR = 23

        private val SSH_VARIABLES = listOf("GIT_SSH_COMMAND", "GIT_SSH")
        private val SSH_COMMAND_CONFIG = listOf("config", "--get", "core.sshCommand")
        private val BATCH_SSH = mapOf("GIT_SSH_COMMAND" to "ssh -o BatchMode=yes")

        /** For the quick read-only commands around a write: config, name checks, version, stash ids. */
        private const val CHECK_TIMEOUT_MILLIS = 10_000L

        /** Words that every shell the terminal may run reads back unchanged. */
        private val PLAIN_WORD = Regex("""[\p{L}-][\p{L}\p{M}\p{N}._/-]*""")

        /**
         * Characters that no quoting makes safe in every one of those shells: quotes (PowerShell also ends a quote at
         * `‘ ’ ‚ ‛`, and Windows PowerShell passes `"` on unescaped), `\` (fish), `& | < > ^ %` (`cmd.exe` has no
         * single quotes), `!` (csh expands it inside quotes), and control characters, which could end the line.
         */
        private val UNSAFE_CHARACTER = Regex("""['"\u2018-\u201B\\&|<>^%!\p{C}\p{Zl}\p{Zp}]""")

        private val UNAVAILABLE_KINDS = setOf(GitFailure.Kind.CANCELLED, GitFailure.Kind.GIT_NOT_FOUND)

        private const val MAX_MESSAGE_LINES = 20
        private const val MAX_MESSAGE_CHARS = 4_000

        /**
         * Lines git prints while it works: `Receiving objects:  45% (9/20), 1.2 MiB | 1.1 MiB/s`, `remote: Enumerating
         * objects: 5, done.` and `remote: Total 3 (delta 0), reused 0 (delta 0), pack-reused 0`.
         */
        private val PROGRESS_LINES = listOf(
            Regex("""^(remote: )?[A-Z][^:]*: +\d+% \(\d+/\d+\)"""),
            Regex("""^(remote: )?[A-Z][^:]*: \d+(, done\.)?$"""),
            Regex("""^remote: Total \d+ \(delta \d+\)"""),
        )

        /**
         * [GitRepoWriter.remoteEnvironment] for a command that runs in [dir], which need not be a repository: a clone
         * runs in the folder that will hold the new one.
         */
        fun remoteEnvironment(runner: GitCommandRunner, dir: Path, environment: (String) -> String? = System::getenv): Map<String, String> {
            if (SSH_VARIABLES.any { environment(it) != null }) return emptyMap()
            val configured = runner.output(dir, SSH_COMMAND_CONFIG, CHECK_TIMEOUT_MILLIS, failureExpected = true)
            return if (configured is GitOutcome.Success && configured.output.isNotBlank()) emptyMap() else BATCH_SSH
        }

        /** [timeoutMillis] is how long git may stay silent when [idle], else how long it may run. */
        fun resultOf(outcome: GitWriteOutcome, terminalCommand: String?, timeoutMillis: Long, idle: Boolean): VcsWriteResult = when (outcome) {
            is GitWriteOutcome.Done -> VcsWriteResult.Done(cleanOutput(outcome.stderr).ifEmpty { null })

            is GitWriteOutcome.Failed -> if (outcome.failure.kind in UNAVAILABLE_KINDS) {
                UNAVAILABLE
            } else {
                val reason = stopReason(outcome.failure, timeoutMillis, idle)
                VcsWriteResult.Failed(failureMessage(outcome, reason), terminalCommand, reason)
            }
        }

        /** Why git was stopped or could not run; null when it exited by itself with an error. */
        private fun stopReason(failure: GitFailure, timeoutMillis: Long, idle: Boolean): String? {
            val seconds = TimeUnit.MILLISECONDS.toSeconds(timeoutMillis)
            return when (failure.kind) {
                GitFailure.Kind.EXIT_NONZERO -> null

                GitFailure.Kind.TIMEOUT -> if (idle) "Git sent nothing for $seconds seconds and was stopped." else "Git did not finish within $seconds seconds and was stopped."

                GitFailure.Kind.XCODE_TOOLS, GitFailure.Kind.UNSAFE_REPOSITORY -> failure.kind.hint

                GitFailure.Kind.START_FAILED,
                GitFailure.Kind.CRASHED,
                GitFailure.Kind.GIT_NOT_FOUND,
                GitFailure.Kind.CANCELLED,
                -> listOf(failure.kind.hint, failure.detail).filter(String::isNotBlank).joinToString(" ")
            }
        }

        /**
         * Git's own message, then the [reason] it was stopped. Git's message is its output, then its errors: a stash
         * that conflicts is reported on stdout, most errors on stderr.
         */
        private fun failureMessage(outcome: GitWriteOutcome.Failed, reason: String?): String {
            val output = listOf(outcome.stdout, outcome.stderr).map(String::trimEnd).filter(String::isNotEmpty).joinToString("\n")
            return listOfNotNull(cleanOutput(output).ifEmpty { null }, reason).joinToString("\n").ifEmpty { outcome.failure.detail }
        }

        /**
         * [text] without progress lines, cut to its last [MAX_MESSAGE_LINES] lines and [MAX_MESSAGE_CHARS] characters.
         * A line redrawn with `\r` keeps its last state, and the padding after remote lines is dropped.
         */
        fun cleanOutput(text: String): String {
            val lines = text.split('\n')
                .map { it.trimEnd('\r').substringAfterLast('\r').trimEnd() }
                .filterNot { line -> PROGRESS_LINES.any { it.containsMatchIn(line) } }
                .dropWhile(String::isBlank)
                .dropLastWhile(String::isBlank)
            val all = lines.joinToString("\n")
            val kept = lines.takeLast(MAX_MESSAGE_LINES).joinToString("\n").takeLast(MAX_MESSAGE_CHARS)
            return if (kept.length < all.length) "…\n$kept" else kept
        }

        /** Whether `git version` printed 2.23 or newer, which has `switch`; null when [versionOutput] names no version. */
        fun hasSwitch(versionOutput: String): Boolean? = isAtLeast(versionOutput, SWITCH_MAJOR, SWITCH_MINOR)

        /** Whether `git version` printed [major].[minor] or newer; null when [versionOutput] names no version. */
        fun isAtLeast(versionOutput: String, major: Int, minor: Int): Boolean? {
            val match = GIT_VERSION.find(versionOutput) ?: return null
            val found = match.groupValues[1].toIntOrNull() ?: return null
            val foundMinor = match.groupValues[2].toIntOrNull() ?: return null
            return found > major || (found == major && foundMinor >= minor)
        }

        /**
         * [word] for the terminal's shell: `$SHELL`, Windows PowerShell or `cmd.exe`. Plain when it is letters, digits
         * and `._/-` starting with a letter or `-` (PowerShell reads `1.50` and `1kb` as numbers), else in single
         * quotes; null when it has an [UNSAFE_CHARACTER].
         */
        fun shellWord(word: String): String? = when {
            PLAIN_WORD.matches(word) -> word
            UNSAFE_CHARACTER.containsMatchIn(word) -> null
            else -> "'$word'"
        }

        /**
         * `git commit --only` for [paths], with [message] in `-m` when it is one line that [shellWord] can quote; else
         * without it, so git opens the editor. Null when a path cannot be written safely.
         */
        fun commitCommand(message: String, paths: List<String>): String? {
            val oneLine = message.trim().takeIf { it.isNotEmpty() && shellWord(it) != null }
            return terminalCommand(listOf("git") + LITERAL_PATHSPECS + listOf("commit", "--only") + oneLine?.let { listOf("-m", it) }.orEmpty() + "--" + paths)
        }

        /** [words] as one command line, or null when one of them cannot be written safely. */
        fun terminalCommand(words: List<String>): String? {
            val quoted = words.map(::shellWord)
            return if (null in quoted) null else quoted.joinToString(" ")
        }
    }
}

/**
 * Deletes what it walks, files before their folder. Without `FOLLOW_LINKS` a symbolic link is visited as a file, so the
 * link goes and its target stays.
 */
private object DeletingVisitor : SimpleFileVisitor<Path>() {
    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
        Files.delete(file)
        return FileVisitResult.CONTINUE
    }

    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
        if (exc != null) throw exc
        Files.delete(dir)
        return FileVisitResult.CONTINUE
    }
}
