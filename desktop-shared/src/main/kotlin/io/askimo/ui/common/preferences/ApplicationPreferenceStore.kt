/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.preferences

import io.askimo.core.logging.logger
import io.askimo.core.util.AskimoHome

internal object ApplicationPreferenceStore {
    private val log = logger<ApplicationPreferences>()

    private fun prefs() = PropertyFilePreferences(AskimoHome.base().resolve("prefs/app.properties"))

    fun safePut(key: String, value: String) {
        runCatching { prefs().put(key, value) }
            .onFailure { log.warn("Preferences.put failed for key='$key': ${it.message ?: it.javaClass.simpleName}") }
    }

    fun safeGet(key: String, default: String?): String? = runCatching { prefs().get(key, default) }
        .onFailure { log.warn("Preferences.get failed for key='$key': ${it.message ?: it.javaClass.simpleName}") }
        .getOrDefault(default)

    fun safeRemove(key: String) {
        runCatching { prefs().remove(key) }
            .onFailure { log.warn("Preferences.remove failed for key='$key': ${it.message ?: it.javaClass.simpleName}") }
    }

    fun safePutBoolean(key: String, value: Boolean) {
        safePut(key, value.toString())
    }

    fun safeGetBoolean(key: String, default: Boolean): Boolean = safeGet(key, null)?.toBooleanStrictOrNull() ?: default

    fun safePutInt(key: String, value: Int) {
        safePut(key, value.toString())
    }

    fun safeGetInt(key: String, default: Int): Int = safeGet(key, null)?.toIntOrNull() ?: default

    fun clear() {
        runCatching { prefs().clear() }
            .onFailure { log.warn("Preferences.clear() failed: ${it.message ?: it.javaClass.simpleName}") }
        log.info("All resettable application preferences cleared")
    }
}
