/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class GitFailureTest {
    @Test
    fun `classifies common git status failures`() {
        assertEquals(
            GitFailure.Kind.XCODE_TOOLS,
            GitFailure.fromStderr(1, "xcrun: error: missing DEVELOPER_DIR path: /Applications/Xcode.app/Contents/Developer").kind,
        )
        assertEquals(
            GitFailure.Kind.UNSAFE_REPOSITORY,
            GitFailure.fromStderr(128, "fatal: detected dubious ownership in repository at '/srv/repo'").kind,
        )
        assertEquals(
            GitFailure.Kind.EXIT_NONZERO,
            GitFailure.fromStderr(128, "fatal: bad object HEAD").kind,
        )
    }
}
