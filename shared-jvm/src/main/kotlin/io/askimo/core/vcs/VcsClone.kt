/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs

import java.nio.file.Path

/** The result of cloning a repository with `GitCloner`. */
sealed interface VcsCloneResult {
    /** The repository is cloned into [directory]. */
    data class Done(val directory: Path) : VcsCloneResult

    /**
     * Git ran and failed, or was stopped. [message] is the end of git's error output without progress lines, then
     * [stopReason]. [stopReason] says why git was stopped or could not run, such as a timeout; null when git exited by
     * itself with an error. Nothing is left in the target folder.
     */
    data class Failed(val message: String, val stopReason: String? = null) : VcsCloneResult

    /** Git did not run, for [reason]. */
    data class Blocked(val reason: VcsCloneBlock) : VcsCloneResult
}

/** Why a clone did not start. */
enum class VcsCloneBlock {
    /** Git is missing, or it could not start. */
    UNAVAILABLE,

    /** [VcsCloneUrl.isValid] rejects the address. */
    INVALID_URL,

    /** [VcsCloneUrl.isValidFolderName] rejects the folder's name. */
    INVALID_FOLDER_NAME,

    /** The target folder exists already, so nothing is cloned into it. */
    FOLDER_EXISTS,
}

/** The two ways to reach a remote repository that the Clone dialog offers; see [VcsCloneUrl.transportOf]. */
enum class VcsCloneTransport { HTTPS, SSH }

/** What a clone address and the folder it clones into must look like, and how a folder's name follows from the address. */
object VcsCloneUrl {
    /** `https://host/owner/repo.git`, with `http`, `ssh` or `git` as the scheme: a host, then a path. */
    private val SCHEME_URL = Regex("""^(https?|ssh|git)://[^\s/]+/\S+$""")

    /** The host and path of `http(s)://[user[:password]@]host[:port]/path`; the port is the web server's, so it is not kept. */
    private val HTTP_URL = Regex("""^https?://(?:[^@/\s]+@)?([^/:@\s]+)(?::\d+)?/(\S+)$""")

    /** The host and path of `ssh://[user@]host[:port]/path`. */
    private val SSH_URL = Regex("""^ssh://(?:[^@/\s]+@)?([^/:@\s]+)(?::\d+)?/(\S+)$""")

    /** `git@host:owner/repo.git`, the short form of an SSH address: the host and the path. */
    private val SCP_URL = Regex("""^(?!-)[\w.-]+@([\w.-]+):([^\s:]\S*)$""")

    /** The start of an address, which says how it reaches the host before the rest is typed. */
    private val HTTP_START = Regex("""^https?://""")
    private val SSH_START = Regex("""^(ssh://|(?!-)[\w.-]+@[\w.-]+:)""")

    private val FORBIDDEN_NAME_CHARACTERS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
    private const val MAX_NAME_LENGTH = 255

    /**
     * Whether [url] is a remote address that git clones from over HTTPS, HTTP, SSH or the git protocol. Local paths,
     * `file://` and git's `ext::` transport are not: a clone is meant to bring in a remote repository, and an address
     * that starts with `-` could be read as an option.
     */
    fun isValid(url: String): Boolean = SCHEME_URL.matches(url) || SCP_URL.matches(url)

    /**
     * How [url] reaches the host, judged from its start so that it holds while the address is typed: HTTPS for `http://`
     * and `https://`, SSH for `ssh://` and `user@host:`. Null for the git protocol and for what is not yet an address.
     */
    fun transportOf(url: String): VcsCloneTransport? {
        val address = url.trim()
        return when {
            HTTP_START.containsMatchIn(address) -> VcsCloneTransport.HTTPS
            SSH_START.containsMatchIn(address) -> VcsCloneTransport.SSH
            else -> null
        }
    }

    /**
     * [url] reached over [transport]: `https://host/owner/repo.git` becomes `git@host:owner/repo.git` and back, which is
     * how GitHub, GitLab, Bitbucket and most servers lay out both. The user, the password and the port are dropped, so a
     * server with another SSH layout needs its address edited. Null when [url] is neither an HTTP nor an SSH address,
     * such as `git://`; [url] trimmed, otherwise unchanged, when it uses [transport] already.
     */
    fun convert(url: String, transport: VcsCloneTransport): String? {
        val address = url.trim()
        if (transportOf(address) == transport) return address
        return when (transport) {
            VcsCloneTransport.SSH -> HTTP_URL.matchEntire(address)?.let { "git@${it.groupValues[1]}:${it.groupValues[2]}" }

            VcsCloneTransport.HTTPS -> (SSH_URL.matchEntire(address) ?: SCP_URL.matchEntire(address))
                ?.let { "https://${it.groupValues[1]}/${it.groupValues[2].trimStart('/')}" }
        }
    }

    /** The name of the folder that `git clone` would create for [url]: its last path segment without `.git`. */
    fun folderNameFor(url: String): String = url.trim()
        .trimEnd('/')
        .substringAfterLast('/')
        .substringAfterLast(':')
        .removeSuffix(".git")

    /** Whether [name] is one folder name that every platform accepts: no separators, no `:*?"<>|`, no control characters. */
    fun isValidFolderName(name: String): Boolean = name.isNotBlank() &&
        name == name.trim() &&
        !name.endsWith('.') &&
        name.length <= MAX_NAME_LENGTH &&
        name.none { it in FORBIDDEN_NAME_CHARACTERS || it.isISOControl() }
}
