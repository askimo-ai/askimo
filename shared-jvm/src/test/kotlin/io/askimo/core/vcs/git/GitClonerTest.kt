/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.askimo.core.vcs.VcsCloneBlock
import io.askimo.core.vcs.VcsCloneResult
import io.askimo.core.vcs.VcsCloneTransport
import io.askimo.core.vcs.VcsCloneUrl
import io.askimo.core.vcs.VcsOutputLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isExecutable
import kotlin.io.path.isRegularFile
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitClonerTest {
    @TempDir
    lateinit var tempDir: Path

    private lateinit var root: Path
    private lateinit var remote: Path

    @BeforeEach
    fun setUp() {
        assumeTrue(GitCommandRunner(5_000).gitExecutable != null, "git not installed")
        root = tempDir.toRealPath()
        val seed = root.resolve("seed").createDirectories()
        git(seed, "init", "-q", "-b", "main")
        seed.resolve(".gitattributes").writeText("a.txt text eol=lf\n")
        seed.resolve("a.txt").writeText("one\n")
        git(seed, "add", "-A")
        git(seed, "-c", "user.name=T", "-c", "user.email=t@example.com", "commit", "-q", "-m", "initial")
        git(root, "clone", "-q", "--bare", "seed", "remote.git")
        remote = root.resolve("remote.git")
    }

    @Test
    fun `clones into a new folder and reports git's output while it runs`() = runBlocking {
        val lines = CopyOnWriteArrayList<VcsOutputLine>()

        val result = localCloner().clone(remote.toUri().toString(), root.resolve("projects"), "work") { lines += it }

        val done = assertIs<VcsCloneResult.Done>(result)
        assertEquals(root.resolve("projects").resolve("work"), done.directory)
        assertEquals("one\n", done.directory.resolve("a.txt").readText())
        assertTrue(lines.any { it.text.startsWith("Cloning into") }, lines.toString())
    }

    @Test
    fun `leaves an existing folder alone`() = runBlocking {
        val existing = root.resolve("projects").resolve("work").createDirectories()
        existing.resolve("mine.txt").writeText("keep\n")

        val result = localCloner().clone(remote.toUri().toString(), root.resolve("projects"), "work")

        assertEquals(VcsCloneResult.Blocked(VcsCloneBlock.FOLDER_EXISTS), result)
        assertEquals("keep\n", existing.resolve("mine.txt").readText())
    }

    @Test
    fun `a clone that fails leaves no folder, and its message has no credentials`() = runBlocking {
        val missing = root.resolve("nowhere.git").toUri().toString()

        val result = localCloner().clone(missing, root.resolve("projects"), "work")

        val failed = assertIs<VcsCloneResult.Failed>(result)
        assertTrue(failed.message.isNotBlank())
        assertFalse(root.resolve("projects").resolve("work").exists())
    }

    @Test
    fun `refuses addresses that are not remote repositories, and names that are not one folder`() = runBlocking {
        val cloner = GitCloner()
        val parent = root.resolve("projects")

        listOf("-oProxyCommand=touch pwned", "/local/path/repo", "file:///tmp/repo", "ext::sh -c touch% pwned", "https://host/").forEach { url ->
            assertEquals(VcsCloneResult.Blocked(VcsCloneBlock.INVALID_URL), cloner.clone(url, parent, "work"), url)
        }
        listOf("", " ", "a/b", "..", "a:b", "work.").forEach { name ->
            assertEquals(VcsCloneResult.Blocked(VcsCloneBlock.INVALID_FOLDER_NAME), cloner.clone("https://host/o/r.git", parent, name), name)
        }
        assertFalse(parent.exists())
    }

    @Test
    fun `accepts the usual remote addresses and names the folder after the repository`() {
        mapOf(
            "https://github.com/user/repo.git" to "repo",
            "https://github.com/user/repo/" to "repo",
            "http://host:8080/group/sub/repo" to "repo",
            "ssh://git@host:22/owner/repo.git" to "repo",
            "git://host/owner/repo.git" to "repo",
            "git@github.com:user/repo.git" to "repo",
        ).forEach { (url, name) ->
            assertTrue(VcsCloneUrl.isValid(url), url)
            assertEquals(name, VcsCloneUrl.folderNameFor(url), url)
        }
    }

    @Test
    fun `hides the user and password of an address`() {
        assertEquals("clone https://***@github.com/user/repo.git x", "clone https://user:token@github.com/user/repo.git x".redactCredentials())
        assertEquals("clone git@github.com:user/repo.git", "clone git@github.com:user/repo.git".redactCredentials())
    }

    @Test
    fun `tells how an address reaches the host while it is typed`() {
        mapOf(
            "https://" to VcsCloneTransport.HTTPS,
            " http://host/o/r " to VcsCloneTransport.HTTPS,
            "ssh://" to VcsCloneTransport.SSH,
            "git@github.com:" to VcsCloneTransport.SSH,
            "git@github.com:owner/repo.git" to VcsCloneTransport.SSH,
            "git@github.com" to null,
            "git://host/o/r.git" to null,
            "github.com/owner/repo" to null,
            "-oProxyCommand=x@y:z" to null,
            "" to null,
        ).forEach { (url, transport) -> assertEquals(transport, VcsCloneUrl.transportOf(url), url) }
    }

    @Test
    fun `switches an address between https and ssh`() {
        mapOf(
            "https://github.com/owner/repo.git" to "git@github.com:owner/repo.git",
            "http://host:8080/group/sub/repo" to "git@host:group/sub/repo",
            "https://user:token@gitlab.com/g/p.git" to "git@gitlab.com:g/p.git",
        ).forEach { (https, ssh) -> assertEquals(ssh, VcsCloneUrl.convert(https, VcsCloneTransport.SSH), https) }
        mapOf(
            "git@github.com:owner/repo.git" to "https://github.com/owner/repo.git",
            "ssh://git@host:2222/owner/repo.git" to "https://host/owner/repo.git",
            "git@localhost:/srv/repo.git" to "https://localhost/srv/repo.git",
        ).forEach { (ssh, https) -> assertEquals(https, VcsCloneUrl.convert(ssh, VcsCloneTransport.HTTPS), ssh) }

        assertEquals("https://github.com/o/r.git", VcsCloneUrl.convert(" https://github.com/o/r.git ", VcsCloneTransport.HTTPS))
        assertEquals("git@github.com:o/r.git", VcsCloneUrl.convert("git@github.com:o/r.git", VcsCloneTransport.SSH))
        listOf("", "git://host/o/r.git", "not an address").forEach { url ->
            assertNull(VcsCloneUrl.convert(url, VcsCloneTransport.SSH), url)
            assertNull(VcsCloneUrl.convert(url, VcsCloneTransport.HTTPS), url)
        }
        assertNull(VcsCloneUrl.convert("https://host", VcsCloneTransport.SSH), "no path to convert yet")
    }

    @Test
    fun `clones over http`() = runBlocking {
        git(root, "--git-dir=remote.git", "update-server-info")
        val server = httpServer { exchange ->
            val file = root.resolve(exchange.requestURI.path.removePrefix("/")).normalize()
            if (file.startsWith(root) && file.isRegularFile()) {
                val bytes = file.readBytes()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else {
                exchange.sendResponseHeaders(404, -1)
            }
            exchange.close()
        }

        try {
            val result = GitCloner().clone("http://127.0.0.1:${server.address.port}/remote.git", root.resolve("projects"), "web")

            val done = assertIs<VcsCloneResult.Done>(result)
            assertEquals("one\n", done.directory.resolve("a.txt").readText())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `a repository that asks for a login fails at once, with a hint instead of a prompt`() = runBlocking {
        val server = httpServer { exchange ->
            exchange.responseHeaders.add("WWW-Authenticate", "Basic realm=\"git\"")
            exchange.sendResponseHeaders(401, -1)
            exchange.close()
        }

        try {
            val result = GitCloner().clone("http://127.0.0.1:${server.address.port}/private.git", root.resolve("projects"), "private")

            val failed = assertIs<VcsCloneResult.Failed>(result)
            assertTrue("credential helper" in failed.message, failed.message)
            assertFalse(root.resolve("projects").resolve("private").exists())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `clones over ssh, as ssh url and as user at host and path`() = runBlocking {
        val ssh = fakeSsh("""eval "exec git upload-pack ${'$'}{last#git-upload-pack }"""")
        val cloner = GitCloner(GitCommandRunner(5_000), Dispatchers.IO, extraEnvironment = mapOf("GIT_SSH_COMMAND" to "'$ssh'"))

        listOf("ssh://git@localhost$remote" to "ssh-url", "git@localhost:$remote" to "scp-like").forEach { (url, name) ->
            val result = cloner.clone(url, root.resolve("projects"), name)

            val done = assertIs<VcsCloneResult.Done>(result, url)
            assertEquals("one\n", done.directory.resolve("a.txt").readText(), url)
        }
    }

    @Test
    fun `an ssh host that is not trusted yet fails at once, with a hint instead of a prompt`() = runBlocking {
        val ssh = fakeSsh("""echo "Host key verification failed." >&2; exit 255""")
        val cloner = GitCloner(GitCommandRunner(5_000), Dispatchers.IO, extraEnvironment = mapOf("GIT_SSH_COMMAND" to "'$ssh'"))

        val result = cloner.clone("git@github.com:owner/repo.git", root.resolve("projects"), "repo")

        val failed = assertIs<VcsCloneResult.Failed>(result)
        assertTrue("Host key verification failed" in failed.message, failed.message)
        assertTrue("clone over https" in failed.message, failed.message)
        assertFalse(root.resolve("projects").resolve("repo").exists())
    }

    private fun httpServer(handler: (HttpExchange) -> Unit): HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange -> handler(exchange) }
        start()
    }

    /**
     * An `ssh` for `GIT_SSH_COMMAND`. Git runs it as `ssh [options] host "git-upload-pack '<path>'"`; [onRemoteCommand]
     * is the script's body once the remote command is in `$last`.
     */
    private fun fakeSsh(onRemoteCommand: String): Path {
        assumeTrue(Path.of("/bin/sh").isExecutable(), "needs /bin/sh")
        val script = root.resolve("bin").createDirectories().resolve("ssh")
        script.writeText("#!/bin/sh\nfor last; do :; done\n$onRemoteCommand\n")
        script.toFile().setExecutable(true)
        return script
    }

    private fun localCloner() = GitCloner(GitCommandRunner(5_000), Dispatchers.IO, isValidUrl = { true }, protocols = "file")

    private fun git(dir: Path, vararg args: String) {
        val process = ProcessBuilder(listOf("git") + args).directory(dir.toFile()).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "git ${args.joinToString(" ")} failed: $output" }
    }
}
