package com.jeffrwatts.astroplanner.backend.skyimages

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.random.Random

/**
 * A grey JPEG of noisy "sky", big enough to pass the size check, with the top [blankShare] of its
 * rows painted one flat level, as where a survey has no plate.
 */
fun skyJpeg(side: Int = 1200, blankShare: Double = 0.0, height: Int = side): ByteArray {
    val random = Random(1)
    val image = BufferedImage(side, height, BufferedImage.TYPE_BYTE_GRAY)
    val blankRows = (height * blankShare).toInt()
    for (y in 0 until height) for (x in 0 until side) {
        val level = if (y < blankRows) 0 else 40 + random.nextInt(60)
        image.raster.setSample(x, y, 0, level)
    }
    return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
}
