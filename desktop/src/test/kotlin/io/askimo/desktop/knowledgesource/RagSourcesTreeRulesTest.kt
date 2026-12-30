/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import io.askimo.core.chat.domain.LocalFilesKnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.rag.state.IndexStateManager
import io.askimo.ui.common.theme.AppColors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class RagSourcesTreeRulesTest {

    @TempDir
    lateinit var tmp: Path

    @Test
    fun `search matches file names only and ignores case`() {
        val index = listOf("/a/Report.txt", "/Report/other.md", "/a/notes.txt")

        assertEquals(listOf("/a/Report.txt"), searchPaths(index, "report"))
        assertEquals(listOf("/a/Report.txt", "/a/notes.txt"), searchPaths(index, ".txt"))
        assertEquals(emptyList<String>(), searchPaths(index, "missing"))
    }

    @Test
    fun `search stops at the cap`() {
        val index = (1..SEARCH_RESULTS_CAP + 50).map { "/dir/file$it.txt" }

        val results = searchPaths(index, "file")

        assertEquals(SEARCH_RESULTS_CAP, results.size)
        assertEquals(index.take(SEARCH_RESULTS_CAP), results)
    }

    @Test
    fun `search is capped from the cap upwards`() {
        assertFalse(isSearchCapped(SEARCH_RESULTS_CAP - 1))
        assertTrue(isSearchCapped(SEARCH_RESULTS_CAP))
        assertTrue(isSearchCapped(SEARCH_RESULTS_CAP + 1))
    }

    @Test
    fun `match range covers the first match regardless of case`() {
        assertEquals(0..2, matchRange("README.md", "rea"))
        assertEquals(1..2, matchRange("a.a.a", ".a"))
        assertEquals(4..5, matchRange("readme", "me"))
        assertNull(matchRange("readme", "xyz"))
    }

    @Test
    fun `chat selection wins over the viewer selection`() {
        assertEquals(AppColors.Elevation.RAISED, treeRowElevation(isSelected = true, isInChatSelection = true))
        assertEquals(AppColors.Elevation.RAISED, treeRowElevation(isSelected = false, isInChatSelection = true))
        assertEquals(AppColors.Elevation.SELECTED, treeRowElevation(isSelected = true, isInChatSelection = false))
        assertNull(treeRowElevation(isSelected = false, isInChatSelection = false))
    }

    @Test
    fun `a path is indexed when its normalized key is known`() {
        val file = File(tmp.toFile(), "a.txt").absolutePath
        val indexed = setOf(IndexStateManager.normalizePathKey(file))

        assertTrue(isPathIndexed(file, indexed))
        assertFalse(isPathIndexed(file, emptySet()))
        assertFalse(isPathIndexed(File(tmp.toFile(), "b.txt").absolutePath, indexed))
    }

    @Test
    fun `each source type becomes its own tree node`() {
        val folder = treeNodeFor(LocalFoldersKnowledgeSourceConfig(resourceIdentifier = "/docs"))
        val file = treeNodeFor(LocalFilesKnowledgeSourceConfig(resourceIdentifier = "/docs/a.txt"))
        val url = treeNodeFor(UrlKnowledgeSourceConfig(resourceIdentifier = "https://example.com"))

        assertTrue(folder is FolderTreeNode)
        assertEquals("/docs", folder.fullPath)
        assertTrue(file is FileTreeNode)
        assertEquals("a.txt", file.displayName)
        assertTrue(url is UrlTreeNode)
        assertEquals("https://example.com", url.displayName)
    }

    @Test
    fun `a search result is a file node for a file and a folder node otherwise`() {
        val file = searchResultNode("/docs/a.txt", isFile = true)
        val folder = searchResultNode("/docs/sub", isFile = false)

        assertTrue(file is FileTreeNode)
        assertEquals("/docs/a.txt", file.fullPath)
        assertTrue(folder is FolderTreeNode)
        assertEquals("sub", folder.displayName)
    }

    @Test
    fun `flat index walks folders and keeps files and urls as they are`() {
        val docs = File(tmp.toFile(), "docs").apply { mkdirs() }
        File(docs, "a.txt").writeText("a")
        val sub = File(docs, "sub").apply { mkdirs() }
        File(sub, "b.txt").writeText("b")
        val note = File(tmp.toFile(), "note.txt").apply { writeText("n") }

        val index = buildFlatIndex(
            listOf(
                LocalFoldersKnowledgeSourceConfig(resourceIdentifier = docs.absolutePath),
                LocalFilesKnowledgeSourceConfig(resourceIdentifier = note.absolutePath),
                UrlKnowledgeSourceConfig(resourceIdentifier = "https://example.com"),
            ),
        )

        assertEquals(
            setOf(
                File(docs, "a.txt").absolutePath,
                sub.absolutePath,
                File(sub, "b.txt").absolutePath,
                note.absolutePath,
                "https://example.com",
            ),
            index.toSet(),
        )
        assertEquals(5, index.size)
    }

    @Test
    fun `flat index of a missing folder is empty`() {
        val index = buildFlatIndex(listOf(LocalFoldersKnowledgeSourceConfig(resourceIdentifier = File(tmp.toFile(), "gone").absolutePath)))

        assertEquals(emptyList<String>(), index)
    }

    @Test
    fun `folder children list folders first then files by lower-cased name`() {
        val root = tmp.toFile()
        File(root, "Zeta").mkdirs()
        File(root, "alpha").mkdirs()
        File(root, "b.txt").writeText("b")
        File(root, "A.txt").writeText("a")
        File(root, "c.md").writeText("c")

        val children = loadFolderChildren(root.absolutePath)

        assertEquals(listOf("alpha", "Zeta", "A.txt", "b.txt", "c.md"), children.map { it.displayName })
        assertEquals(
            listOf(true, true, false, false, false),
            children.map { it is FolderTreeNode },
        )
    }

    @Test
    fun `folder children of a missing folder or a file are empty`() {
        val file = File(tmp.toFile(), "a.txt").apply { writeText("a") }

        assertEquals(emptyList<TreeNode>(), loadFolderChildren(File(tmp.toFile(), "gone").absolutePath))
        assertEquals(emptyList<TreeNode>(), loadFolderChildren(file.absolutePath))
    }
}
