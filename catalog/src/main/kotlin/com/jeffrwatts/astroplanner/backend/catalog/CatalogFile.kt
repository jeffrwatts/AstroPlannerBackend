package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.Framing
import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** The published catalog, format version 2 (`specs/catalog-v2.md`). */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CatalogFile(
    /** Always written, so readers can check it. */
    @EncodeDefault val version: Int = 2,
    val credits: List<Credit>,
    val objects: List<CatalogObject>,
)

@Serializable
data class Credit(val source: String, val url: String, val licence: String? = null)

@Serializable
data class CatalogObject(
    /** Stable lowercase id: the key of its best designation (`m42`, `ngc188`, `sh2-101`, `b72`). */
    val id: String,
    /** The name shown in the list: `names.csv`'s, else the source's common name, else the best designation. */
    val name: String,
    /** Catalog designations in the usual written form (`M 42`, `NGC 1976`, `Sh2-281`, `C 9`), best first. */
    val designations: List<String>,
    /** Other common names, besides [name]. */
    val aliases: List<String> = emptyList(),
    /** Catalogs it belongs to, from [CatalogCode]. */
    val catalogs: List<String>,
    val raHours: Double,
    val decDegrees: Double,
    val type: ObjectType,
    val subType: String,
    /** Angular size in arcminutes, where a reliable source gives one. */
    val sizeArcmin: Size? = null,
    /** The square field, in whole arcminutes, of its thumbnail and hero image ([Framing]). */
    val frameArcmin: Int,
)

/** Major axis, and minor axis when the source gives one (round objects have only a diameter). */
@Serializable
data class Size(val major: Double, val minor: Double? = null)

/** The catalogs an object can be listed under, keyed by designation prefix. */
object CatalogCode {
    private val BY_PREFIX = mapOf(
        "m" to "messier", "c" to "caldwell", "sh2-" to "sharpless",
        "abell" to "abell", "aco" to "abell", "b" to "barnard", "ldn" to "ldn", "vdb" to "vdb", "arp" to "arp",
    )
    private val PREFIX = Regex("""^(sh2-|[a-z]+)\d""")

    /** The catalog [designationKey] belongs to, or null for ones not offered as a filter (PGC, LBN, …). */
    fun of(designationKey: String): String? = PREFIX.find(designationKey)?.groupValues?.get(1)?.let(BY_PREFIX::get)
}
