package com.jeffrwatts.astroplanner.backend.resolver

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The app's object types, written as the catalog feed writes them (`"nebula"`). */
@Serializable
enum class ObjectType {
    @SerialName("galaxy") GALAXY,
    @SerialName("nebula") NEBULA,
    @SerialName("cluster") CLUSTER,
    @SerialName("star") STAR,
    @SerialName("other") OTHER,
}

/**
 * An object found by name. Positions are J2000, in degrees. [mainId] is the identifier the source
 * prefers (`NGC 7380`, `SH 2-142`), which is not always the name that was asked for; [names] are
 * the other identifiers the source listed. [sourceType] is the source's own classification
 * (SIMBAD's `HII`, NED's `GPair`), kept so the mapping to [type] and [subType] can be checked.
 * [sizeArcmin] is the major axis where the source gives one (OpenNGC's `MajAx`); null otherwise,
 * and in answers stored before it was kept.
 */
@Serializable
data class ResolvedObject(
    val mainId: String,
    val names: List<String>,
    val raDegrees: Double,
    val decDegrees: Double,
    val type: ObjectType,
    val subType: String,
    val sourceType: String?,
    val source: String,
    val sizeArcmin: Double? = null,
)

sealed interface ResolveOutcome {
    data class Found(val obj: ResolvedObject) : ResolveOutcome

    /** The source answered and does not know the name. */
    data object NotFound : ResolveOutcome

    /** The source could not answer: down, slow, or a reply that made no sense. Worth asking again later. */
    data class Unavailable(val reason: String) : ResolveOutcome
}

/** One way of turning a name into an object. Implementations never throw for a failed lookup. */
interface NameResolver {
    val name: String
    suspend fun resolve(name: ObjectName): ResolveOutcome
}
