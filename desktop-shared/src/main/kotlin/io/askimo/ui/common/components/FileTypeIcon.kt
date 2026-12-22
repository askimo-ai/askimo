/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.AppColors

internal data class FileTypeIconSpec(
    val label: String,
    val tone: AppColors.FileTypeTone,
    val icon: ImageVector? = null,
)

internal fun fileTypeIconSpec(fileName: String): FileTypeIconSpec? {
    val normalizedFileName = fileName.substringAfterLast('/').substringAfterLast('\\').lowercase()
    val extension = normalizedFileName.substringAfterLast('.', "")

    return when {
        normalizedFileName.startsWith("dockerfile") -> FileTypeIconSpec("D", AppColors.FileTypeTone.DOCKER)

        normalizedFileName == "makefile" || normalizedFileName == "gnumakefile" -> FileTypeIconSpec("M", AppColors.FileTypeTone.BUILD)

        normalizedFileName in setOf(
            "build.gradle",
            "build.gradle.kts",
            "settings.gradle",
            "settings.gradle.kts",
            "gradlew",
            "cargo.toml",
            "go.mod",
        ) -> FileTypeIconSpec("B", AppColors.FileTypeTone.BUILD)

        normalizedFileName in setOf("package.json", "package-lock.json", "npm-shrinkwrap.json") ->
            FileTypeIconSpec("N", AppColors.FileTypeTone.NODE)

        normalizedFileName in setOf("yarn.lock", "pnpm-lock.yaml", "bun.lock", "bun.lockb") ->
            FileTypeIconSpec("L", AppColors.FileTypeTone.LOCK)

        normalizedFileName == ".gitignore" || normalizedFileName == ".gitattributes" -> FileTypeIconSpec("G", AppColors.FileTypeTone.GIT)

        normalizedFileName.startsWith(".env") -> FileTypeIconSpec("E", AppColors.FileTypeTone.ENV)

        else -> when (extension) {
            "pdf" -> FileTypeIconSpec("PDF", AppColors.FileTypeTone.PDF, Icons.Default.PictureAsPdf)

            "doc", "docx", "odt", "rtf" -> FileTypeIconSpec("W", AppColors.FileTypeTone.WORD)

            "xls", "xlsx", "ods", "csv", "tsv" -> FileTypeIconSpec("X", AppColors.FileTypeTone.SPREADSHEET)

            "ppt", "pptx", "odp" -> FileTypeIconSpec("P", AppColors.FileTypeTone.PRESENTATION)

            "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "heic", "tif", "tiff" ->
                FileTypeIconSpec("IMG", AppColors.FileTypeTone.IMAGE, Icons.Default.Image)

            "mp3", "wav", "flac", "m4a", "aac", "ogg", "wma", "aiff" ->
                FileTypeIconSpec("AUD", AppColors.FileTypeTone.AUDIO, Icons.Default.MusicNote)

            "mp4", "mov", "mkv", "avi", "webm", "wmv", "m4v", "mpeg", "mpg" ->
                FileTypeIconSpec("VID", AppColors.FileTypeTone.VIDEO, Icons.Default.Movie)

            "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "jar", "war" ->
                FileTypeIconSpec("ARC", AppColors.FileTypeTone.ARCHIVE, Icons.Default.Archive)

            "java" -> FileTypeIconSpec("J", AppColors.FileTypeTone.JAVA)

            "kt", "kts" -> FileTypeIconSpec("Kt", AppColors.FileTypeTone.KOTLIN)

            "ts", "tsx", "mts", "cts" -> FileTypeIconSpec("TS", AppColors.FileTypeTone.TYPESCRIPT)

            "js", "jsx", "mjs", "cjs" -> FileTypeIconSpec("JS", AppColors.FileTypeTone.JAVASCRIPT)

            "py", "pyi" -> FileTypeIconSpec("Py", AppColors.FileTypeTone.PYTHON)

            "go" -> FileTypeIconSpec("Go", AppColors.FileTypeTone.GO)

            "rs" -> FileTypeIconSpec("Rs", AppColors.FileTypeTone.RUST)

            "c", "h" -> FileTypeIconSpec("C", AppColors.FileTypeTone.C_FAMILY)

            "cc", "cpp", "cxx", "hh", "hpp", "hxx" -> FileTypeIconSpec("C+", AppColors.FileTypeTone.C_FAMILY)

            "cs" -> FileTypeIconSpec("C#", AppColors.FileTypeTone.C_SHARP)

            "php" -> FileTypeIconSpec("P", AppColors.FileTypeTone.PHP)

            "rb" -> FileTypeIconSpec("Rb", AppColors.FileTypeTone.RUBY)

            "swift" -> FileTypeIconSpec("Sw", AppColors.FileTypeTone.SWIFT)

            "dart" -> FileTypeIconSpec("Da", AppColors.FileTypeTone.DART)

            "scala", "sc" -> FileTypeIconSpec("Sc", AppColors.FileTypeTone.SCALA)

            "vue", "svelte" -> FileTypeIconSpec("V", AppColors.FileTypeTone.WEB_FRAMEWORK)

            "html", "htm" -> FileTypeIconSpec("H", AppColors.FileTypeTone.HTML)

            "xml", "xsd", "xsl", "xslt" -> FileTypeIconSpec("<>", AppColors.FileTypeTone.XML)

            "svg" -> FileTypeIconSpec("S", AppColors.FileTypeTone.SVG)

            "css", "scss", "sass", "less" -> FileTypeIconSpec("#", AppColors.FileTypeTone.CSS)

            "json" -> FileTypeIconSpec("{}", AppColors.FileTypeTone.JSON)

            "yaml", "yml" -> FileTypeIconSpec("Y", AppColors.FileTypeTone.YAML)

            "toml" -> FileTypeIconSpec("T", AppColors.FileTypeTone.TOML)

            "sql" -> FileTypeIconSpec("DB", AppColors.FileTypeTone.SQL)

            "sh", "bash", "zsh", "fish" -> FileTypeIconSpec("$", AppColors.FileTypeTone.SCRIPT)

            "md", "markdown", "rst" -> FileTypeIconSpec("M", AppColors.FileTypeTone.MARKDOWN)

            "txt" -> FileTypeIconSpec("T", AppColors.FileTypeTone.TEXT)

            "gradle" -> FileTypeIconSpec("G", AppColors.FileTypeTone.BUILD)

            "lock" -> FileTypeIconSpec("L", AppColors.FileTypeTone.LOCK)

            else -> null
        }
    }
}

@Composable
internal fun fileTypeIcon(
    fileName: String,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
) {
    val spec = fileTypeIconSpec(fileName)
    if (spec == null) {
        Icon(
            Icons.AutoMirrored.Filled.InsertDriveFile,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.size(size),
        )
        return
    }

    val color = AppColors.fileTypeBadgeColor(spec.tone)
    val contentColor = AppColors.fileTypeBadgeContentColor(spec.tone)
    if (spec.icon != null) {
        Box(
            modifier = modifier
                .size(size)
                .background(color, RoundedCornerShape(3.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = spec.icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(size * 0.78f),
            )
        }
        return
    }

    // The label must fit the dp-sized badge, so it follows the badge size, not the user's font scale.
    val fontSize = with(LocalDensity.current) { (size * 0.55f).coerceIn(5.dp, 8.dp).toSp() }

    Box(
        modifier = modifier
            .size(size)
            .background(color, RoundedCornerShape(3.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = spec.label,
            color = contentColor,
            fontSize = fontSize,
            lineHeight = fontSize,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}
