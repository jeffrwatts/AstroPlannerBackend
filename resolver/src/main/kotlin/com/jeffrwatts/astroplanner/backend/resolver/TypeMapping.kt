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

    /**
     * OpenNGC's types; galaxies are refined by Hubble type (`SBb` → barred spiral), as the
     * catalog notebook in AstroPlannerData does.
     */
    fun fromOpenNgc(type: String, hubble: String): Pair<ObjectType, String> = when (type) {
        "G" -> ObjectType.GALAXY to when {
            hubble.startsWith("SB") -> "Barred Spiral Galaxy"
            hubble.startsWith("S0") -> "Lenticular Galaxy"
            hubble.startsWith("S") -> "Spiral Galaxy"
            hubble.startsWith("E") -> "Elliptical Galaxy"
            hubble.startsWith("I") -> "Irregular Galaxy"
            else -> "Galaxy"
        }
        "GPair" -> ObjectType.GALAXY to "Interacting Galaxies"
        "GTrpl", "GGroup" -> ObjectType.GALAXY to "Galaxy Group"
        "OCl", "Cl+N" -> ObjectType.CLUSTER to "Open Cluster"
        "GCl" -> ObjectType.CLUSTER to "Globular Cluster"
        "*Ass" -> ObjectType.CLUSTER to "Association"
        "PN" -> ObjectType.NEBULA to "Planetary Nebula"
        "SNR" -> ObjectType.NEBULA to "Supernova Remnant"
        "HII", "EmN" -> ObjectType.NEBULA to "Emission Nebula"
        "RfN" -> ObjectType.NEBULA to "Reflection Nebula"
        "DrkN" -> ObjectType.NEBULA to "Dark Nebula"
        "Neb" -> ObjectType.NEBULA to "Nebula"
        "*" -> ObjectType.STAR to "Star"
        "**" -> ObjectType.STAR to "Double Star"
        "Nova" -> ObjectType.STAR to "Nova"
        else -> ObjectType.OTHER to type
    }

    fun fromNed(objType: String): Pair<ObjectType, String> = ned[objType] ?: (ObjectType.OTHER to objType)

    private fun MutableMap<String, Pair<ObjectType, String>>.nebula(subType: String, vararg codes: String) =
        codes.forEach { put(it, ObjectType.NEBULA to subType) }

    private fun MutableMap<String, Pair<ObjectType, String>>.galaxy(subType: String, vararg codes: String) =
        codes.forEach { put(it, ObjectType.GALAXY to subType) }
}
