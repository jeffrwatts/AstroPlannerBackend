package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.CatalogResolver
import com.jeffrwatts.astroplanner.backend.resolver.Designations
import com.jeffrwatts.astroplanner.backend.resolver.ObjectName
import com.jeffrwatts.astroplanner.backend.resolver.OpenNgcData
import com.jeffrwatts.astroplanner.backend.resolver.ResolveOutcome
import kotlinx.serialization.json.Json
import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
        assertTrue(CatalogPaths.catalog.readText().contains("\"version\": 2"), "the file states its format version")
        assertEquals(committed, catalog, "out/catalog.json is stale: run ./gradlew :catalog:run --args=build and commit out/")
        assertEquals(
            sampleOf(catalog), Json.decodeFromString(CatalogFile.serializer(), CatalogPaths.sample.readText()),
            "out/sample.json is stale: run ./gradlew :catalog:run --args=build and commit out/",
        )
        assertEquals(CatalogPaths.report.readText(), built.second, "out/report.md is stale: run ./gradlew :catalog:run --args=build and commit out/")
    }

    @Test
    fun everyMessierAndCaldwellObjectIsFindableByItsNumber() {
        for (n in 1..110) byDesignation("M $n")
        for (n in 1..109) byDesignation("C $n")
        assertEquals(byDesignation("NGC 5866"), byDesignation("M 102"))
    }

    @Test
    fun idsFollowOneRuleForEveryObject() {
        assertEquals("m42", byDesignation("NGC 1976").id)
        assertEquals("b72", byDesignation("Barnard 72").id)
        assertEquals("sh2-155", byDesignation("C 9").id)
        assertEquals("m84", byDesignation("M 84").id)
        assertEquals("ngc3628", byDesignation("NGC 3628").id)
    }

    @Test
    fun namesCsvOverridesTheGeneratedName() {
        val m42 = byDesignation("M 42")
        assertEquals("Orion Nebula", m42.name)
        assertTrue("Great Orion Nebula" in m42.aliases, "the generated name stays findable")
        assertEquals("Snake Nebula", byDesignation("B 72").name)
        val names = Inputs.names(java.io.File(CatalogPaths.data, "names.csv"))
        for (row in names) assertEquals(row.name, byDesignation(row.designation).name)
    }

    @Test
    fun withNoCommonNameTheUsualDesignationIsTheName() {
        assertEquals("M 3", byDesignation("M 3").name)
        assertEquals("IC 1613", byDesignation("C 51").name, "a Caldwell number is not the first choice")
    }

    @Test
    fun objectsAreFoundByEachOfTheirNames() {
        assertEquals("ngc2237", byDesignation("Caldwell 49").id)
        assertEquals("ngc2237", byDesignation("NGC 2237").id)
        assertEquals("sh2-155", byDesignation("C 9").id)
        assertEquals("sh2-155", byDesignation("Sharpless 155").id)
        assertEquals("Cave Nebula", byDesignation("C 9").name)
        assertEquals("m42", byDesignation("NGC 1976").id)
        assertEquals("ngc4038", byDesignation("Arp 244").id)
    }

    @Test
    fun theLookupServiceResolvesFromThePublishedFile() = kotlinx.coroutines.test.runTest {
        val resolver = CatalogResolver.fromFeed(CatalogPaths.catalog.readText())
        for ((typed, id) in listOf("Caldwell 49" to "ngc2237", "C9" to "sh2-155", "Cave Nebula" to "sh2-155", "Barnard 72" to "b72", "Orion Nebula" to "m42", "Ghosts of Cassiopeia" to "ic59ic63", "Ghosts of Cass" to "ic59ic63", "IC 63" to "ic63", "Leo Triplet" to "leotriplet", "M 66" to "m66")) {
            val found = assertIs<ResolveOutcome.Found>(resolver.resolve(requireNotNull(ObjectName.parse(typed))), typed)
            assertEquals(id, found.obj.mainId, typed)
        }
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

    @Test
    fun sizesCsvSetsSizes() {
        val builder = CatalogBuilder(OpenNgcData.bundled(), VizierTables(CatalogPaths.vizier))
        builder.addList(listOf(ListEntry("barnard", listOf("B 72"))))
        builder.applySizes(listOf(SizeOverride("Barnard 72", Size(30.0)), SizeOverride("B 99999", Size(1.0))))
        val (file, report) = builder.build(emptyList())
        assertEquals(Size(30.0), file.objects.single().sizeArcmin)
        assertTrue("- Sized by sizes.csv: 1" in report)
        assertTrue("B 99999" in report, "a row matching nothing is reported")
    }

    @Test
    fun framesCsvSetsTheFrameAndKeepsTheSize() {
        val builder = CatalogBuilder(OpenNgcData.bundled(), VizierTables(CatalogPaths.vizier))
        builder.addList(listOf(ListEntry("other", listOf("NGC 5367"))))
        builder.applyFrames(listOf(FrameOverride("IC 4347", 60), FrameOverride("NGC 99999", 30)))
        val (file, report) = builder.build(emptyList())
        val ngc5367 = file.objects.single()
        assertEquals(60, ngc5367.frameArcmin)
        assertEquals(Size(2.0, 2.0), ngc5367.sizeArcmin, "the size stays as the source gives it")
        assertTrue("- Framed by frames.csv: 1" in report)
        assertTrue("NGC 99999" in report, "a row matching nothing is reported")
    }

    @Test
    fun theCommittedNgc5367FramesItsGlobule() {
        assertEquals(60, byDesignation("NGC 5367").frameArcmin)
    }

    @Test
    fun typesCsvSetsTheSubTypeAndTheTypeFollows() {
        val builder = CatalogBuilder(OpenNgcData.bundled(), VizierTables(CatalogPaths.vizier))
        builder.addList(listOf(ListEntry("messier", listOf("M 42")), ListEntry("other", listOf("IC 2944"))))
        builder.applyTypes(listOf(TypeOverride("NGC 1976", "Emission Nebula"), TypeOverride("NGC 99999", "Emission Nebula")))
        val (file, report) = builder.build(emptyList())
        val orion = file.objects.single { it.id == "m42" }
        assertEquals("Emission Nebula", orion.subType)
        assertEquals(ObjectType.NEBULA, orion.type)
        assertTrue("- Typed by types.csv: 1" in report)
        assertTrue("NGC 99999" in report, "a row matching nothing is reported")
        assertTrue("ic2944" in report.substringAfter("OpenNGC clusters with nebula"), "a Cl+N object left a cluster is listed for review")
    }

    @Test
    fun theCommittedOrionNebulaIsANebula() {
        assertEquals("Emission Nebula", byDesignation("M 42").subType)
        assertEquals(ObjectType.NEBULA, byDesignation("M 42").type)
    }

    @Test
    fun theCommittedGroupsStandBesideTheirMembers() {
        val ghosts = objects.single { it.id == "ic59ic63" }
        assertEquals("Ghosts of Cassiopeia", ghosts.name)
        assertEquals(0.9805556, ghosts.raHours)
        assertEquals(61.1227778, ghosts.decDegrees)
        assertEquals(emptyList(), ghosts.designations, "a designation stays with its own object")
        assertTrue("IC 63" in ghosts.aliases, "a member finds the group too")
        assertEquals("ic63", byDesignation("IC 63").id)
        assertEquals(setOf("ic59ic63", "leotriplet", "markarian", "rhoophiuchi"), objects.filter { it.designations.isEmpty() }.map { it.id }.toSet())
    }

    @Test
    fun aGroupWithAMemberOutsideTheCatalogOrATakenIdIsLeftOutAndReported() {
        val builder = CatalogBuilder(OpenNgcData.bundled(), VizierTables(CatalogPaths.vizier))
        builder.addList(listOf(ListEntry("other", listOf("M 65")), ListEntry("other", listOf("M 66"))))
        builder.addGroups(
            listOf(
                GroupEntry("leotriplet", "Leo Triplet", 11.33, 13.28, "Galaxy Group", 60, listOf("M 65", "M 66"), emptyList()),
                GroupEntry("pair", "Pair", 11.33, 13.28, "Galaxy Group", 60, listOf("M 65", "NGC 99999"), emptyList()),
                GroupEntry("m65", "Taken", 11.33, 13.28, "Galaxy Group", 60, listOf("M 65", "M 66"), emptyList()),
            ),
        )
        val (file, report) = builder.build(emptyList())
        assertEquals(listOf("leotriplet", "m65", "m66"), file.objects.map { it.id })
        assertEquals(ObjectType.GALAXY, file.objects.first().type)
        assertTrue("groups.csv pair: members not in the catalog: NGC 99999" in report)
        assertTrue("groups.csv m65: the id is already" in report)
    }
}
