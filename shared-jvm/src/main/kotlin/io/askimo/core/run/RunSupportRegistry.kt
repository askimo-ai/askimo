/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import io.askimo.core.run.jvm.JvmRunSupportFactory

/** Every language family Askimo can run. Add a [RunSupportFactory] here to support a new one. */
object RunSupportRegistry {
    val factories: List<RunSupportFactory> = listOf(
        JvmRunSupportFactory(),
    )
}
