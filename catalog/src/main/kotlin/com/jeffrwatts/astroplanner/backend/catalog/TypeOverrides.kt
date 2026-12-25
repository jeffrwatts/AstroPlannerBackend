package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.ObjectType

/** The sub-types `types.csv` may set, each with the type it implies. The names match [com.jeffrwatts.astroplanner.backend.resolver.TypeMapping]'s. */
object TypeOverrides {
    val SUB_TYPES: Map<String, ObjectType> = mapOf(
        "Emission Nebula" to ObjectType.NEBULA,
        "Reflection Nebula" to ObjectType.NEBULA,
        "Planetary Nebula" to ObjectType.NEBULA,
        "Supernova Remnant" to ObjectType.NEBULA,
        "Dark Nebula" to ObjectType.NEBULA,
        "Nebula" to ObjectType.NEBULA,
        "Open Cluster" to ObjectType.CLUSTER,
        "Globular Cluster" to ObjectType.CLUSTER,
        "Association" to ObjectType.CLUSTER,
        "Spiral Galaxy" to ObjectType.GALAXY,
        "Barred Spiral Galaxy" to ObjectType.GALAXY,
        "Elliptical Galaxy" to ObjectType.GALAXY,
        "Lenticular Galaxy" to ObjectType.GALAXY,
        "Irregular Galaxy" to ObjectType.GALAXY,
        "Interacting Galaxies" to ObjectType.GALAXY,
        "Galaxy Group" to ObjectType.GALAXY,
    )
}
