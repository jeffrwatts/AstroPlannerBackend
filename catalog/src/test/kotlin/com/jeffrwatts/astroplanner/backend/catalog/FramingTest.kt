package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FramingTest {
    private fun frame(major: Double?, type: ObjectType = ObjectType.GALAXY, subType: String = "Spiral Galaxy") =
        Framing.frameArcmin(major?.let { Size(it) }, type, subType)

    @Test
    fun smallObjectsGetSomeSkyAroundThem() {
        assertEquals(24, frame(13.71), "M 51: 1.75× its size")
        assertEquals(11, frame(6.0, ObjectType.NEBULA, "Dark Nebula"), "the Horsehead")
        assertEquals(6, frame(2.9, ObjectType.NEBULA, "Planetary Nebula"), "Abell 39")
    }

    @Test
    fun largeObjectsFillTheirFrame() {
        assertEquals(229, frame(177.83), "M 31: about 1.3× rather than 1.75×")
        assertEquals(159, frame(120.0, ObjectType.NEBULA, "Emission Nebula"), "North America")
    }

    @Test
    fun framesStayWithinTheirLimits() {
        assertEquals(Framing.MIN_ARCMIN, frame(0.23, ObjectType.NEBULA, "Planetary Nebula"), "NGC 2867")
        assertEquals(Framing.MIN_ARCMIN, frame(1.27, ObjectType.NEBULA, "Planetary Nebula"), "the Ring")
        assertEquals(Framing.MAX_ARCMIN, frame(329.0, ObjectType.CLUSTER, "Open Cluster"), "the Hyades")
    }

    @Test
    fun theFrameGrowsWithTheSize() {
        val frames = (1..400).map { frame(it / 2.0) }
        assertEquals(frames.sorted(), frames)
    }

    @Test
    fun withoutASizeTheKindOfObjectDecides() {
        assertEquals(60, frame(null, ObjectType.NEBULA, "Dark Nebula"))
        assertEquals(60, frame(null, ObjectType.GALAXY, "Cluster of Galaxies"))
        assertEquals(15, frame(null, ObjectType.STAR, "Wolf-Rayet Star"))
        assertEquals(15, frame(null, ObjectType.OTHER, "Other"))
        assertEquals(30, frame(null, ObjectType.NEBULA, "Emission Nebula"))
    }

    @Test
    fun everyCatalogObjectHasAFrame() {
        val objects = buildCatalog().first.objects
        assertTrue(objects.all { it.frameArcmin in Framing.MIN_ARCMIN..Framing.MAX_ARCMIN })
        assertEquals(24, objects.single { it.id == "m51" }.frameArcmin)
    }
}
