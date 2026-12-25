package com.jeffrwatts.astroplanner.backend.photometry

import java.io.File

enum class TargetKind(val code: String) {
    /** A variable star: position, type, period and epoch come from VSX. */
    VARIABLE("variable"),

    /** A field of photometric standards (Landolt) for transformation coefficients; its position is given. */
    STANDARD_FIELD("standard_field"),
    ;

    companion object {
        fun of(code: String) = entries.singleOrNull { it.code == code } ?: error("Unknown kind '$code'")
    }
}

/** One line of `data/targets.csv`. */
data class TargetInput(
    val id: String,
    val name: String,
    val kind: TargetKind,
    /** The name VSX knows the star by; variables only. */
    val vsxName: String?,
    /** Standard fields only: the field's centre, J2000. */
    val raDegrees: Double?,
    val decDegrees: Double?,
    /** The AAVSO VSP chart the comparison stars come from: width in arcminutes and faintest magnitude. */
    val chartFovArcmin: Int,
    val chartMagLimit: Double,
    /** The field of the thumbnail and hero image, in arcminutes. */
    val frameArcmin: Int,
) {
    init {
        require(ID.matches(id)) { "Bad id '$id': lowercase letters and digits only" }
        when (kind) {
            TargetKind.VARIABLE -> require(!vsxName.isNullOrBlank()) { "$id: a variable needs its VSX name" }
            TargetKind.STANDARD_FIELD -> require(raDegrees != null && decDegrees != null) { "$id: a standard field needs its centre" }
        }
    }

    companion object {
        private val ID = Regex("[a-z0-9]+")

        fun read(file: File): List<TargetInput> = file.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val f = line.split(';').map { it.trim() }
                require(f.size == 9) { "targets.csv: expected 9 fields in '$line'" }
                TargetInput(
                    id = f[0], name = f[1], kind = TargetKind.of(f[2]), vsxName = f[3].ifEmpty { null },
                    raDegrees = f[4].toDoubleOrNull(), decDegrees = f[5].toDoubleOrNull(),
                    chartFovArcmin = f[6].toInt(), chartMagLimit = f[7].toDouble(), frameArcmin = f[8].toInt(),
                )
            }
            .also { targets ->
                val repeated = targets.groupBy { it.id }.filterValues { it.size > 1 }.keys
                require(repeated.isEmpty()) { "targets.csv repeats ids: ${repeated.joinToString()}" }
            }
    }
}
