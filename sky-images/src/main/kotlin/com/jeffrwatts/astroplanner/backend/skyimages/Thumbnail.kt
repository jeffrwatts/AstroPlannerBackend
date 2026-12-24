package com.jeffrwatts.astroplanner.backend.skyimages

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.max

/**
 * [jpeg] shrunk to [pixels] on its longer side, as a JPEG at [quality]. Halved in steps before the
 * last resize, so stars stay round and sharp rather than aliasing as one big bilinear step would.
 * Returns null if [jpeg] is not an image.
 */
fun shrinkJpeg(jpeg: ByteArray, pixels: Int, quality: Float = 0.88f): ByteArray? {
    var image = ImageIO.read(ByteArrayInputStream(jpeg)) ?: return null
    image = toRgb(image)
    while (max(image.width, image.height) / 2 >= pixels) image = resize(image, image.width / 2, image.height / 2)
    val scale = pixels.toDouble() / max(image.width, image.height)
    if (scale < 1.0) image = resize(image, (image.width * scale).toInt().coerceAtLeast(1), (image.height * scale).toInt().coerceAtLeast(1))

    val writer = ImageIO.getImageWritersByFormatName("jpg").next()
    val out = ByteArrayOutputStream()
    ImageIO.createImageOutputStream(out).use { stream ->
        writer.output = stream
        val params = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality
        }
        writer.write(null, IIOImage(image, null, null), params)
        writer.dispose()
    }
    return out.toByteArray()
}

private fun toRgb(image: BufferedImage): BufferedImage =
    if (image.type == BufferedImage.TYPE_INT_RGB) image else resize(image, image.width, image.height)

private fun resize(image: BufferedImage, width: Int, height: Int): BufferedImage {
    val out = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    out.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        drawImage(image, 0, 0, width, height, null)
        dispose()
    }
    return out
}
