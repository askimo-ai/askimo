/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.askimo.ui.common.theme.AppColors

internal data class WorkspaceFileIconSpec(
    val label: String,
    val tone: AppColors.FileTypeTone,
)

internal fun workspaceFileIconSpec(name: String): WorkspaceFileIconSpec? {
    val fileName = name.substringAfterLast('/').substringAfterLast('\\').lowercase()
    val extension = fileName.substringAfterLast('.', "")

    return when {
        fileName.startsWith("dockerfile") -> WorkspaceFileIconSpec("D", AppColors.FileTypeTone.DOCKER)

        fileName == "makefile" || fileName == "gnumakefile" -> WorkspaceFileIconSpec("M", AppColors.FileTypeTone.BUILD)

        fileName in setOf(
            "build.gradle",
            "build.gradle.kts",
            "settings.gradle",
            "settings.gradle.kts",
            "gradlew",
            "cargo.toml",
            "go.mod",
        ) -> WorkspaceFileIconSpec("B", AppColors.FileTypeTone.BUILD)

        fileName in setOf("package.json", "package-lock.json", "npm-shrinkwrap.json") ->
            WorkspaceFileIconSpec("N", AppColors.FileTypeTone.NODE)

        fileName in setOf("yarn.lock", "pnpm-lock.yaml", "bun.lock", "bun.lockb") ->
            WorkspaceFileIconSpec("L", AppColors.FileTypeTone.LOCK)

        fileName == ".gitignore" || fileName == ".gitattributes" -> WorkspaceFileIconSpec("G", AppColors.FileTypeTone.GIT)

        fileName.startsWith(".env") -> WorkspaceFileIconSpec("E", AppColors.FileTypeTone.ENV)

        else -> when (extension) {
            "java" -> WorkspaceFileIconSpec("J", AppColors.FileTypeTone.JAVA)
            "kt", "kts" -> WorkspaceFileIconSpec("Kt", AppColors.FileTypeTone.KOTLIN)
            "ts", "tsx", "mts", "cts" -> WorkspaceFileIconSpec("TS", AppColors.FileTypeTone.TYPESCRIPT)
            "js", "jsx", "mjs", "cjs" -> WorkspaceFileIconSpec("JS", AppColors.FileTypeTone.JAVASCRIPT)
            "py", "pyi" -> WorkspaceFileIconSpec("Py", AppColors.FileTypeTone.PYTHON)
            "go" -> WorkspaceFileIconSpec("Go", AppColors.FileTypeTone.GO)
            "rs" -> WorkspaceFileIconSpec("Rs", AppColors.FileTypeTone.RUST)
            "c", "h" -> WorkspaceFileIconSpec("C", AppColors.FileTypeTone.C_FAMILY)
            "cc", "cpp", "cxx", "hh", "hpp", "hxx" -> WorkspaceFileIconSpec("C+", AppColors.FileTypeTone.C_FAMILY)
            "cs" -> WorkspaceFileIconSpec("C#", AppColors.FileTypeTone.C_SHARP)
            "php" -> WorkspaceFileIconSpec("P", AppColors.FileTypeTone.PHP)
            "rb" -> WorkspaceFileIconSpec("Rb", AppColors.FileTypeTone.RUBY)
            "swift" -> WorkspaceFileIconSpec("Sw", AppColors.FileTypeTone.SWIFT)
            "dart" -> WorkspaceFileIconSpec("Da", AppColors.FileTypeTone.DART)
            "scala", "sc" -> WorkspaceFileIconSpec("Sc", AppColors.FileTypeTone.SCALA)
            "vue", "svelte" -> WorkspaceFileIconSpec("V", AppColors.FileTypeTone.WEB_FRAMEWORK)
            "html", "htm" -> WorkspaceFileIconSpec("H", AppColors.FileTypeTone.HTML)
            "xml", "xsd", "xsl", "xslt" -> WorkspaceFileIconSpec("<>", AppColors.FileTypeTone.XML)
            "svg" -> WorkspaceFileIconSpec("S", AppColors.FileTypeTone.SVG)
            "css", "scss", "sass", "less" -> WorkspaceFileIconSpec("#", AppColors.FileTypeTone.CSS)
            "json" -> WorkspaceFileIconSpec("{}", AppColors.FileTypeTone.JSON)
            "yaml", "yml" -> WorkspaceFileIconSpec("Y", AppColors.FileTypeTone.YAML)
            "toml" -> WorkspaceFileIconSpec("T", AppColors.FileTypeTone.TOML)
            "sql" -> WorkspaceFileIconSpec("DB", AppColors.FileTypeTone.SQL)
            "sh", "bash", "zsh", "fish" -> WorkspaceFileIconSpec("$", AppColors.FileTypeTone.SCRIPT)
            "md", "markdown", "rst" -> WorkspaceFileIconSpec("M", AppColors.FileTypeTone.MARKDOWN)
            "txt" -> WorkspaceFileIconSpec("T", AppColors.FileTypeTone.TEXT)
            "gradle" -> WorkspaceFileIconSpec("G", AppColors.FileTypeTone.BUILD)
            "lock" -> WorkspaceFileIconSpec("L", AppColors.FileTypeTone.LOCK)
            else -> null
        }
    }
}

@Composable
internal fun workspaceFileIcon(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
) {
    val spec = workspaceFileIconSpec(name)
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
    val fontSize = (size.value * 0.55f).coerceIn(5f, 8f).sp

    Box(
        modifier = modifier
            .size(size)
            .background(color, RoundedCornerShape(3.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = spec.label,
            color = AppColors.fileTypeBadgeContentColor(spec.tone),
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
