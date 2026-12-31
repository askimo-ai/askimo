/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.local

import io.askimo.core.providers.llama.LlamaBackend
import io.askimo.core.providers.llama.LlamaPlatformId
import io.askimo.core.providers.mlx.MlxBackend
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class LocalAIBackendSelectorTest {

    @Test
    fun `adds MLX before llama-cpp on Apple Silicon by default`() {
        assertEquals(listOf(MlxBackend, LlamaBackend), LocalAIBackendSelector.backends("auto", LlamaPlatformId.MACOS))
    }

    @Test
    fun `askimo-yml can turn MLX off`() {
        for (engine in listOf("llama.cpp", "llama", " Llama.CPP ")) {
            assertEquals(listOf(LlamaBackend), LocalAIBackendSelector.backends(engine, LlamaPlatformId.MACOS), engine)
        }
    }

    @Test
    fun `other platforms only have llama-cpp`() {
        for (platform in listOf(LlamaPlatformId.LINUX_X86_64, LlamaPlatformId.LINUX_AARCH64, LlamaPlatformId.WINDOWS_X86_64, null)) {
            assertEquals(listOf(LlamaBackend), LocalAIBackendSelector.backends("auto", platform), "$platform")
        }
    }
}
