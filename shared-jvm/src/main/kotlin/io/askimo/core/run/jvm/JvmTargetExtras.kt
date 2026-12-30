/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

import io.askimo.core.run.RunTargetExtras

/** What the JVM build systems need to know about a target beyond its binary name. */
data class JvmTargetExtras(
    /** The binary name of the outermost class, e.g. `com.acme.Outer` for `com.acme.Outer$Inner`. */
    val topLevelClass: String,
    /** The target is in a nested class, which Maven's test filter can't select on its own. */
    val isNested: Boolean,
    /** The file declares a `@SpringBootApplication` class and the target is its main. */
    val isSpringBootApplication: Boolean,
) : RunTargetExtras
