/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import coil3.Image
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.request.Options
import coil3.svg.Svg
import com.github.weisj.jsvg.SVGDocument
import com.github.weisj.jsvg.parser.DomDocument
import com.github.weisj.jsvg.parser.LoaderContext
import com.github.weisj.jsvg.parser.SVGLoader
import com.github.weisj.jsvg.parser.resources.RenderableResource
import com.github.weisj.jsvg.parser.resources.ResourceLoader
import com.github.weisj.jsvg.parser.resources.ResourceSupplier
import com.github.weisj.jsvg.parser.resources.impl.SVGResource
import com.github.weisj.jsvg.parser.resources.impl.SynchronousResourceLoader
import com.github.weisj.jsvg.parser.resources.impl.ValueResourceSupplier
import okio.BufferedSource
import org.jetbrains.skia.Bitmap
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.Base64
import javax.imageio.ImageIO
import com.github.weisj.jsvg.view.ViewBox as JsvgViewBox
import org.jetbrains.skia.Image as SkiaImage

@OptIn(ExperimentalCoilApi::class)
internal object JsvgSvgParser : Svg.Parser {
    override fun parse(source: BufferedSource): Svg {
        val document = loadJsvgDocument(source.readByteArray()) ?: error("Unable to parse SVG")
        return JsvgSvg(document)
    }
}

// JSVG keeps non-thread-safe static caches (e.g. FontResolver), while Coil decodes images in parallel.
private val JSVG_LOCK = Any()

private val jsvgLoaderContext: LoaderContext = LoaderContext.builder()
    .resourceLoader(EmbeddedSvgResourceLoader)
    .build()

internal fun loadJsvgDocument(svg: ByteArray): SVGDocument? {
    val source = preprocessSvgForJsvg(svg)
    return synchronized(JSVG_LOCK) {
        SVGLoader().load(ByteArrayInputStream(source), null, jsvgLoaderContext)
    }
}

/** Adds support for `data:image/svg+xml` images, such as logos embedded in shields.io badges. */
private object EmbeddedSvgResourceLoader : ResourceLoader {
    private val fallback = SynchronousResourceLoader()

    override fun loadImage(document: DomDocument, uri: URI): ResourceSupplier<RenderableResource> {
        val svgBytes = decodeSvgDataUri(uri) ?: return fallback.loadImage(document, uri)
        val nested = SVGLoader().load(ByteArrayInputStream(preprocessSvgForJsvg(svgBytes)), null, document.loaderContext())
            ?: throw IOException("Unable to parse embedded SVG image")
        return ValueResourceSupplier(SVGResource(nested))
    }
}

internal fun decodeSvgDataUri(uri: URI): ByteArray? {
    if (!uri.scheme.equals("data", ignoreCase = true)) return null
    val content = uri.schemeSpecificPart ?: return null
    val separator = content.indexOf(',')
    if (separator < 0) return null

    val parameters = content.substring(0, separator).split(';').map { it.trim().lowercase() }
    if (parameters.firstOrNull() != "image/svg+xml") return null

    val payload = content.substring(separator + 1)
    return if ("base64" in parameters.drop(1)) {
        try {
            Base64.getMimeDecoder().decode(payload)
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid base64 SVG data URI", e)
        }
    } else {
        payload.toByteArray(Charsets.UTF_8)
    }
}

@OptIn(ExperimentalCoilApi::class)
private class JsvgSvg(
    private val document: SVGDocument,
) : Svg {
    private val intrinsicSize = document.size()

    override var viewBox: Svg.ViewBox? = document.viewBox()?.let {
        Svg.ViewBox(it.x, it.y, it.x + it.width, it.y + it.height)
    }

    override val width: Float = intrinsicSize.width
    override val height: Float = intrinsicSize.height

    override fun width(value: String) = Unit

    override fun height(value: String) = Unit

    override fun options(options: Options) = Unit

    override fun asImage(width: Int, height: Int): Image {
        val raster = renderJsvgDocument(document, width, height)
        val png = ByteArrayOutputStream().use { output ->
            check(ImageIO.write(raster, "png", output)) { "PNG encoder is unavailable" }
            output.toByteArray()
        }

        val skiaImage = SkiaImage.makeFromEncoded(png)
        return try {
            Bitmap.makeFromImage(skiaImage).apply { setImmutable() }.asImage()
        } finally {
            skiaImage.close()
        }
    }
}

internal fun renderJsvgDocument(
    document: SVGDocument,
    width: Int,
    height: Int,
): BufferedImage {
    val rasterWidth = width.coerceAtLeast(1)
    val rasterHeight = height.coerceAtLeast(1)
    val image = BufferedImage(rasterWidth, rasterHeight, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        synchronized(JSVG_LOCK) {
            document.render(null, graphics, JsvgViewBox(0f, 0f, rasterWidth.toFloat(), rasterHeight.toFloat()))
        }
    } finally {
        graphics.dispose()
    }
    return image
}
