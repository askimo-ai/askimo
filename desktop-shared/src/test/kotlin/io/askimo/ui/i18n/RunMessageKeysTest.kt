/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.i18n

import io.askimo.core.run.RunSupportRegistry
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.text.MessageFormat
import java.util.Properties
import kotlin.io.path.name
import kotlin.io.path.reader
import kotlin.io.path.toPath
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Every message key a run language family declares must be in every bundle, so adding a language
 * can't ship an untranslated "Can't run" reason.
 */
class RunMessageKeysTest {

    private val keys = RunSupportRegistry.factories.flatMap { it.messageKeys }

    @Test
    fun `every bundle has every run message key`() {
        val bundles = bundles()
        assertTrue(bundles.size >= 2, "Expected the English bundle and its translations, found ${bundles.map { it.name }}")
        assertTrue(keys.isNotEmpty())

        val missing = bundles.flatMap { bundle ->
            val properties = load(bundle)
            keys.filter { properties.getProperty(it).isNullOrBlank() }.map { "${bundle.name}: $it" }
        }
        assertTrue(missing.isEmpty(), "Missing run message keys:\n${missing.joinToString("\n")}")
    }

    @Test
    fun `run messages render without stray quotes`() {
        for (bundle in bundles()) {
            val properties = load(bundle)
            for (key in keys) {
                val template = properties.getProperty(key) ?: continue
                // LocalizationManager.getString only runs templates with arguments through MessageFormat.
                val rendered = if ("{0}" in template) MessageFormat(template).format(arrayOf("Sample.kt")) else template
                if ("{0}" in template) {
                    assertTrue("Sample.kt" in rendered, "${bundle.name} $key lost its argument: $rendered")
                }
                assertFalse("''" in rendered, "${bundle.name} $key shows a doubled quote: $rendered")
            }
        }
    }

    private fun bundles(): List<Path> {
        val english = javaClass.getResource("/i18n/messages.properties") ?: fail("messages.properties isn't on the classpath")
        return Files.list(english.toURI().toPath().parent).use { files ->
            files.filter { it.name.startsWith("messages") && it.name.endsWith(".properties") }.sorted().toList()
        }
    }

    private fun load(bundle: Path): Properties = Properties().apply { bundle.reader(Charsets.UTF_8).use { load(it) } }
}
