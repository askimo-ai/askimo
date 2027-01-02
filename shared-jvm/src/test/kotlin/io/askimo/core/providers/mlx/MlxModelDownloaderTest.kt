/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.mlx

import io.askimo.core.providers.llama.LlamaModelEntry
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@AskimoTestHome
class MlxModelDownloaderTest {

    @Test
    fun `parses the files of a Hugging Face tree listing`() {
        val body = """
            [
              {"type":"directory","oid":"1","size":0,"path":"sub"},
              {"type":"file","oid":"2","size":783,"path":"config.json"},
              {"type":"file","oid":"3","size":278064920,"path":"model.safetensors",
               "lfs":{"oid":"ddffab9c","size":278064920,"pointerSize":135}}
            ]
        """.trimIndent()

        assertEquals(
            listOf(
                MlxModelDownloader.RepoFile("config.json", 783, null),
                MlxModelDownloader.RepoFile("model.safetensors", 278_064_920, "ddffab9c"),
            ),
            MlxModelDownloader.parseRepoFiles(body),
        )
    }

    @Test
    fun `keeps repo file paths inside the download directory`() {
        val dir = Path.of("models", "x.part").toAbsolutePath()

        assertEquals(dir.resolve("sub/model.safetensors"), MlxModelDownloader.safeChild(dir, "sub/model.safetensors"))
        for (path in listOf("../x", "a/../../x", "/etc/passwd", ".", "")) {
            assertNull(MlxModelDownloader.safeChild(dir, path), path)
        }
    }

    @Test
    fun `only plain directory names are model names`() {
        assertEquals(AskimoHome.mlxModelsDir().toAbsolutePath().normalize().resolve("Qwen-4bit"), MlxModelDownloader.modelDir("Qwen-4bit"))
        for (name in listOf("..", ".", "a/b", "../mlx/x", "x.part", "x.json", "/tmp/x")) {
            assertNull(MlxModelDownloader.modelDir(name), name)
        }
    }

    @Test
    fun `lists complete model directories with their saved metadata`() {
        val models = AskimoHome.mlxModelsDir()
        models.resolve("Complete-4bit").createDirectories().resolve("config.json").writeText("{}")
        models.resolve("Bare-4bit").createDirectories().resolve("config.json").writeText("{}")
        models.resolve("Partial-4bit.part").createDirectories().resolve("config.json").writeText("{}")
        models.resolve("NoConfig-4bit").createDirectories()
        Files.writeString(
            models.resolve("Complete-4bit.json"),
            """{"fileName":"Complete-4bit","labelKey":"","approxSizeBytes":42,"downloadUrl":"","sourceRepoId":"mlx-community/Complete-4bit"}""",
        )

        val entries = MlxModelDownloader.listDownloadedEntries()

        assertEquals(listOf("Bare-4bit", "Complete-4bit"), entries.map { it.fileName })
        assertTrue(entries.all { it.isMlx })
        assertEquals("mlx-community/Complete-4bit", entries[1].sourceRepoId)
        assertTrue(MlxModelDownloader.isDownloaded("Complete-4bit"))
        assertFalse(MlxModelDownloader.isDownloaded("NoConfig-4bit"))

        MlxModelDownloader.delete(entries[1])
        assertEquals(listOf("Bare-4bit"), MlxModelDownloader.listDownloadedNames())
        assertFalse(Files.exists(models.resolve("Complete-4bit.json")))
    }

    @Test
    fun `refuses to download without a repo`() {
        val entry = LlamaModelEntry(fileName = "x", labelKey = "", approxSizeBytes = 0, downloadUrl = "", isMlx = true)
        assertFailsWith<MlxModelDownloader.DownloadException> { runBlocking { MlxModelDownloader.download(entry) } }
    }
}
