package com.jeffrwatts.astroplanner.backend.resolver

import kotlin.math.ceil
import kotlin.math.min

/**
 * The square field, in whole arcminutes, that frames an object in its thumbnail and hero image
 * (`specs/sky-images.md`). Written into the catalog as `frameArcmin`, and into a lookup's answer, so
 * the image job, the image worker and the app read one number rather than each repeating this rule.
 * A looked-up object is framed exactly as it would be in the catalog (ADR 0006).
 *
 * With a size: 1.2 × the major axis plus a margin of 0.55 × the axis, at most 15′. That is 1.75×
 * for small objects, so a galaxy has some sky around it, easing towards 1.2× for large ones, which
 * would otherwise sit small in their frame (M 31 in a 5° field). Tried on 18 objects from 0.2′ to
 * 329′ in DSS2 colour.
 */
object Framing {
    /** Below this, DSS has no more detail to show; tiny planetaries are still recognisable at 3′. */
    const val MIN_ARCMIN = 3

    /** The 5° field images already cover anything larger. */
    const val MAX_ARCMIN = 300

    /** [majorArcmin]: the object's major axis, null when no source gives one. */
    fun frameArcmin(majorArcmin: Double?, type: ObjectType, subType: String): Int {
        val field = majorArcmin?.let { 1.2 * it + min(0.55 * it, 15.0) } ?: withoutSize(type, subType)
        return ceil(field - 1e-9).toInt().coerceIn(MIN_ARCMIN, MAX_ARCMIN)
    }

    /** No source gives a size: a field typical of the kind of object. */
    private fun withoutSize(type: ObjectType, subType: String): Double {
        val sub = subType.lowercase()
        return when {
            "dark" in sub -> 60.0 // dark clouds are large: B 72 is about 30′
            type == ObjectType.GALAXY && "cluster" in sub -> 60.0 // clusters of galaxies span a degree or more
            type == ObjectType.STAR || type == ObjectType.OTHER -> 15.0 // a star or an asterism and its neighbours
            else -> 30.0
        }
    }
}
