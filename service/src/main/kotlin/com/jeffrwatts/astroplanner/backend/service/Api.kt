package com.jeffrwatts.astroplanner.backend.service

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
)

fun ResolvedObject.toDto(catalogId: String? = null) =
    ObjectDto(mainId, names, raDegrees, decDegrees, type, subType, sourceType, source, catalogId)

@Serializable
data class ErrorResponse(val error: String)
