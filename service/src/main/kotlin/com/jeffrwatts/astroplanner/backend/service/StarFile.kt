package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.photometry.ComparisonStar
import com.jeffrwatts.astroplanner.backend.photometry.TargetFile
import kotlinx.serialization.Serializable

/** A prepared star, format version 1 (specs/photometry-stars-v1.md): the same file shape as a standard field's. */
typealias StarFile = TargetFile

/** The task's body: which star to prepare. */
@Serializable
data class PrepareRequest(val id: String)

/** Where a star's files live in the bucket. */
object StarPaths {
    private val ID = Regex("^vsx[1-9][0-9]{0,9}$")

    /** A variable's id in the index: `vsx` and its VSX OID. */
    fun isStarId(id: String) = ID.matches(id)

    fun star(id: String) = "photometry/v1/stars/$id.json"

    /** Each raw VSP answer, kept under the day it came, so a rebuild or a change can be traced. */
    fun rawVsp(id: String, day: String) = "photometry/raw/vsp/$id/$day.json"
}

/** Two charts give the same comparison stars: VSP issues a new chart id for every request, so that is not compared. */
fun sameComparisons(a: List<ComparisonStar>, b: List<ComparisonStar>) = a == b
