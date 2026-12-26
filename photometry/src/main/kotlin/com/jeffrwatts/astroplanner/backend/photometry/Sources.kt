package com.jeffrwatts.astroplanner.backend.photometry

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URLEncoder

/** A variable star's row in VSX (`B/vsx/vsx` on VizieR), as the cache keeps it. */
data class VsxRow(
    val oid: Long,
    val name: String,
    val type: String,
    /** As VSX prints it, so its precision can be read; VizieR pads it with zeros. */
    val periodText: String,
    /** Heliocentric Julian Date of a maximum or minimum, as VSX publishes it. */
    val epochHjd: Double?,
    val magnitudeBright: Double?,
    val bandBright: String,
    /** The faint end, or the amplitude when [faintIsAmplitude]. */
    val magnitudeFaint: Double?,
    val faintIsAmplitude: Boolean,
    val bandFaint: String,
    val raDegrees: Double,
    val decDegrees: Double,
) {
    val periodDays: Double? get() = periodText.toDoubleOrNull()?.takeIf { it > 0 }

    companion object {
        const val COLUMNS = "OID,Name,Type,Period,Epoch,max,n_max,f_min,min,n_min,RAJ2000,DEJ2000"

        fun query(mirror: String, name: String) =
            "$mirror/viz-bin/asu-tsv?-source=B/vsx/vsx&-out=$COLUMNS&Name==${URLEncoder.encode(name, Charsets.UTF_8).replace("+", "%20")}"

        /** VizieR's TSV: `#` comments, a header, a units line and a dashes line, then exactly one row. */
        fun parse(text: String, source: String): VsxRow {
            val lines = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }
            require(lines.size == 4) { "$source: expected one VSX row, found ${lines.size - 3}" }
            val header = lines[0].split('\t').map { it.trim() }
            val v = header.zip(lines[3].split('\t').map { it.trim() }).toMap()
            return VsxRow(
                oid = v.getValue("OID").toLong(),
                name = v.getValue("Name"),
                type = v.getValue("Type"),
                periodText = v.getValue("Period"),
                epochHjd = v.getValue("Epoch").toDoubleOrNull(),
                magnitudeBright = v.getValue("max").toDoubleOrNull(),
                bandBright = v.getValue("n_max"),
                magnitudeFaint = v.getValue("min").toDoubleOrNull(),
                faintIsAmplitude = v.getValue("f_min") == "(",
                bandFaint = v.getValue("n_min"),
                raDegrees = v.getValue("RAJ2000").toDouble(),
                decDegrees = v.getValue("DEJ2000").toDouble(),
            )
        }
    }
}

/** An AAVSO Variable Star Plotter chart in JSON, as the cache keeps it. */
@Serializable
data class VspChart(
    val chartid: String,
    val auid: String? = null,
    val star: String? = null,
    val ra: String? = null,
    val dec: String? = null,
    val fov: Double,
    val maglimit: Double,
    val special: String? = null,
    val photometry: List<VspStar>,
) {
    companion object {
        const val BASE = "https://apps.aavso.org/vsp/api/chart/"
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): VspChart = json.decodeFromString(serializer(), text)

        /** The chart a target's comparison stars come from: by name for a variable, the standards around a field's centre otherwise. */
        fun url(target: TargetInput): String = when (target.kind) {
            TargetKind.VARIABLE ->
                "$BASE?star=${URLEncoder.encode(target.vsxName, Charsets.UTF_8)}&fov=${target.chartFovArcmin}&maglimit=${target.chartMagLimit}&format=json"
            TargetKind.STANDARD_FIELD ->
                "$BASE?ra=${target.raDegrees}&dec=${target.decDegrees}&fov=${target.chartFovArcmin}&maglimit=${target.chartMagLimit}&special=std_field&format=json"
        }
    }
}

@Serializable
data class VspStar(
    val auid: String,
    /** Sexagesimal: hours for right ascension, degrees for declination. */
    val ra: String,
    val dec: String,
    /** The chart label: V magnitude × 10, rounded, as printed on AAVSO charts. */
    val label: String,
    val bands: List<VspBand> = emptyList(),
)

@Serializable
data class VspBand(val band: String, val mag: Double, val error: Double? = null)

/** `HH:MM:SS.ss` or `±DD:MM:SS.s` to decimal hours or degrees. */
fun sexagesimal(text: String): Double {
    val negative = text.trim().startsWith("-")
    val parts = text.trim().removePrefix("-").removePrefix("+").split(':').map { it.toDouble() }
    val value = parts[0] + parts.getOrElse(1) { 0.0 } / 60 + parts.getOrElse(2) { 0.0 } / 3600
    return if (negative) -value else value
}

/** The committed caches, one file per target and source. */
class PhotometryCache(private val dir: File) {
    fun vsxFile(id: String) = File(File(dir, "vsx"), "$id.tsv")
    fun vspFile(id: String) = File(File(dir, "vsp"), "$id.json")

    /** The day (UTC) the chart in [vspFile] came from VSP, which its JSON doesn't say. */
    fun fetchedFile(id: String) = File(File(dir, "vsp"), "$id.fetched")

    fun fetchedAt(id: String): String {
        val file = fetchedFile(id)
        require(file.exists()) { "Missing ${file.path}; run `refresh $id`." }
        return file.readText().trim()
    }

    fun vsx(id: String): VsxRow {
        val file = vsxFile(id)
        require(file.exists()) { "Missing ${file.path}; run the job with `fetch` first." }
        return VsxRow.parse(file.readText(), file.path)
    }

    fun vsp(id: String): VspChart {
        val file = vspFile(id)
        require(file.exists()) { "Missing ${file.path}; run the job with `fetch` first." }
        return VspChart.parse(file.readText())
    }
}
