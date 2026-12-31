/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.local

import io.askimo.core.config.AppConfig
import io.askimo.core.providers.llama.LlamaBackend
import io.askimo.core.providers.llama.LlamaPlatformId
import io.askimo.core.providers.llama.LlamaServerCatalog
import io.askimo.core.providers.mlx.MlxBackend

/**
 * Picks the engines [LocalAIProcessManager] may run, from the platform and the `local_llm.engine`
 * setting in `askimo.yml` (see [io.askimo.core.config.LocalLlmConfig.engine]).
 *
 * On Apple Silicon with `auto` (the default) both MLX and llama.cpp are available: a model runs on
 * the engine whose format it is, so `.gguf` models (and every embedding model) keep running on
 * llama.cpp alongside MLX models. `llama.cpp` turns MLX off. Every other platform has only
 * llama.cpp.
 */
object LocalAIBackendSelector {

    /** `local_llm.engine` value that turns MLX off. `llama` is accepted too. */
    const val ENGINE_LLAMA_CPP = "llama.cpp"

    /** Engines to try, in order, for a model name. */
    fun backends(
        engine: String = AppConfig.localLlm.engine,
        platformId: LlamaPlatformId? = LlamaServerCatalog.detectCurrentPlatform()?.id,
    ): List<LocalAIBackend> = if (isMlxEnabled(engine, platformId)) listOf(MlxBackend, LlamaBackend) else listOf(LlamaBackend)

    /** Whether MLX models can run: Apple Silicon, and not turned off in `askimo.yml`. */
    fun isMlxEnabled(
        engine: String = AppConfig.localLlm.engine,
        platformId: LlamaPlatformId? = LlamaServerCatalog.detectCurrentPlatform()?.id,
    ): Boolean = platformId == LlamaPlatformId.MACOS && engine.trim().lowercase() !in setOf(ENGINE_LLAMA_CPP, "llama")
}
