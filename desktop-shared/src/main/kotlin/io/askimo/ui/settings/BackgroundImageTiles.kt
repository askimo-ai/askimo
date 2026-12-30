/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.BackgroundImage
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.util.FileDialogUtils
import kotlinx.coroutines.launch
import java.io.File
import org.jetbrains.skia.Image as SkiaImage

/**
 * Decodes the image behind [image] for a tile thumbnail, or returns null when there is nothing
 * to show: no image, a missing or unreadable file, or a resource that is not bundled.
 */
internal fun loadBackgroundPainter(image: BackgroundImage?): BitmapPainter? = try {
    image?.let(::readBackgroundImageBytes)?.let { BitmapPainter(SkiaImage.makeFromEncoded(it).toComposeImageBitmap()) }
} catch (_: Exception) {
    null
}

private fun readBackgroundImageBytes(image: BackgroundImage): ByteArray? = when (image) {
    is BackgroundImage.Preset -> readBundledImage(image.resourcePath)
    is BackgroundImage.Custom -> File(image.filePath).takeIf { it.exists() }?.readBytes()
    is BackgroundImage.None -> null
}

private fun readBundledImage(resourcePath: String): ByteArray? = (
    Thread.currentThread().contextClassLoader?.getResourceAsStream(resourcePath)
        ?: BackgroundImage::class.java.getResourceAsStream("/$resourcePath")
    )?.use { it.readBytes() }

@Composable
internal fun backgroundImageOption(
    backgroundImage: BackgroundImage,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val painter = remember(backgroundImage) { loadBackgroundPainter(backgroundImage) }

    backgroundTile(selected = selected, onClick = onClick, modifier = modifier) {
        backgroundTileBackdrop(painter, imageDescription = backgroundImage.displayName)
        backgroundTileLabel(backgroundImage.displayName, overImage = painter != null)
        if (selected) backgroundSelectedBadge()
    }
}

/**
 * A tile that lets the user browse for their own image file.
 * When [current] is non-null the tile shows a preview of the chosen image;
 * clicking it opens the file picker so they can replace it.
 * A small delete button appears in the top-start corner when an image is active
 * so the user can remove it and revert to no background.
 */
@Composable
internal fun backgroundImageCustomOption(
    current: BackgroundImage.Custom?,
    selected: Boolean,
    onFilePicked: (String) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    pickImage: suspend (title: String) -> String? = FileDialogUtils::pickImagePath,
) {
    val scope = rememberCoroutineScope()
    val browseLabel = stringResource("settings.background.image.browse")
    val painter = remember(current) { loadBackgroundPainter(current) }

    backgroundTile(
        selected = selected,
        onClick = { scope.launch { pickImage(browseLabel)?.let(onFilePicked) } },
        modifier = modifier,
    ) {
        backgroundTileBackdrop(painter, imageDescription = browseLabel) {
            // No custom image yet — show a placeholder tile
            Icon(
                Icons.Default.AddPhotoAlternate,
                contentDescription = browseLabel,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
        }
        backgroundTileLabel(
            text = if (painter != null) stringResource("settings.background.image.custom") else browseLabel,
            overImage = painter != null,
        )
        if (selected) {
            backgroundSelectedBadge()
            backgroundRemoveBadge(onRemove)
        }
    }
}

@Composable
private fun backgroundTile(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier
            .size(width = 140.dp, height = 90.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .then(
                if (selected) {
                    Modifier.border(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(12.dp),
                    )
                } else {
                    Modifier
                },
            ),
        shape = RoundedCornerShape(12.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize(), content = content)
    }
}

/** The picture under a tile's label, dimmed so the label stays readable, or a plain surface when there is none. */
@Composable
private fun backgroundTileBackdrop(
    painter: BitmapPainter?,
    imageDescription: String,
    placeholder: @Composable BoxScope.() -> Unit = {},
) {
    if (painter != null) {
        Image(
            painter = painter,
            contentDescription = imageDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        // Dim overlay so label text is readable
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AppColors.imageThumbnailScrimColor()),
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
            content = placeholder,
        )
    }
}

@Composable
private fun BoxScope.backgroundTileLabel(text: String, overImage: Boolean) {
    Column(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .padding(Spacing.small),
    ) {
        Text(
            text = text,
            style = AppTextStyles.fieldLabel,
            color = if (overImage) Color.White else Color.Unspecified,
        )
    }
}

@Composable
private fun BoxScope.backgroundSelectedBadge() {
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(Spacing.extraSmall)
            .size(20.dp)
            .background(MaterialTheme.colorScheme.primary, shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.Check,
            contentDescription = "Selected",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(12.dp),
        )
    }
}

@Composable
private fun BoxScope.backgroundRemoveBadge(onRemove: () -> Unit) {
    Box(
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(Spacing.extraSmall)
            .size(20.dp)
            .background(MaterialTheme.colorScheme.error, shape = CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable { onRemove() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.Delete,
            contentDescription = "Remove custom background",
            tint = MaterialTheme.colorScheme.onError,
            modifier = Modifier.size(12.dp),
        )
    }
}
