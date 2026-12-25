package com.jeffrwatts.astroplanner.backend.photometry

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Builds the targets from the committed inputs and caches, offline, and checks the promises in `specs/photometry-v1.md`. */
class PhotometryBuildTest {
    private val built = buildPhotometry()
    private val targets = built.first.objects.associateBy { it.id }

    @Test
    fun committedOutputMatchesItsInputs() {
        val text = PhotometryPaths.file.readText()
        assertTrue(text.contains("\"version\": 1"), "the file states its format version")
        assertEquals(Json.decodeFromString(PhotometryFile.serializer(), text), built.first, "out/targets.json is stale: run ./gradlew :photometry:run --args=build and commit out/")
        assertEquals(PhotometryPaths.report.readText(), built.second, "out/report.md is stale: run ./gradlew :photometry:run --args=build and commit out/")
    }

    @Test
    fun aRerunAsksAavsoNothing() {
        val planned = plannedFetches(TargetInput.read(PhotometryPaths.targets), PhotometryCache(PhotometryPaths.cache))
        assertEquals(emptyList(), planned, "every target's VSX row and VSP chart is committed in cache/")
    }

    @Test
    fun anEmptyCacheAsksForEachVariablesRowAndEachTargetsChart() {
        val inputs = TargetInput.read(PhotometryPaths.targets)
        val planned = plannedFetches(inputs, PhotometryCache(Files.createTempDirectory("photometry-cache").toFile()))
        assertEquals(inputs.count { it.kind == TargetKind.VARIABLE }, planned.count { it is Fetch.Vsx })
        assertEquals(inputs.size, planned.count { it is Fetch.Vsp })
    }

    @Test
    fun deltaScutiStarsAreTimedByTheirMaxima() {
        val mp = targets.getValue("mpuma")
        assertEquals(Kind.VARIABLE, mp.kind)
        assertEquals(EpochKind.MAX, mp.epochKind)
        assertEquals(0.0712805, mp.periodDays)
        assertEquals(5e-8, mp.periodUncertaintyDays)
        assertEquals("000-BFQ-621", mp.auid)
        assertTrue(mp.comparisonStars.isNotEmpty())
    }

    @Test
    fun standardFieldsCarryMultiBandStandardsAndNoEphemeris() {
        val sa98 = targets.getValue("sa98")
        assertEquals(Kind.STANDARD_FIELD, sa98.kind)
        assertNull(sa98.periodDays)
        assertTrue(sa98.comparisonStars.size >= 30)
        assertTrue(sa98.comparisonStars.all { s -> listOf("U", "B", "V", "Rc", "Ic").all { b -> s.bands.any { it.band == b } } })
        val v = sa98.comparisonStars.map { s -> s.bands.first { it.band == "V" }.mag }
        assertEquals(v.sorted(), v, "brightest first")
    }

    @Test
    fun theSkyImageJobCanReadTheFile() {
        // sky-images reads `objects[]` with id, name, raHours, decDegrees and frameArcmin.
        val objects = Json.parseToJsonElement(PhotometryPaths.file.readText()).jsonObject.getValue("objects").jsonArray
        objects.forEach { o -> listOf("id", "name", "raHours", "decDegrees", "frameArcmin").forEach { assertTrue(it in o.jsonObject, "missing $it") } }
    }

    @Test
    fun rulesForTypesPeriodsAndPositions() {
        assertEquals(EpochKind.MAX, PhotometryBuilder.epochKindOf("HADS"))
        assertEquals(EpochKind.MIN, PhotometryBuilder.epochKindOf("EW/KW"))
        assertEquals(EpochKind.MIN, PhotometryBuilder.epochKindOf("EA"))
        assertNull(PhotometryBuilder.epochKindOf("NL/VY"))
        assertEquals(5e-8, PhotometryBuilder.periodUncertaintyDays("     0.071280500000"))
        assertEquals(0.5e-6, PhotometryBuilder.periodUncertaintyDays("0.149082"))
        assertEquals(22.25, sexagesimal("22:15:00"), 1e-9)
        assertEquals(-0.5, sexagesimal("-00:30:00.0"), 1e-9)
    }
}
