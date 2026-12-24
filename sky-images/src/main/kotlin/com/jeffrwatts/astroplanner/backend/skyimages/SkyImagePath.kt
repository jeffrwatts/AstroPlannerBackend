package com.jeffrwatts.astroplanner.backend.skyimages

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * How an image is made. The survey and field size are part of every image's path, so changing
 * either gives new URLs rather than overwriting images that phones have already cached.
 *
 * [stretch] asks hips2fits for an asinh stretch: it darkens the sky of a greyscale survey, but on a
 * colour survey it brightens the joins between plates into visible rectangles, so colour goes
 * without. [skyViewFallback] retries at NASA SkyView, whose DSS is greyscale, so only a greyscale
 * spec may use it.
 */
data class SkyImageSpec(
    val surveyPath: String,
    val hipsId: String,
    val fieldDegrees: Int = 5,
    val pixels: Int = 3000,
    val stretch: Boolean = false,
    val skyViewFallback: Boolean = false,
) {
    companion object {
        /** DSS2 colour, the images the app shows: 5° fields, for long focal lengths. */
        val DSS2_COLOR = SkyImageSpec(surveyPath = "dss2color", hipsId = "CDS/P/DSS2/color")

        /**
         * DSS2 colour 10° fields, for short focal lengths: a frame whose diagonal does not fit 5°
         * still turns freely, with room to move it. The same 3000 pixels, 12″ each, still finer than
         * a phone shows such a frame.
         */
        val DSS2_COLOR_WIDE = DSS2_COLOR.copy(fieldDegrees = 10)

        /** DSS2 red plates (greyscale), the first images made; still in the bucket. */
        val DSS2_RED = SkyImageSpec(surveyPath = "dss2red", hipsId = "CDS/P/DSS2/red", stretch = true, skyViewFallback = true)

        val DEFAULT = DSS2_COLOR
    }
}

/**
 * An image's path in the bucket, such as `dss2color/5deg/202.4696_47.1952.jpg`: J2000 right
 * ascension and declination in degrees, written as `specs/sky-images.md` defines. The app builds
 * the same path, so the two must follow that rule exactly.
 */
fun skyImagePath(raDegrees: Double, decDegrees: Double, spec: SkyImageSpec = SkyImageSpec.DEFAULT): String =
    "${spec.surveyPath}/${spec.fieldDegrees}deg/${formatRa(raDegrees)}_${formatDec(decDegrees)}.jpg"

/**
 * The two framed images made for each object: the details screen's hero, 16:9 at most
 * [width] × [height], and the list's square thumbnail, at most [width] square.
 */
enum class FramedImage(val folder: String, val width: Int, val height: Int) {
    HERO("hero", 1200, 675),
    THUMB("thumb", 400, 400),
}

/**
 * The finest scale a hero is made at, in arcseconds per pixel. DSS holds no more detail than this, and
 * finer cut-outs are so smooth that their sky reads as flat (missing plates) to [flatShare]: a 3′ frame
 * at 1200 pixels (0.15″) did, at 0.4″ it did not. So small frames get fewer pixels.
 */
const val FINEST_ARCSEC_PER_PIXEL = 0.4

/**
 * The hero's size in pixels for [frameArcmin]. The frame is its height, so the object fits whatever
 * its angle, and the width is 16/9 of it; [FramedImage.HERO]'s size, or proportionally fewer pixels
 * for frames under about 5′.
 */
fun heroSize(frameArcmin: Int): Pair<Int, Int> {
    val height = minOf(FramedImage.HERO.height, (frameArcmin * 60 / FINEST_ARCSEC_PER_PIXEL).toInt())
    return (height * 16 + 8) / 9 to height
}

/** The hero's field across its width, in degrees: 16/9 of the frame. */
fun heroWidthDegrees(frameArcmin: Int): Double = frameArcmin * 16.0 / 9.0 / 60.0

/**
 * A framed image's path, such as `dss2color/hero/24arcmin/202.4696_47.1952.jpg`: the survey, the
 * kind, the catalog's `frameArcmin`, then the position written as for [skyImagePath]. The frame is
 * part of the path, so a corrected size gives a new image rather than replacing one phones cached.
 */
fun framedImagePath(
    raDegrees: Double,
    decDegrees: Double,
    frameArcmin: Int,
    image: FramedImage,
    spec: SkyImageSpec = SkyImageSpec.DEFAULT,
): String {
    require(frameArcmin > 0) { "Frame must be positive" }
    return "${spec.surveyPath}/${image.folder}/${frameArcmin}arcmin/${formatRa(raDegrees)}_${formatDec(decDegrees)}.jpg"
}

/** Right ascension in [0, 360), four decimals; a value that rounds to 360 is written as 0. */
fun formatRa(raDegrees: Double): String {
    require(raDegrees.isFinite()) { "Right ascension must be finite" }
    // Wrapped only when outside the range, so an in-range value is rounded exactly as given.
    val wrapped = if (raDegrees >= 0.0 && raDegrees < 360.0) raDegrees else ((raDegrees % 360.0) + 360.0) % 360.0
    val text = fixed4(wrapped)
    return if (text == "360.0000") "0.0000" else text
}

/** Declination in [-90, 90], four decimals. */
fun formatDec(decDegrees: Double): String {
    require(decDegrees in -90.0..90.0) { "Declination must be within ±90°" }
    return fixed4(decDegrees)
}

/**
 * Four decimals, rounded half away from zero, "." as the decimal point, and no minus sign on a
 * value that rounds to zero. The same rule as the app's `formatDecimal(value, 4)`.
 */
internal fun fixed4(value: Double): String {
    val scaled = (abs(value) * 10_000).roundToLong()
    val digits = "${scaled / 10_000}.${(scaled % 10_000).toString().padStart(4, '0')}"
    return if (value < 0 && scaled != 0L) "-$digits" else digits
}
