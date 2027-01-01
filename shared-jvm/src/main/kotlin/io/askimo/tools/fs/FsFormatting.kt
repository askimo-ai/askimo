/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.fs

import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.math.min

/** Extension categories, parsing and formatting shared by the file-system tools. */
internal object FsFormatting {
    val categoryExts: Map<String, Set<String>> =
        mapOf(
            "video" to setOf("mp4", "mkv", "mov", "avi", "wmv", "flv", "webm", "m4v"),
            "image" to setOf("jpg", "jpeg", "png", "gif", "bmp", "tif", "tiff", "webp", "svg", "heic", "heif"),
            "audio" to setOf("mp3", "wav", "flac", "aac", "m4a", "ogg", "wma", "aiff"),
            "doc" to setOf("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "txt", "md", "rtf"),
            "archive" to setOf("zip", "tar", "gz", "tgz", "bz2", "7z", "rar"),
        )

    fun parseCursor(cursor: String?): Int = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    fun isHidden(p: Path): Boolean = try {
        Files.isHidden(p) || p.fileName?.run { toString().startsWith(".") } == true
    } catch (_: Exception) {
        false
    }

    fun looksBinary(
        bytes: ByteArray,
        sample: Int = 4096,
    ): Boolean {
        val n = min(bytes.size, sample)
        var control = 0
        for (i in 0 until n) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0x00) return true
            if (b < 0x09 || b in 0x0E..0x1F) control++
        }
        return control > n / 10
    }

    fun humanReadable(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB", "EB")
        var b = bytes.toDouble()
        var i = 0
        while (b >= 1024 && i < units.lastIndex) {
            b /= 1024.0
            i++
        }
        val fmt = if (i == 0) "%.0f %s" else "%.2f %s"
        return String.format(Locale.US, fmt, b, units[i])
    }

    fun normalizeExtensions(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        var s = raw.trim()

        // Strip one layer of surrounding quotes if present
        if ((s.startsWith('"') && s.endsWith('"')) || (s.startsWith('\'') && s.endsWith('\''))) {
            s = s.substring(1, s.length - 1).trim()
        }
        // If bracketed like [pdf, "png"] or ['pdf'] or [pdf], strip the brackets
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length - 1).trim()
        }

        // Replace single quotes, then split by comma or whitespace
        s = s.replace('\'', '"')

        val tokens =
            s
                .split(Regex("[,\\s]+"))
                .map { it.trim().trim('"') }
                .filter { it.isNotBlank() }

        return tokens.map { it.lowercase().removePrefix(".") }.toSet()
    }
}
