/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.git

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.reflect.InvocationTargetException
import java.nio.file.Path
import kotlin.io.path.writeText

class GitToolsTest {
    private val tools = GitTools()
    private val preprocess = GitTools::class.java.getDeclaredMethod("preprocessDiff", String::class.java).apply { isAccessible = true }
    private val execute = GitTools::class.java.getDeclaredMethod("execWithStdinOrThrow", List::class.java, String::class.java).apply { isAccessible = true }

    private fun diff(input: String) = preprocess.invoke(tools, input) as String

    @Test
    fun `diff renders new deleted and final modified files`() {
        val input = """
            diff --git a/new.txt b/new.txt
            new file mode 100644
            +new content
            diff --git a/old.txt b/old.txt
            deleted file mode 100644
            -old content
            diff --git a/edit.txt b/edit.txt
            index old..new 100644
            --- a/edit.txt
            +++ b/edit.txt
            @@ -1 +1 @@
            -before
            +after
        """.trimIndent()

        assertEquals(
            """
                new file: new.txt
                deleted file: old.txt
                edit.txt (+1 -1)
                diff --git a/edit.txt b/edit.txt
                index old..new 100644
                --- a/edit.txt
                +++ b/edit.txt
                @@ -1 +1 @@
                -before
                +after
            """.trimIndent(),
            diff(input),
        )
    }

    @Test
    fun `diff truncates only after twenty retained lines`() {
        val header = "diff --git a/a.txt b/a.txt"
        val short = listOf(header) + (1..19).map { "+line$it" }
        val long = listOf(header) + (1..20).map { "+line$it" }

        assertEquals((listOf("a.txt (+19 -0)") + short).joinToString("\n"), diff(short.joinToString("\n")))
        assertEquals(
            (listOf("a.txt (+20 -0)") + long.take(10) + "... (1 lines omitted) ..." + long.takeLast(10)).joinToString("\n"),
            diff(long.joinToString("\n")),
        )
    }

    @Test
    fun `process success returns trimmed merged output and passes stdin`(@TempDir dir: Path) {
        val command = fixtureCommand(dir, "success")
        assertEquals("message with spaces", execute.invoke(tools, command, "message with spaces") as String)
    }

    @Test
    fun `process failure includes all matching hints in order`(@TempDir dir: Path) {
        val command = fixtureCommand(dir, "failure")
        val thrown = assertThrows(InvocationTargetException::class.java) {
            execute.invoke(tools, command, "message")
        }
        val expected = """
            Command failed (7): ${command.joinToString(" ")}
            Output:
            nothing to commit; pre-commit; signing; merge in progress; user.email

            Hint: Nothing to commit (no staged files?). Run `git add -A`.
            Hint: A pre-commit hook failed. Try fixing issues or run with noVerify=true.
            Hint: GPG signing failed. Configure GPG or disable signing with `git config commit.gpgsign false`.
            Hint: Merge/rebase in progress. Resolve conflicts or run `git merge --continue` / `git rebase --continue`.
            Hint: Missing user identity. Run `git config user.name 'Your Name'` and `git config user.email you@example.com`.
        """.trimIndent()
        assertEquals(expected, thrown.cause?.message)
    }

    @Test
    fun `process failure with empty output omits output and hints`(@TempDir dir: Path) {
        val command = fixtureCommand(dir, "empty")
        val thrown = assertThrows(InvocationTargetException::class.java) {
            execute.invoke(tools, command, "")
        }
        assertEquals("Command failed (7): ${command.joinToString(" ")}", thrown.cause?.message)
    }

    private fun fixtureCommand(dir: Path, mode: String): List<String> {
        val source = dir.resolve("GitToolsProcessFixture.java")
        source.writeText(
            """
                public class GitToolsProcessFixture {
                    public static void main(String[] args) throws Exception {
                        byte[] input = System.in.readAllBytes();
                        if (args[0].equals("success")) {
                            System.out.print("  " + new String(input, java.nio.charset.StandardCharsets.UTF_8) + "  \n");
                            return;
                        }
                        if (args[0].equals("failure")) {
                            System.err.println("nothing to commit; pre-commit; signing; merge in progress; user.email");
                        }
                        System.exit(7);
                    }
                }
            """.trimIndent(),
        )
        val executable = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "java.exe" else "java"
        return listOf(Path.of(System.getProperty("java.home"), "bin", executable).toString(), source.toString(), mode)
    }
}
