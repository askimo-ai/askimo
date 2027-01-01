/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.config

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import io.askimo.core.providers.ModelProvider

/** JSON-tree merging, sparse diffing and one-time askimo.yml migrations used by [AppConfig]. */
internal object AppConfigTreeMigrations {
    /**
     * Recursively merges [override] onto [base]: for every key present in [override], its value
     * wins — recursing into nested objects so a single overridden leaf field (e.g.
     * `local_llm.macos_download_url`) doesn't blow away sibling fields from [base] that the user
     * never touched. Non-object values (including arrays/collections) in [override] fully replace
     * the corresponding [base] value rather than attempting an element-wise merge.
     */
    fun deepMerge(base: JsonNode, override: JsonNode): JsonNode {
        if (base !is ObjectNode || override !is ObjectNode) return override
        val merged = base.deepCopy<ObjectNode>()
        for ((key, overrideValue) in override.properties()) {
            val baseValue = merged.get(key)
            merged.replace(key, if (baseValue != null) deepMerge(baseValue, overrideValue) else overrideValue)
        }
        return merged
    }

    /**
     * Write-side counterpart of [deepMerge]: recursively computes the subset of [current] that
     * differs from [default], returning `null` when they're equal. Used by [writeSparseConfig]
     * so updateField/saveContext only ever persist genuine overrides to askimo.yml, never fields
     * equal to the current build's compiled defaults — see that function's doc for why this is
     * hand-rolled instead of using Jackson's `JsonInclude.Include.NON_DEFAULT`.
     */
    fun sparseDiff(current: JsonNode, default: JsonNode): JsonNode? {
        if (current == default) return null
        if (current !is ObjectNode || default !is ObjectNode) return current
        val result = JsonNodeFactory.instance.objectNode()
        for ((key, currentValue) in current.properties()) {
            val defaultValue = default.get(key)
            if (defaultValue == null) {
                result.replace(key, currentValue)
            } else {
                val diff = sparseDiff(currentValue, defaultValue)
                if (diff != null) result.replace(key, diff)
            }
        }
        return if (result.isEmpty) null else result
    }

    /**
     * One-time, self-terminating cleanup: strips `local_llm`'s download-provenance fields
     * (`release_tag`, the five `*_download_url` fields, the five `*_sha256` fields) from a user's
     * persisted askimo.yml, but **only when every single one of those 11 fields is present
     * together** — a deliberate hand-edit (the documented, supported way to point at a custom
     * mirror) realistically only ever touches one or two of these fields, never reconstructs the
     * entire block from scratch, so requiring the full set is what distinguishes "the pre-fix
     * AppConfig bug froze the *entire* LocalLlmConfig object into this file" from "the user
     * intentionally overrode one field" — stripping on partial presence would destroy the latter.
     * Naturally idempotent: once stripped, there's nothing left to strip on the next launch, so
     * no separate cache/marker file is needed — this check *is* the cache signal, matching
     * [migrateLegacyProviders]'s existing pattern. Never touches genuinely user-editable
     * local_llm fields (ctx_size, cache_type_k, last_selected_model_file_name, etc.).
     */
    fun migrateStaleLocalLlmProvenance(config: JsonNode): Boolean {
        val localLlm = config.path("local_llm") as? ObjectNode ?: return false
        val provenanceFields = listOf(
            "release_tag",
            "macos_download_url", "linux_x86_download_url", "linux_arm_download_url",
            "windows_x86_download_url", "windows_arm_download_url",
            "macos_sha256", "linux_x86_sha256", "linux_arm_sha256",
            "windows_x86_sha256", "windows_arm_sha256",
        )
        if (!provenanceFields.all { localLlm.has(it) }) return false
        provenanceFields.forEach { localLlm.remove(it) }
        return true
    }

    /**
     * One-time, self-terminating cleanup for voice's move to "enabled + fully local by default":
     * strips a persisted `voice.enabled: false` (so the new compiled default, `true`, takes over
     * via [deepMerge]), and strips `voice.stt_provider`/`voice.tts_provider` when set to the now
     * **removed** `NONE` value (see [VoiceProvider] — it no longer has a "disable this direction
     * only" entry). Without this, `mapper.treeToValue` below would throw on an unrecognized enum
     * constant for a persisted `NONE`, which would silently discard the user's *entire* config
     * (see the catch block in [loadOnce]) — not just their voice settings. Naturally idempotent,
     * matching [migrateLegacyProviders]'s existing pattern: once removed, there's nothing left to
     * remove on the next launch.
     */
    fun migrateVoiceAlwaysOnDefaults(config: JsonNode): Boolean {
        val voice = config.path("voice") as? ObjectNode ?: return false
        var wasMigrated = false

        if (voice.path("enabled").let { it.isBoolean && !it.asBoolean() }) {
            voice.remove("enabled")
            wasMigrated = true
        }
        for (field in listOf("stt_provider", "tts_provider")) {
            if (voice.path(field).asText().equals("NONE", ignoreCase = true)) {
                voice.remove(field)
                wasMigrated = true
            }
        }
        return wasMigrated
    }

    /**
     * Migrates legacy standalone provider types (DOCKER, LMSTUDIO, OLLAMA, LOCALAI) to the
     * unified [ModelProvider.OPENAI_COMPATIBLE] type with an equivalent `template_name`.
     */
    fun migrateLegacyProviders(config: JsonNode): Boolean {
        val instances = config.path("context").path("provider_instances")
        if (!instances.isArray) return false

        var wasMigrated = false
        for (node in instances) {
            val instance = node as? ObjectNode ?: continue
            val templateName = when (instance.path("provider_type").asText()) {
                "DOCKER", "DOCKER_AI" -> "DOCKER_AI"
                "LMSTUDIO" -> "LMSTUDIO"
                "OLLAMA" -> "OLLAMA"
                "LOCALAI" -> "LOCALAI"
                else -> continue
            }
            val settings = instance.get("settings") as? ObjectNode
            if (settings != null && settings.path("template_name").asText("").isBlank()) {
                settings.put("template_name", templateName)
            }
            instance.put("provider_type", ModelProvider.OPENAI_COMPATIBLE.name)
            wasMigrated = true
        }
        return wasMigrated
    }
}
