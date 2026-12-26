package com.jeffrwatts.astroplanner.backend.photometry

import java.io.File

/** One line of `data/fields.csv`: a field of photometric standards (Landolt), for transformation coefficients. */
data class FieldInput(
    val id: String,
    val name: String,
    /** The field's centre, J2000. */
    val raDegrees: Double,
    val decDegrees: Double,
    /** The AAVSO VSP chart the standards come from: width in arcminutes and faintest magnitude. */
    val chartFovArcmin: Int,
    val chartMagLimit: Double,
    /** The field of the thumbnail and hero image, in arcminutes. */
    val frameArcmin: Int,
) {
    init {
        require(ID.matches(id)) { "Bad id '$id': lowercase letters and digits only" }
    }

    companion object {
        private val ID = Regex("[a-z0-9]+")

        fun read(file: File): List<FieldInput> = file.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val f = line.split(';').map { it.trim() }
                require(f.size == 7) { "fields.csv: expected 7 fields in '$line'" }
                FieldInput(
                    id = f[0], name = f[1], raDegrees = f[2].toDouble(), decDegrees = f[3].toDouble(),
                    chartFovArcmin = f[4].toInt(), chartMagLimit = f[5].toDouble(), frameArcmin = f[6].toInt(),
                )
            }
            .also { fields ->
                val repeated = fields.groupBy { it.id }.filterValues { it.size > 1 }.keys
                require(repeated.isEmpty()) { "fields.csv repeats ids: ${repeated.joinToString()}" }
            }
    }
}
