/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadOnlyShellCommandsTest {

    @Test
    fun `commands that only read are recognized`() {
        listOf(
            "cat README.md",
            "head -n 40 src/App.kt",
            "ls -la",
            "rg -n 'fun main' src | head -20",
            "grep -rn '>' docs",
            "grep \"a\\\"b\" file",
            "find . -name '*.kt' -type f",
            "cd shared && ls",
            "wc -l a.kt b.kt 2>/dev/null",
            "sort -nr counts.txt",
            "git log --oneline -5",
            "git -C sub --no-pager diff HEAD~1",
            "git status 2>&1 | head",
        ).forEach { assertTrue(ReadOnlyShellCommands.isReadOnly(it), it) }
    }

    @Test
    fun `commands that write, run other programs or hide a command are rejected`() {
        listOf(
            "rm -rf build",
            "cat a > b",
            "echo hi>>notes.txt",
            "cat <<EOF",
            "grep \"a\\\"\" > out \"\"",
            "ls; rm x",
            "cat $(rm x)",
            "cat `rm x`",
            "find . -name '*.tmp' -delete",
            "find . -exec rm {} ;",
            "rg --pre=./script foo",
            "sort -ro out in",
            "sort --output=out in",
            "tree -o tree.txt",
            "git log --output=log.txt",
            "git -c core.pager=sh log",
            "git branch -D main",
            "git st",
            "/bin/cat a",
            "PAGER=evil git log",
            "sed -n 1p a",
            "cat 'unterminated",
            "",
        ).forEach { assertFalse(ReadOnlyShellCommands.isReadOnly(it), it) }
    }
}
