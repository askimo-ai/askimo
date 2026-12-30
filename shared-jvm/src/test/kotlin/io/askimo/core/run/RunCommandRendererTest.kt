/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class RunCommandRendererTest {
    private val gradleTest = listOf(
        listOf("./gradlew", "-I", "/home/me/.askimo/run/askimo-run-v1.init.gradle", ":app:test", "--tests", "com.acme.Outer\$Inner.adds*numbers"),
    )

    @Test
    fun `picks the syntax from the shell's name`() {
        assertEquals(ShellSyntax.POSIX, ShellSyntax.of("/bin/zsh", isWindows = false))
        assertEquals(ShellSyntax.FISH, ShellSyntax.of("/opt/homebrew/bin/fish", isWindows = false))
        assertEquals(ShellSyntax.POWERSHELL, ShellSyntax.of("/usr/local/bin/pwsh", isWindows = false))
        assertEquals(ShellSyntax.POWERSHELL, ShellSyntax.of("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe", isWindows = true))
        assertEquals(ShellSyntax.CMD, ShellSyntax.of("C:\\Windows\\System32\\cmd.exe", isWindows = true))
        assertEquals(ShellSyntax.CMD, ShellSyntax.of("bash.exe", isWindows = true))
    }

    @Test
    fun `quotes only the arguments that need it in a POSIX shell`() {
        assertEquals(
            "./gradlew -I /home/me/.askimo/run/askimo-run-v1.init.gradle :app:test --tests 'com.acme.Outer\$Inner.adds*numbers'",
            RunCommandRenderer.render(gradleTest, ShellSyntax.POSIX),
        )
        assertEquals("'it'\\''s' ''", RunCommandRenderer.render(listOf(listOf("it's", "")), ShellSyntax.POSIX))
    }

    @Test
    fun `escapes backslashes and quotes in fish`() {
        assertEquals("'a\\\\b\\'c' plain", RunCommandRenderer.render(listOf(listOf("a\\b'c", "plain")), ShellSyntax.FISH))
    }

    @Test
    fun `quotes PowerShell arguments it would otherwise split or expand`() {
        assertEquals(
            "& '.\\gradlew.bat' '-Paskimo.run.mainClass=com.acme.App' --tests 'Outer\$Inner' 'it''s'",
            RunCommandRenderer.render(
                listOf(listOf(".\\gradlew.bat", "-Paskimo.run.mainClass=com.acme.App", "--tests", "Outer\$Inner", "it's")),
                ShellSyntax.POWERSHELL,
            ),
        )
    }

    @Test
    fun `quotes cmd arguments with spaces or operators`() {
        assertEquals(
            ".\\mvnw.cmd \"-Dtest=a b\" \"x&y\" \"say \\\"hi\\\"\"",
            RunCommandRenderer.render(listOf(listOf(".\\mvnw.cmd", "-Dtest=a b", "x&y", "say \"hi\"")), ShellSyntax.CMD),
        )
    }

    @Test
    fun `runs each step only when the one before it succeeds`() {
        val steps = listOf(listOf("mvn", "install"), listOf("mvn", "exec:java"))
        assertEquals("mvn install && mvn exec:java", RunCommandRenderer.render(steps, ShellSyntax.POSIX))
        assertEquals("mvn install && mvn exec:java", RunCommandRenderer.render(steps, ShellSyntax.CMD))
        assertEquals(
            "& mvn install; if (\$LASTEXITCODE -eq 0) { & mvn 'exec:java' }",
            RunCommandRenderer.render(steps, ShellSyntax.POWERSHELL),
        )
    }
}
