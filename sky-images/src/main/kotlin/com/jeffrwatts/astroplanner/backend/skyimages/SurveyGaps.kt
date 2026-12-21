package com.jeffrwatts.astroplanner.backend.skyimages

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.sqrt

/**
 * The share of the image that is flat, with no noise at all. Real sky always has grain, even on an
 * empty patch; a survey with no plate there is filled with one grey level (black, or white after the
 * stretch). The image is cut into blocks of [blockPixels] square and a block counts as flat when the
 * spread of its brightness is under [flatSpread] levels. Returns null if the bytes are not an image.
 */
fun flatShare(jpeg: ByteArray, blockPixels: Int = 60, flatSpread: Double = 1.0): Double? {
    val image = ImageIO.read(ByteArrayInputStream(jpeg)) ?: return null
    val raster = image.raster
    val bands = raster.numBands
    var blocks = 0
    var flat = 0
    val pixel = IntArray(bands)
    for (top in 0..image.height - blockPixels step blockPixels) {
        for (left in 0..image.width - blockPixels step blockPixels) {
            var sum = 0.0
            var sumSquares = 0.0
            // Every other pixel in each direction: plenty for a spread, and four times faster.
            var n = 0
            for (y in top until top + blockPixels step 2) for (x in left until left + blockPixels step 2) {
                raster.getPixel(x, y, pixel)
                val v = pixel[0].toDouble()
                sum += v
                sumSquares += v * v
                n++
            }
            val mean = sum / n
            val spread = sqrt((sumSquares / n - mean * mean).coerceAtLeast(0.0))
            blocks++
            if (spread < flatSpread) flat++
        }
    }
    return if (blocks == 0) null else flat.toDouble() / blocks
}
