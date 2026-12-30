/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JdiSourceResolverTest {
    @TempDir
    lateinit var root: Path

    private fun write(relative: String, text: String = ""): Path {
        val file = root.resolve(relative)
        Files.createDirectories(file.parent)
        return Files.writeString(file, text)
    }

    @Test
    fun `finds a source by its path under a source root`() {
        val foo = write("app/src/main/java/com/acme/Foo.java")
        val bar = write("app/src/main/java/Bar.java")
        val resolver = JdiSourceResolver(root)
        assertEquals(foo, resolver.resolve("com/acme/Foo.java"))
        assertEquals(bar, resolver.resolve("Bar.java"))
    }

    @Test
    fun `needs the whole package path and whole directory names to match`() {
        write("src/main/java/com/acme/MyFoo.java")
        write("src/main/java/com/other/Foo.java")
        val resolver = JdiSourceResolver(root)
        assertNull(resolver.resolve("com/acme/Foo.java"))
        assertNull(resolver.resolve("cme/Foo.java"))
        assertNull(resolver.resolve("java/lang/Thread.java"))
    }

    @Test
    fun `prefers a file under src when two files fit`() {
        write("examples/com/acme/Foo.java")
        val real = write("module/src/main/java/com/acme/Foo.java")
        assertEquals(real, JdiSourceResolver(root).resolve("com/acme/Foo.java"))
    }

    @Test
    fun `finds a file whose folders don't follow its package by the package it declares`() {
        val util = write("src/Util.kt", "/* Header */\n@file:JvmName(\"Utils\")\n\npackage com.acme.util\n\nfun help() = 1\n")
        val keyword = write("src/Keyword.kt", "package com.acme.`in`\n")
        val resolver = JdiSourceResolver(root)
        assertEquals(util, resolver.resolve("com/acme/util/Util.kt"))
        assertEquals(keyword, resolver.resolve("com/acme/in/Keyword.kt"))
    }

    @Test
    fun `doesn't take a file of that name that declares another package`() {
        write("src/Other.kt", "package com.other\n")
        write("src/Plain.java", "class Plain {}\n")
        val resolver = JdiSourceResolver(root)
        assertNull(resolver.resolve("com/acme/Other.kt"))
        assertNull(resolver.resolve("com/acme/Plain.java"))
    }

    @Test
    fun `skips folders of generated or downloaded files, except a package that has such a name`() {
        write("build/generated/com/acme/Gen.java")
        write("node_modules/pkg/Dep.java")
        write(".git/hooks/Hook.java")
        val inPackage = write("src/main/java/com/acme/build/Thing.java")
        val resolver = JdiSourceResolver(root)
        assertNull(resolver.resolve("com/acme/Gen.java"))
        assertNull(resolver.resolve("pkg/Dep.java"))
        assertNull(resolver.resolve("hooks/Hook.java"))
        assertEquals(inPackage, resolver.resolve("com/acme/build/Thing.java"))
    }

    @Test
    fun `reads the files once, so a file added later is not found`() {
        write("src/First.java")
        val resolver = JdiSourceResolver(root)
        resolver.resolve("First.java")
        write("src/Second.java")
        assertNull(resolver.resolve("Second.java"))
    }
}
