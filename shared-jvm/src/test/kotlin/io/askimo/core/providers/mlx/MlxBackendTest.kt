/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.mlx

import io.askimo.core.providers.llama.LlamaModelEntry
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertNull

@AskimoTestHome
class MlxBackendTest {

    @Test
    fun `finds downloaded chat models only`() {
        val dir = AskimoHome.mlxModelsDir().resolve("Qwen-4bit").createDirectories()
        dir.resolve("config.json").writeText("{}")

        assertEquals(dir.toAbsolutePath().normalize(), MlxBackend.findModel("Qwen-4bit", embeddingMode = false)?.path)
        assertEquals(listOf("Qwen-4bit"), MlxBackend.listDownloadedModelNames())
        assertNull(MlxBackend.findModel("Qwen-4bit", embeddingMode = true), "MLX has no embeddings endpoint")
        for (name in listOf("missing", "../mlx/Qwen-4bit", "model.gguf", "")) {
            assertNull(MlxBackend.findModel(name, embeddingMode = false), name)
        }
        val entry = LlamaModelEntry(fileName = "Qwen-4bit", labelKey = "", approxSizeBytes = 0, downloadUrl = "")
        assertEquals(dir.toAbsolutePath().normalize(), MlxBackend.findModel(entry)?.path)
    }

    @Test
    fun `starts mlx_lm server on loopback with the model directory's name`() {
        assertEquals(
            listOf(
                "/venv/bin/python", "-m", "mlx_lm", "server", "--model", "Qwen-4bit",
                "--host", "127.0.0.1", "--port", "4321", "--max-tokens", "8192",
            ),
            MlxBackend.command("/venv/bin/python", "Qwen-4bit", 4321, 8192),
        )
    }
}
