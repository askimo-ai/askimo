/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.db

import io.askimo.core.db.sqldelight.generated.AskimoDatabase

/**
 * Base class for SQLDelight-backed repositories, exposing the shared [db].
 * Only meant to be extended, hence the protected constructor.
 */
open class AbstractRepository protected constructor(
    private val databaseManager: DatabaseManager = DatabaseManager.getInstance(),
) {
    protected val db: AskimoDatabase get() = databaseManager.db
}
