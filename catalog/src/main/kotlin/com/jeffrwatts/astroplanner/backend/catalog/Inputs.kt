package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One row of `messier.csv`, `caldwell.csv` or `selections.csv`. */
data class ListEntry(
    /** The catalog the list adds (`messier`, `caldwell`, `sharpless`, …). */
    val catalog: String,
    /** Designations, the first looked up; for Messier and Caldwell rows the M or C number comes first. */
    val designations: List<String>,
    /** A name to show instead of the source's common name. */
    val name: String?,
)

/** An AstroPlanner Pick: one entry of AstroPlannerData's `mobile/dso.json`, the hand-curated list. */
@Serializable
data class Pick(
    val displayName: String,
    val objectId: String,
    /** Hours. */
    val ra: Double,
    val dec: Double,
    val type: String,
    val subType: String,
    val constellation: String? = null,
)

object Inputs {
    private val json = Json { ignoreUnknownKeys = true }

    fun picks(file: File): List<Pick> = json.decodeFromString(file.readText())

    /** `messier.csv` and `caldwell.csv`: `number;designations;name`. The M or C number is added as the first designation. */
    fun numbered(file: File, catalog: String, prefix: String): List<ListEntry> = csvRows(file).map { (number, designations, name) ->
        ListEntry(catalog, listOf("$prefix $number") + split(designations), name.ifBlank { null })
    }

    /** `selections.csv`: `catalog;designations;name`. */
    fun selections(file: File): List<ListEntry> = csvRows(file).map { (catalog, designations, name) ->
        ListEntry(catalog, split(designations), name.ifBlank { null })
    }

    /** `picks-split.csv`: `pick id;designations;name`, one row per member object, grouped by Pick. */
    fun splits(file: File): Map<String, List<ListEntry>> = csvRows(file).groupBy({ it[0] }) { (_, designations, name) ->
        ListEntry("picks", split(designations), name.ifBlank { null })
    }

    /** The app's object types, as the Picks feed writes them. */
    fun objectType(feedType: String): ObjectType =
        ObjectType.entries.firstOrNull { it.name.equals(feedType, ignoreCase = true) } ?: ObjectType.OTHER

    private fun split(designations: String) = designations.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun csvRows(file: File): List<List<String>> = file.readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line -> line.split(';').map { it.trim() }.let { it + List(3 - it.size.coerceAtMost(3)) { "" } } }
}
