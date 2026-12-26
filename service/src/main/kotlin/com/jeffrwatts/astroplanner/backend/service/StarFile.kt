package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.photometry.ComparisonStar
import com.jeffrwatts.astroplanner.backend.photometry.Credit
import com.jeffrwatts.astroplanner.backend.photometry.PhotometryTarget
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** A prepared star, format version 1 (specs/photometry-stars-v1.md). */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class StarFile(
    @EncodeDefault val version: Int = 1,
    /** The day its comparison stars last came from VSP (ISO date, UTC). */
    val fetchedAt: String,
    val credits: List<Credit>,
    /** As a target in `photometry/v1/targets.json`, with the list's `vsx<oid>` id. */
    val star: PhotometryTarget,
)

/** The task's body: which star to prepare. */
@Serializable
data class PrepareRequest(val id: String)

/** What the lookup service answers while a star is being prepared. */
@Serializable
data class PreparingResponse(val status: String = "preparing", val retryAfterSeconds: Int)

/** Where a star's files live in the bucket. */
object StarPaths {
    private val ID = Regex("^vsx[1-9][0-9]{0,9}$")

    fun isStarId(id: String) = ID.matches(id)

    fun star(id: String) = "photometry/v1/stars/$id.json"

    /** Each raw VSP answer, kept under the day it came, so a rebuild or a change can be traced. */
    fun rawVsp(id: String, day: String) = "photometry/raw/vsp/$id/$day.json"
}

/** Two charts give the same comparison stars: VSP issues a new chart id for every request, so that is not compared. */
fun sameComparisons(a: List<ComparisonStar>, b: List<ComparisonStar>) = a == b
