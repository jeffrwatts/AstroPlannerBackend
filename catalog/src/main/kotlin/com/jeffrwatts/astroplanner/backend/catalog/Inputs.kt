package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.Framing
import java.io.File

/** One row of `messier.csv`, `caldwell.csv` or `selections.csv`. */
data class ListEntry(
    /** The catalog the list adds (`messier`, `caldwell`, `sharpless`, …, or `other`). */
    val catalog: String,
    /** Designations, the first looked up; for Messier and Caldwell rows the M or C number comes first. */
    val designations: List<String>,
)

/** One row of `names.csv`: an object, by any of its designations, and the name to show for it. */
data class NameOverride(val designation: String, val name: String)

/** A size in arcminutes for an object, by any one of its designations. */
data class SizeOverride(val designation: String, val size: Size)

/** A thumbnail and hero frame in whole arcminutes for an object, by any one of its designations. */
data class FrameOverride(val designation: String, val frameArcmin: Int)

/** A corrected sub-type for an object, by any one of its designations; the type follows from it. */
data class TypeOverride(val designation: String, val subType: String)

/**
 * One row of `groups.csv`: a target framing several catalog objects in one shot, listed as an
 * object of its own because imagers know it by that name (the Leo Triplet).
 */
data class GroupEntry(
    /** Its id; it must not be the key of any designation. */
    val id: String,
    val name: String,
    val raHours: Double,
    val decDegrees: Double,
    /** One of [TypeOverrides.SUB_TYPES]; the type follows from it. */
    val subType: String,
    /** The square field of its thumbnail and hero image, in whole arcminutes. */
    val frameArcmin: Int,
    /** Designations of the catalog objects it shows; each must be in the catalog. */
    val members: List<String>,
    /** Other names it goes by. */
    val aliases: List<String>,
)

object Inputs {
    /** `messier.csv` and `caldwell.csv`: `number;designations`. The M or C number is added as the first designation. */
    fun numbered(file: File, catalog: String, prefix: String): List<ListEntry> = csvRows(file).map { row ->
        ListEntry(catalog, listOf("$prefix ${row[0]}") + split(row.getOrElse(1) { "" }))
    }

    /** `selections.csv`: `catalog;designations`. */
    fun selections(file: File): List<ListEntry> = csvRows(file).map { row ->
        ListEntry(row[0], split(row.getOrElse(1) { "" }))
    }

    /** `names.csv`: `designation;name`. */
    fun names(file: File): List<NameOverride> = csvRows(file).map { row ->
        require(row.size == 2 && row.all { it.isNotEmpty() }) { "names.csv: expected `designation;name`, got ${row.joinToString(";")}" }
        NameOverride(row[0], row[1])
    }

    fun sizes(file: File): List<SizeOverride> = csvRows(file).map { row ->
        val major = row.getOrNull(1)?.toDoubleOrNull()
        val minor = row.getOrNull(2)?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
        require(row.size in 2..3 && row[0].isNotEmpty() && major != null && major > 0 && (row.size == 2 || row[2].isEmpty() || minor != null)) {
            "sizes.csv: expected `designation;major[;minor]` in arcminutes, got ${row.joinToString(";")}"
        }
        SizeOverride(row[0], Size(major, minor))
    }

    /** `frames.csv`: `designation;frame` in whole arcminutes. */
    fun frames(file: File): List<FrameOverride> = csvRows(file).map { row ->
        val frame = row.getOrNull(1)?.toIntOrNull()
        require(row.size == 2 && row[0].isNotEmpty() && frame != null && frame in Framing.MIN_ARCMIN..Framing.MAX_ARCMIN) {
            "frames.csv: expected `designation;frame` in whole arcminutes, ${Framing.MIN_ARCMIN}–${Framing.MAX_ARCMIN}, got ${row.joinToString(";")}"
        }
        FrameOverride(row[0], frame)
    }

    /** `types.csv`: `designation;subType`, the sub-type one of [TypeOverrides.SUB_TYPES]. */
    fun types(file: File): List<TypeOverride> = csvRows(file).map { row ->
        require(row.size == 2 && row[0].isNotEmpty() && row[1] in TypeOverrides.SUB_TYPES) {
            "types.csv: expected `designation;subType` with a sub-type of ${TypeOverrides.SUB_TYPES.keys.joinToString()}, got ${row.joinToString(";")}"
        }
        TypeOverride(row[0], row[1])
    }

    /** `groups.csv`: `id;name;raHours;decDegrees;subType;frame;members[;aliases]`. */
    fun groups(file: File): List<GroupEntry> = csvRows(file).map { row ->
        val ra = row.getOrNull(2)?.toDoubleOrNull()
        val dec = row.getOrNull(3)?.toDoubleOrNull()
        val frame = row.getOrNull(5)?.toIntOrNull()
        require(
            row.size in 7..8 && row[0].matches(Regex("[a-z0-9]+")) && row[1].isNotEmpty() &&
                ra != null && ra >= 0.0 && ra < 24.0 && dec != null && dec in -90.0..90.0 &&
                row[4] in TypeOverrides.SUB_TYPES && frame != null && frame in Framing.MIN_ARCMIN..Framing.MAX_ARCMIN &&
                split(row[6]).size >= 2,
        ) {
            "groups.csv: expected `id;name;raHours;decDegrees;subType;frame;members[;aliases]` with a lowercase id, " +
                "a sub-type of ${TypeOverrides.SUB_TYPES.keys.joinToString()}, a frame of ${Framing.MIN_ARCMIN}–${Framing.MAX_ARCMIN}′ " +
                "and at least two members, got ${row.joinToString(";")}"
        }
        GroupEntry(row[0], row[1], ra, dec, row[4], frame, split(row[6]), split(row.getOrElse(7) { "" }))
    }

    private fun split(designations: String) = designations.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun csvRows(file: File): List<List<String>> = file.readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line -> line.split(';').map { it.trim() } }
}
