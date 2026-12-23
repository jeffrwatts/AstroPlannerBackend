package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.Designations
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Builds the catalog from the committed inputs and caches, offline, and checks it against the
 * committed output and the promises in `specs/catalog-v2.md`.
 */
class CatalogBuildTest {
    private val built = buildCatalog()
    private val catalog = built.first
    private val objects = catalog.objects

    private fun byDesignation(name: String) = objects.single { o -> o.designations.any { Designations.key(it) == Designations.key(name) } }

    @Test
    fun committedOutputMatchesItsInputs() {
        val committed = Json.decodeFromString(CatalogFile.serializer(), CatalogPaths.catalog.readText())
        assertEquals(committed, catalog, "out/catalog.json is stale: run ./gradlew :catalog:run --args=build and commit out/")
        assertEquals(CatalogPaths.report.readText(), built.second, "out/report.md is stale: run ./gradlew :catalog:run --args=build and commit out/")
    }

    @Test
    fun everyMessierAndCaldwellObjectIsFindableByItsNumber() {
        for (n in 1..110) byDesignation("M $n")
        for (n in 1..109) byDesignation("C $n")
        assertEquals(byDesignation("NGC 5866"), byDesignation("M 102"))
    }

    @Test
    fun picksKeepTheirIdsNamesAndPositions() {
        val splits = Inputs.splits(java.io.File(CatalogPaths.data, "picks-split.csv"))
        val picks = Inputs.picks(CatalogPaths.picks).filter { it.objectId !in splits }
        val featured = objects.filter { it.featured }.associateBy { it.id }
        assertTrue(featured.keys.containsAll(picks.map { it.objectId }))
        for (p in picks) {
            val o = featured.getValue(p.objectId)
            assertEquals(p.displayName, o.name)
            assertEquals(p.ra, o.raHours, 1e-6)
            assertEquals(p.dec, o.decDegrees, 1e-6)
        }
    }

    @Test
    fun picksFramingSeveralObjectsAreListedAsTheirMembers() {
        assertTrue(objects.none { it.id in setOf("leotriplet", "markarian", "whalehockey", "m106ngc4217") })
        for (member in listOf("M 65", "M 66", "NGC 3628", "M 84", "M 86", "NGC 4631", "NGC 4656", "M 106", "NGC 4217")) {
            assertTrue(byDesignation(member).featured, "$member should be a Pick")
        }
        assertEquals("m84", byDesignation("M 84").id)
        assertEquals("ngc3628", byDesignation("NGC 3628").id, "NGC 3628 is a Pick of its own and keeps its id")
    }

    @Test
    fun objectsAreFoundByEachOfTheirNames() {
        assertEquals("ngc2237", byDesignation("Caldwell 49").id)
        assertEquals("ngc2237", byDesignation("NGC 2237").id)
        assertEquals("sh2-155", byDesignation("C 9").id)
        assertEquals("sh2-155", byDesignation("Sharpless 155").id)
        assertTrue("Cave Nebula" in byDesignation("C 9").aliases)
        assertEquals("m42", byDesignation("NGC 1976").id)
        assertEquals("ngc4038", byDesignation("Arp 244").id)
    }

    @Test
    fun idsAndDesignationsAreUnique() {
        assertEquals(objects.size, objects.map { it.id }.toSet().size)
        val keys = objects.flatMap { o -> o.designations.map(Designations::key) }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun sizesComeFromTheSourcesNotGuesses() {
        assertNotNull(byDesignation("M 31").sizeArcmin)
        assertEquals(Size(50.0, 30.0), byDesignation("C 9").sizeArcmin)
        assertNotNull(byDesignation("M 106").sizeArcmin)
        assertEquals(null, byDesignation("M 40").sizeArcmin, "no source gives M 40 a size")
    }
}
