/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.config

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import io.askimo.core.providers.ModelProvider
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppConfigTreeMigrationsTest {
    private val mapper = ObjectMapper()

    private fun tree(json: String): JsonNode = mapper.readTree(json)

    @Test
    fun `deepMerge overrides leaves while keeping untouched siblings`() {
        val merged = AppConfigTreeMigrations.deepMerge(
            tree("""{"a":{"x":1,"y":2},"list":[1,2]}"""),
            tree("""{"a":{"y":3},"list":[9]}"""),
        )

        assertEquals(tree("""{"a":{"x":1,"y":3},"list":[9]}"""), merged)
    }

    @Test
    fun `sparseDiff keeps only values that differ from defaults`() {
        val default = tree("""{"a":{"x":1,"y":2},"b":true}""")

        assertNull(AppConfigTreeMigrations.sparseDiff(default.deepCopy(), default))
        assertEquals(
            tree("""{"a":{"y":5},"extra":"v"}"""),
            AppConfigTreeMigrations.sparseDiff(tree("""{"a":{"x":1,"y":5},"b":true,"extra":"v"}"""), default),
        )
    }

    @Test
    fun `migrateLegacyProviders converts legacy types and fills a blank template name`() {
        val config = tree(
            """
            {"context":{"provider_instances":[
              {"provider_type":"OLLAMA","settings":{"template_name":""}},
              {"provider_type":"OPENAI","settings":{}}]}}
            """.trimIndent(),
        )

        assertTrue(AppConfigTreeMigrations.migrateLegacyProviders(config))
        val instances = config.path("context").path("provider_instances")
        assertEquals(ModelProvider.OPENAI_COMPATIBLE.name, instances[0].path("provider_type").asText())
        assertEquals("OLLAMA", instances[0].path("settings").path("template_name").asText())
        assertEquals("OPENAI", instances[1].path("provider_type").asText())
        assertFalse(AppConfigTreeMigrations.migrateLegacyProviders(config))
    }

    @Test
    fun `migrateStaleLocalLlmProvenance strips only a complete provenance block`() {
        val provenanceFields = listOf(
            "release_tag",
            "macos_download_url", "linux_x86_download_url", "linux_arm_download_url",
            "windows_x86_download_url", "windows_arm_download_url",
            "macos_sha256", "linux_x86_sha256", "linux_arm_sha256",
            "windows_x86_sha256", "windows_arm_sha256",
        )
        val full = mapper.createObjectNode()
        val localLlm = full.putObject("local_llm")
        provenanceFields.forEach { fieldName -> localLlm.put(fieldName, "v") }
        localLlm.put("ctx_size", 4096)
        val partial = tree("""{"local_llm":{"macos_download_url":"mirror"}}""")

        assertTrue(AppConfigTreeMigrations.migrateStaleLocalLlmProvenance(full))
        assertEquals(tree("""{"local_llm":{"ctx_size":4096}}"""), full)
        assertFalse(AppConfigTreeMigrations.migrateStaleLocalLlmProvenance(partial))
        assertEquals("mirror", partial.path("local_llm").path("macos_download_url").asText())
    }

    @Test
    fun `migrateVoiceAlwaysOnDefaults removes disabled flag and NONE providers`() {
        val config = tree("""{"voice":{"enabled":false,"stt_provider":"none","tts_provider":"LOCAL"}}""")

        assertTrue(AppConfigTreeMigrations.migrateVoiceAlwaysOnDefaults(config))
        assertEquals(tree("""{"voice":{"tts_provider":"LOCAL"}}"""), config)
        assertFalse(AppConfigTreeMigrations.migrateVoiceAlwaysOnDefaults(config))
    }
}
