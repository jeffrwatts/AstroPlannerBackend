package com.jeffrwatts.astroplanner.backend.photometry

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The published photometry targets, format version 1 (`specs/photometry-v1.md`). */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PhotometryFile(
    @EncodeDefault val version: Int = 1,
    val credits: List<Credit>,
    /** Named `objects`, with `id`, `name`, `raHours`, `decDegrees` and `frameArcmin`, so the sky-image job reads it as it reads the catalog. */
    val objects: List<PhotometryTarget>,
)

@Serializable
data class Credit(val source: String, val url: String, val licence: String? = null)

@Serializable
enum class Kind {
    @SerialName("variable") VARIABLE,
    @SerialName("standard_field") STANDARD_FIELD,
}

@Serializable
enum class EpochKind {
    @SerialName("max") MAX,
    @SerialName("min") MIN,
}

@Serializable
data class PhotometryTarget(
    /** Stable lowercase id, distinct from every catalog id. */
    val id: String,
    val name: String,
    val kind: Kind,
    /** J2000; a field's centre for standard fields. */
    val raHours: Double,
    val decDegrees: Double,
    /** The field of its thumbnail and hero image, in whole arcminutes. */
    val frameArcmin: Int,
    /** AAVSO Unique Identifier; variables only. */
    val auid: String? = null,
    /** VSX's object id, for links to its VSX page; variables only. */
    val vsxOid: Long? = null,
    /** VSX's variability type, such as `DSCT`; variables only. */
    val variableType: String? = null,
    /** Brightest and faintest magnitude, in [magnitudeBand]; variables only. */
    val magnitudeBright: Double? = null,
    val magnitudeFaint: Double? = null,
    val magnitudeBand: String? = null,
    /** The ephemeris, for variables that have one: maxima or minima at [epochHjd] + n × [periodDays]. */
    val periodDays: Double? = null,
    /** Half a unit in the last digit VSX gives for the period: the drift per cycle to allow for. */
    val periodUncertaintyDays: Double? = null,
    /** Heliocentric Julian Date, as VSX publishes it. */
    val epochHjd: Double? = null,
    val epochKind: EpochKind? = null,
    /** The AAVSO chart the comparison stars come from; observers report it with their measurements. */
    val chartId: String,
    val chartFovArcmin: Int,
    val chartMagLimit: Double,
    /** Brightest first by V. For standard fields, every standard VSP lists in the chart. */
    val comparisonStars: List<ComparisonStar>,
)

@Serializable
data class ComparisonStar(
    val auid: String,
    val raHours: Double,
    val decDegrees: Double,
    /** The AAVSO chart label: V × 10, rounded (`"89"` is 8.9). */
    val label: String,
    val bands: List<Band>,
)

@Serializable
data class Band(val band: String, val mag: Double, val error: Double? = null)
