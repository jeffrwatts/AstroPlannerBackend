package com.jeffrwatts.astroplanner.backend.resolver

/**
 * Maps the sources' own classifications to the app's type and subtype, using the catalog's
 * subtype names (`Emission Nebula`, `Open Cluster`, ...). Kept on the backend so a wrong mapping
 * is fixed without an app release. Unknown classifications become [ObjectType.OTHER] with the
 * source's code as the subtype, so nothing is lost and the user can override it.
 */
object TypeMapping {

    private val simbad: Map<String, Pair<ObjectType, String>> = buildMap {
        nebula("Emission Nebula", "HII", "EmO")
        nebula("Reflection Nebula", "RNe")
        nebula("Dark Nebula", "DNe", "DkN", "MoC", "Cld", "GlB", "cor")
        nebula("Planetary Nebula", "PN")
        nebula("Supernova Remnant", "SNR")
        nebula("Nebula", "GNe", "ISM", "bub", "SFR")
        put("OpC", ObjectType.CLUSTER to "Open Cluster")
        put("Cl*", ObjectType.CLUSTER to "Star Cluster")
        put("GlC", ObjectType.CLUSTER to "Globular Cluster")
        put("As*", ObjectType.CLUSTER to "Association")
        galaxy("Galaxy", "G", "LSB", "bCG", "SBG", "H2G", "EmG", "AGN", "Sy1", "Sy2", "SyG", "LIN", "QSO", "BLL", "rG")
        galaxy("Interacting Galaxies", "IG", "PaG", "GiP", "GiG")
        galaxy("Galaxy Group", "GrG", "CGG")
        galaxy("Cluster of Galaxies", "ClG", "SCG")
    }

    private val ned: Map<String, Pair<ObjectType, String>> = mapOf(
        "G" to (ObjectType.GALAXY to "Galaxy"),
        "GPair" to (ObjectType.GALAXY to "Interacting Galaxies"),
        "GTrpl" to (ObjectType.GALAXY to "Galaxy Group"),
        "GGroup" to (ObjectType.GALAXY to "Galaxy Group"),
        "GClstr" to (ObjectType.GALAXY to "Cluster of Galaxies"),
        "*Cl" to (ObjectType.CLUSTER to "Star Cluster"),
        "PN" to (ObjectType.NEBULA to "Planetary Nebula"),
        "SNR" to (ObjectType.NEBULA to "Supernova Remnant"),
        "HII" to (ObjectType.NEBULA to "Emission Nebula"),
        "RfN" to (ObjectType.NEBULA to "Reflection Nebula"),
        "DkN" to (ObjectType.NEBULA to "Dark Nebula"),
        "Neb" to (ObjectType.NEBULA to "Nebula"),
        "EmObj" to (ObjectType.NEBULA to "Emission Nebula"),
        "*" to (ObjectType.STAR to "Star"),
    )

    fun fromSimbad(otype: String): Pair<ObjectType, String> =
        simbad[otype]
            // SIMBAD's star classes end in `*` (`V*`, `**`, `PM*`) apart from the clusters above.
            ?: if (otype.endsWith("*")) ObjectType.STAR to "Star" else ObjectType.OTHER to otype

    fun fromNed(objType: String): Pair<ObjectType, String> = ned[objType] ?: (ObjectType.OTHER to objType)

    private fun MutableMap<String, Pair<ObjectType, String>>.nebula(subType: String, vararg codes: String) =
        codes.forEach { put(it, ObjectType.NEBULA to subType) }

    private fun MutableMap<String, Pair<ObjectType, String>>.galaxy(subType: String, vararg codes: String) =
        codes.forEach { put(it, ObjectType.GALAXY to subType) }
}
