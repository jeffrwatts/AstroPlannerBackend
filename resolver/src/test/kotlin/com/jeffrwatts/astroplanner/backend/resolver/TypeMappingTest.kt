package com.jeffrwatts.astroplanner.backend.resolver

import kotlin.test.Test
import kotlin.test.assertEquals

class TypeMappingTest {
    @Test
    fun simbadClassesUseTheCatalogsSubtypes() {
        assertEquals(ObjectType.NEBULA to "Emission Nebula", TypeMapping.fromSimbad("HII"))
        assertEquals(ObjectType.NEBULA to "Reflection Nebula", TypeMapping.fromSimbad("RNe"))
        assertEquals(ObjectType.CLUSTER to "Open Cluster", TypeMapping.fromSimbad("OpC"))
        assertEquals(ObjectType.CLUSTER to "Globular Cluster", TypeMapping.fromSimbad("GlC"))
        assertEquals(ObjectType.GALAXY to "Interacting Galaxies", TypeMapping.fromSimbad("IG"))
        assertEquals(ObjectType.GALAXY to "Cluster of Galaxies", TypeMapping.fromSimbad("ClG"))
    }

    @Test
    fun starsAreRecognisedButClustersOfStarsAreNot() {
        assertEquals(ObjectType.STAR to "Star", TypeMapping.fromSimbad("V*"))
        assertEquals(ObjectType.CLUSTER to "Star Cluster", TypeMapping.fromSimbad("Cl*"))
    }

    @Test
    fun unknownClassesAreKeptForTheUser() {
        assertEquals(ObjectType.OTHER to "Xyz", TypeMapping.fromSimbad("Xyz"))
        assertEquals(ObjectType.OTHER to "QSOGroup", TypeMapping.fromNed("QSOGroup"))
    }

    @Test
    fun nedClasses() {
        assertEquals(ObjectType.GALAXY to "Interacting Galaxies", TypeMapping.fromNed("GPair"))
        assertEquals(ObjectType.CLUSTER to "Star Cluster", TypeMapping.fromNed("*Cl"))
    }
}
