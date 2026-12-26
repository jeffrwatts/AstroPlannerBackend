package com.jeffrwatts.astroplanner.backend.photometry

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Builds the standard fields from `fields.csv` and the committed charts, offline. */
class FieldBuildTest {
    private val fields = fieldInputs()

    @Test
    fun aRerunAsksAavsoNothing() {
        assertEquals(emptyList(), plannedFetches(fields, PhotometryCache(PhotometryPaths.cache)), "every field's VSP chart is committed in cache/")
    }

    @Test
    fun anEmptyCacheAsksForEachFieldsChart() {
        assertEquals(fields, plannedFetches(fields, PhotometryCache(Files.createTempDirectory("photometry-cache").toFile())))
    }

    @Test
    fun theEquatorialSelectedAreasAreAllListed() {
        assertEquals((92..115).map { "sa$it" }.toSet(), fields.map { it.id }.toSet())
    }

    @Test
    fun standardFieldsCarryMultiBandStandardsAndNoEphemeris() {
        val sa98 = FieldBuilder(PhotometryCache(PhotometryPaths.cache), emptySet()).build(fields).first.single { it.id == "sa98" }
        assertEquals(Kind.STANDARD_FIELD, sa98.kind)
        assertNull(sa98.periodDays)
        assertTrue(sa98.comparisonStars.size >= 30)
        assertTrue(sa98.comparisonStars.all { s -> listOf("U", "B", "V", "Rc", "Ic").all { b -> s.bands.any { it.band == b } } })
        val v = sa98.comparisonStars.map { s -> s.bands.first { it.band == "V" }.mag }
        assertEquals(v.sorted(), v, "brightest first")
    }

    @Test
    fun theChartAddressesAField() {
        val url = VspChart.url(fields.first { it.id == "sa98" })
        assertTrue("ra=103.0" in url && "dec=-0.33" in url && "fov=30" in url && "special=std_field" in url, url)
        assertEquals(22.25, sexagesimal("22:15:00"), 1e-9)
        assertEquals(-0.5, sexagesimal("-00:30:00.0"), 1e-9)
    }
}
