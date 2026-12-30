/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.db

internal fun Boolean.toSqlFlag(): Long = if (this) 1L else 0L
