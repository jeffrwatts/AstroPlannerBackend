package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.Framing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The framing rule itself is tested in `:resolver` (FramingTest); here, that the catalog applies it. */
class CatalogFramesTest {
    @Test
    fun everyCatalogObjectHasAFrame() {
        val objects = buildCatalog().first.objects
        assertTrue(objects.all { it.frameArcmin in Framing.MIN_ARCMIN..Framing.MAX_ARCMIN })
        assertEquals(24, objects.single { it.id == "m51" }.frameArcmin)
    }
}
