package com.jeffrwatts.astroplanner.backend.photometry

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Builds the variable list from the committed VizieR extract, offline, and checks the promises in `specs/variables-v1.md`. */
class VariableListTest {
    private val built = buildVariables()

    @Test
    fun committedOutputMatchesItsCache() {
        val text = PhotometryPaths.variables.readText()
        assertEquals(Json.decodeFromString(VariableFile.serializer(), text), built.first, "out/variables.json is stale: run ./gradlew :photometry:run --args=build and commit out/")
        assertEquals(PhotometryPaths.variablesReport.readText(), built.second, "out/variables-report.md is stale: run the build and commit out/")
    }

    @Test
    fun theListKeepsEveryPassingStarFromItsVsxRelease() {
        val file = built.first
        assertEquals("2026-10-18", file.vsxVersion)
        assertNull(VariableList.QUOTAS)
        val passing = VariableList.passingCountsOf(PhotometryPaths.variableCache.readText())
        assertEquals(passing, file.variables.groupingBy { VariableList.groupOf(it.variableType)!! }.eachCount())
        assertEquals(15_811, file.variables.size)
        assertEquals(file.variables.size, file.variables.map { it.vsxOid }.toSet().size, "one entry per star")
    }

    @Test
    fun thePhaseZeroVariablesAreInTheList() {
        val names = built.first.variables.map { it.name }.toSet()
        assertTrue("MP UMa" in names && "ATO J103.0204-08.2002" in names)
    }

    @Test
    fun thePublishedTextIsOneStarPerLine() {
        val text = built.first.toText()
        assertEquals(built.first, Json.decodeFromString(VariableFile.serializer(), text))
        assertEquals(built.first.variables.size, text.lines().count { it.startsWith("    {\"id\":\"vsx") })
    }

    @Test
    fun everyStarCanBeTimed() {
        built.first.variables.forEach { v ->
            assertTrue(v.magnitudeBright < VariableList.BRIGHTER_THAN, v.name)
            assertTrue(v.periodDays > 0 && v.epochHjd > 2_400_000, v.name)
            assertTrue(v.id == "vsx${v.vsxOid}", v.name)
            assertEquals(PhotometryBuilder.epochKindOf(v.variableType), v.epochKind, v.name)
        }
    }

    @Test
    fun idsNeverRepeatThePhaseZeroTargets() {
        val targets = TargetInput.read(PhotometryPaths.targets).map { it.id }.toSet()
        assertTrue(built.first.variables.none { it.id in targets })
    }

    @Test
    fun filterRules() {
        assertEquals(VariableList.Group.DELTA_SCUTI, VariableList.groupOf("HADS(B)"))
        assertEquals(VariableList.Group.RR_LYRAE, VariableList.groupOf("RRAB/BL"))
        assertEquals(VariableList.Group.CEPHEID, VariableList.groupOf("DCEP"))
        assertEquals(VariableList.Group.ECLIPSING, VariableList.groupOf("EW"))
        assertNull(VariableList.groupOf("DSCT:"), "uncertain types are left out")
        assertNull(VariableList.groupOf("DSCT|GDOR|SXPHE"), "combined types are left out")
        assertNull(VariableList.groupOf("SR"), "no sharp maximum to time")
        fun row(type: String, max: Double, min: Double, bandMin: String = "V", amplitude: Boolean = false) =
            VsxRow(1, "X", type, "0.1", 2458000.0, max, "V", min, amplitude, bandMin, 0.0, 0.0)
        assertTrue(VariableList.passes(row("DSCT", 11.7, 11.85)))
        assertTrue(!VariableList.passes(row("DSCT", 11.7, 11.75)), "too shallow")
        assertTrue(!VariableList.passes(row("DSCT", 13.2, 13.6)), "too faint")
        assertTrue(!VariableList.passes(row("DSCT", 11.7, 12.2, bandMin = "G")), "range across two bands")
        assertTrue(VariableList.passes(row("EA", 10.0, 0.4, amplitude = true)), "an amplitude counts as given")
    }

    @Test
    fun selectionKeepsTheBestTimedOfEachGroup() {
        fun row(oid: Long, period: String) = VsxRow(oid, "S$oid", "DSCT", period, 2458000.0, 11.0, "V", 11.5, false, "V", 0.0, 0.0)
        val rows = listOf(row(1, "0.1"), row(2, "0.123456789"), row(3, "0.1234"))
        assertEquals(listOf(2L), VariableList.select(rows, mapOf(VariableList.Group.DELTA_SCUTI to 1)).map { it.oid })
        assertEquals(listOf(1L, 2L, 3L), VariableList.select(rows, null).map { it.oid }, "no quotas keeps every passing star")
    }
}
