package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.http.URLBuilder

/** Sent with every request, so the services can see who is asking and how to reach us. */
const val USER_AGENT = "AstroPlanner (+https://github.com/jeffrwatts/AstroPlanner)"

internal const val HIPS2FITS_URL = "https://alasky.cds.unistra.fr/hips-image-services/hips2fits"
internal const val SKYVIEW_URL = "https://skyview.gsfc.nasa.gov/current/cgi/runquery.pl"

/**
 * CDS hips2fits: a gnomonic (TAN) cut-out, north up and east left, centred exactly on the position
 * written in the image's path. With [SkyImageSpec.stretch], an asinh stretch between the 0.5 % and
 * 99.99 % levels gives a dark sky and keeps bright cores such as M51's from burning out (compared on
 * M51 against hips2fits' linear default and log stretch).
 */
fun hips2fitsUrl(raDegrees: Double, decDegrees: Double, spec: SkyImageSpec = SkyImageSpec.DEFAULT): String =
    hips2fitsUrl(raDegrees, decDegrees, spec, spec.fieldDegrees.toString(), spec.pixels)

/**
 * The hero image: [frameArcmin] tall and 16/9 of that wide, at [heroSize], from [spec]'s survey.
 * hips2fits takes `fov` along the longer side, here the width.
 */
fun heroUrl(raDegrees: Double, decDegrees: Double, frameArcmin: Int, spec: SkyImageSpec = SkyImageSpec.DEFAULT): String {
    val (width, height) = heroSize(frameArcmin)
    return hips2fitsUrl(raDegrees, decDegrees, spec, "%.6f".format(java.util.Locale.ROOT, heroWidthDegrees(frameArcmin)), width, height)
}

private fun hips2fitsUrl(raDegrees: Double, decDegrees: Double, spec: SkyImageSpec, fovDegrees: String, width: Int, height: Int = width): String =
    URLBuilder(HIPS2FITS_URL).apply {
        parameters.append("hips", spec.hipsId)
        parameters.append("width", width.toString())
        parameters.append("height", height.toString())
        parameters.append("fov", fovDegrees)
        parameters.append("projection", "TAN")
        parameters.append("coordsys", "icrs")
        parameters.append("ra", formatRa(raDegrees))
        parameters.append("dec", formatDec(decDegrees))
        parameters.append("format", "jpg")
        if (spec.stretch) {
            parameters.append("stretch", "asinh")
            parameters.append("min_cut", "0.5%")
            parameters.append("max_cut", "99.99%")
        }
    }.buildString()

/**
 * NASA SkyView's DSS cut-out (greyscale), the fallback when hips2fits fails for a spec with
 * [SkyImageSpec.skyViewFallback]: the request the app makes today
 * (log scaling, so a lighter sky than hips2fits' images).
 */
fun skyViewUrl(raDegrees: Double, decDegrees: Double, spec: SkyImageSpec = SkyImageSpec.DEFAULT): String =
    "$SKYVIEW_URL?Survey=DSS&Position=${formatRa(raDegrees)},${formatDec(decDegrees)}" +
        "&coordinates=J2000&Projection=Tan&Size=${spec.fieldDegrees}.0&Pixels=${spec.pixels}" +
        "&Scaling=Log&Return=JPEG"

/** Written next to the images; the app's credits screen shows the same text. */
val ATTRIBUTION = """
    Sky images: Digitized Sky Survey (DSS).
    The Digitized Sky Surveys were produced at the Space Telescope Science Institute under U.S.
    Government grant NAG W-2166. The images of these surveys are based on photographic data obtained
    using the Oschin Schmidt Telescope on Palomar Mountain and the UK Schmidt Telescope. The plates
    were processed into the present compressed digital form with the permission of these institutions.
    Plate copyrights: POSS-I (c) AURA; POSS-II (c) California Institute of Technology; southern
    second-epoch survey (c) Anglo-Australian Observatory Board; UK Schmidt (c) STFC/ROE.
    DSS data and derived products are licensed CC BY-NC-SA 4.0
    (https://archive.stsci.edu/dss/copyright.html); these processed images are offered under the
    same licence, for non-commercial use.
    Cut-outs made with hips2fits, a service provided by CDS, Strasbourg
    (https://alasky.cds.unistra.fr/hips-image-services/hips2fits), and NASA's SkyView facility
    (https://skyview.gsfc.nasa.gov), located at NASA Goddard Space Flight Center.
""".trimIndent()
