/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import com.sun.jdi.AbsentInformationException
import com.sun.jdi.Location

/** The line numbers of the class file itself. In a Kotlin class they include made-up lines for inlined code. */
internal const val JAVA_STRATUM = "Java"

/** For code that Kotlin inlined, the line of the call that it was inlined at. */
internal const val KOTLIN_DEBUG_STRATUM = "KotlinDebug"

/**
 * The path under a source root of the file the code at this location was written in, such as `com/acme/Foo.kt`, or
 * null when its class has no source information.
 *
 * Kotlin maps the code it inlined to the file it came from, and names each file by a class of it (`com/acme/FooKt`)
 * rather than by its path, so the path is built from that class's folder and the file's name. Code inlined from a
 * library maps to the library's file, such as `kotlin/collections/_Collections.kt`, which the workspace doesn't have.
 */
internal fun Location.mappedSourcePath(): String? = try {
    val folder = sourcePath().replace('\\', '/').substringBeforeLast('/', "")
    if (folder.isEmpty()) sourceName() else "$folder/${sourceName()}"
} catch (_: AbsentInformationException) {
    null
}

/** The path of the file the class of this location was compiled from, whatever code was inlined into it. */
internal fun Location.classSourcePath(): String? = try {
    sourcePath(JAVA_STRATUM).replace('\\', '/')
} catch (_: AbsentInformationException) {
    null
}

/** For code that Kotlin inlined into this method, the line it was inlined at; null for the method's own code. */
internal fun Location.inlineCallLine(): Int? {
    val type = declaringType()
    if (type.defaultStratum() == JAVA_STRATUM || KOTLIN_DEBUG_STRATUM !in type.availableStrata()) return null
    return try {
        val isOwnCode = lineNumber(JAVA_STRATUM) == lineNumber() && sourceName(JAVA_STRATUM) == sourceName()
        if (isOwnCode) null else lineNumber(KOTLIN_DEBUG_STRATUM).takeIf { it > 0 }
    } catch (_: AbsentInformationException) {
        null
    }
}
