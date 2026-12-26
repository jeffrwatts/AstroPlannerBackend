package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.resolver.Framing
import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import com.jeffrwatts.astroplanner.backend.resolver.ResolvedObject
import kotlinx.serialization.Serializable

/** The reply of `GET /v1/objects/resolve` (specs/openapi.yaml). */
@Serializable
data class ResolveResponse(
    val status: Status,
    val obj: ObjectDto? = null,
    /** True when answered from our cache or catalog without asking an outside service. */
    val cached: Boolean = false,
    val message: String? = null,
) {
    @Serializable
    enum class Status { found, notFound, unavailable }
}

@Serializable
data class ObjectDto(
    val mainId: String,
    val names: List<String>,
    val raDegrees: Double,
    val decDegrees: Double,
    val type: ObjectType,
    val subType: String,
    val sourceType: String?,
    val source: String,
    /** Set when the object is in the app's catalog: the catalog's ID, so the app can open it. */
    val catalogId: String? = null,
    /** The major axis, where the source gives one (ADR 0006). */
    val sizeArcmin: Double? = null,
    /** The square field of its thumbnail and hero, by the catalog's rule ([Framing]); the app builds the image paths from it. */
    val frameArcmin: Int,
)

fun ResolvedObject.toDto(catalogId: String? = null) =
    ObjectDto(mainId, names, raDegrees, decDegrees, type, subType, sourceType, source, catalogId, sizeArcmin, frameArcmin())

/** The object's frame by the catalog's rule, so a looked-up object is framed as a catalog one would be. */
fun ResolvedObject.frameArcmin(): Int = Framing.frameArcmin(sizeArcmin, type, subType)

@Serializable
data class ErrorResponse(val error: String)
