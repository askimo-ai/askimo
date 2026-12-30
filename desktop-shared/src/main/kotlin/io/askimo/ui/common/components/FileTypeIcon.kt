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
import io.askimo.core.language.CodeLanguage
import io.askimo.ui.common.theme.AppColors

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

        else -> CodeLanguage.fromFileName(normalizedFileName)?.let(::languageIconSpec) ?: when (extension) {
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

            "lock" -> FileTypeIconSpec("L", AppColors.FileTypeTone.LOCK)

            else -> null
        }
    }
}

/** Badge for a source or data file; exhaustive so a new [CodeLanguage] gets a deliberate choice. */
private fun languageIconSpec(language: CodeLanguage): FileTypeIconSpec? = when (language) {
    CodeLanguage.JAVA -> FileTypeIconSpec("J", AppColors.FileTypeTone.JAVA)

    CodeLanguage.KOTLIN -> FileTypeIconSpec("Kt", AppColors.FileTypeTone.KOTLIN)

    CodeLanguage.TYPESCRIPT -> FileTypeIconSpec("TS", AppColors.FileTypeTone.TYPESCRIPT)

    CodeLanguage.JAVASCRIPT -> FileTypeIconSpec("JS", AppColors.FileTypeTone.JAVASCRIPT)

    CodeLanguage.PYTHON -> FileTypeIconSpec("Py", AppColors.FileTypeTone.PYTHON)

    CodeLanguage.GO -> FileTypeIconSpec("Go", AppColors.FileTypeTone.GO)

    CodeLanguage.RUST -> FileTypeIconSpec("Rs", AppColors.FileTypeTone.RUST)

    CodeLanguage.C -> FileTypeIconSpec("C", AppColors.FileTypeTone.C_FAMILY)

    CodeLanguage.CPP -> FileTypeIconSpec("C+", AppColors.FileTypeTone.C_FAMILY)

    CodeLanguage.CSHARP -> FileTypeIconSpec("C#", AppColors.FileTypeTone.C_SHARP)

    CodeLanguage.PHP -> FileTypeIconSpec("P", AppColors.FileTypeTone.PHP)

    CodeLanguage.RUBY -> FileTypeIconSpec("Rb", AppColors.FileTypeTone.RUBY)

    CodeLanguage.SWIFT -> FileTypeIconSpec("Sw", AppColors.FileTypeTone.SWIFT)

    CodeLanguage.DART -> FileTypeIconSpec("Da", AppColors.FileTypeTone.DART)

    CodeLanguage.SCALA -> FileTypeIconSpec("Sc", AppColors.FileTypeTone.SCALA)

    CodeLanguage.VUE, CodeLanguage.SVELTE -> FileTypeIconSpec("V", AppColors.FileTypeTone.WEB_FRAMEWORK)

    CodeLanguage.HTML -> FileTypeIconSpec("H", AppColors.FileTypeTone.HTML)

    CodeLanguage.XML -> FileTypeIconSpec("<>", AppColors.FileTypeTone.XML)

    CodeLanguage.SVG -> FileTypeIconSpec("S", AppColors.FileTypeTone.SVG)

    CodeLanguage.CSS -> FileTypeIconSpec("#", AppColors.FileTypeTone.CSS)

    CodeLanguage.JSON -> FileTypeIconSpec("{}", AppColors.FileTypeTone.JSON)

    CodeLanguage.YAML -> FileTypeIconSpec("Y", AppColors.FileTypeTone.YAML)

    CodeLanguage.TOML -> FileTypeIconSpec("T", AppColors.FileTypeTone.TOML)

    CodeLanguage.SQL -> FileTypeIconSpec("DB", AppColors.FileTypeTone.SQL)

    CodeLanguage.SHELL -> FileTypeIconSpec("$", AppColors.FileTypeTone.SCRIPT)

    CodeLanguage.MARKDOWN, CodeLanguage.RESTRUCTURED_TEXT -> FileTypeIconSpec("M", AppColors.FileTypeTone.MARKDOWN)

    CodeLanguage.PLAIN_TEXT -> FileTypeIconSpec("T", AppColors.FileTypeTone.TEXT)

    CodeLanguage.GRADLE -> FileTypeIconSpec("G", AppColors.FileTypeTone.BUILD)

    CodeLanguage.GROOVY,
    CodeLanguage.ASTRO,
    CodeLanguage.OBJECTIVE_C,
    CodeLanguage.FSHARP,
    CodeLanguage.VISUAL_BASIC,
    CodeLanguage.RAZOR,
    CodeLanguage.ERB,
    CodeLanguage.PROPERTIES,
    CodeLanguage.BATCH,
    -> null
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

internal data class FileTypeIconSpec(
    val label: String,
    val tone: AppColors.FileTypeTone,
    val icon: ImageVector? = null,
)
