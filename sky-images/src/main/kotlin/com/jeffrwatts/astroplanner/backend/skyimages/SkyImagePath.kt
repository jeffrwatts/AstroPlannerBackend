package com.jeffrwatts.astroplanner.backend.skyimages

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * How an image is made. The survey and field size are part of every image's path, so changing
 * either gives new URLs rather than overwriting images that phones have already cached.
 */
data class SkyImageSpec(
    val surveyPath: String = "dss2red",
    val hipsId: String = "CDS/P/DSS2/red",
    val fieldDegrees: Int = 5,
    val pixels: Int = 3000,
)

/**
 * An image's path in the bucket, such as `dss2red/5deg/202.4696_47.1952.jpg`: J2000 right
 * ascension and declination in degrees, written as `specs/sky-images.md` defines. The app builds
 * the same path, so the two must follow that rule exactly.
 */
fun skyImagePath(raDegrees: Double, decDegrees: Double, spec: SkyImageSpec = SkyImageSpec()): String =
    "${spec.surveyPath}/${spec.fieldDegrees}deg/${formatRa(raDegrees)}_${formatDec(decDegrees)}.jpg"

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
