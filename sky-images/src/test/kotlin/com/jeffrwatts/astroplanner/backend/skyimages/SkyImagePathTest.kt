package com.jeffrwatts.astroplanner.backend.skyimages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The test vectors in specs/sky-images.md; the app's tests use the same table. */
class SkyImagePathTest {
    @Test
    fun specVectors() {
        val vectors = listOf(
            Triple(202.4696, 47.1952, "dss2red/5deg/202.4696_47.1952.jpg"),
            Triple(83.8187, -5.3897, "dss2red/5deg/83.8187_-5.3897.jpg"),
            // Rounded half away from zero, in both directions.
            Triple(10.00005, -10.00005, "dss2red/5deg/10.0001_-10.0001.jpg"),
            // No minus sign on a value that rounds to zero.
            Triple(0.0, -0.00004, "dss2red/5deg/0.0000_0.0000.jpg"),
            // Right ascension wraps into [0, 360), including a value that rounds up to 360.
            Triple(359.99996, 1.0, "dss2red/5deg/0.0000_1.0000.jpg"),
            Triple(-0.5, 1.0, "dss2red/5deg/359.5000_1.0000.jpg"),
            Triple(360.9, 1.0, "dss2red/5deg/0.9000_1.0000.jpg"),
            // Trailing zeros are always written.
            Triple(5.0, 90.0, "dss2red/5deg/5.0000_90.0000.jpg"),
        )
        for ((ra, dec, path) in vectors) assertEquals(path, skyImagePath(ra, dec), "ra=$ra dec=$dec")
    }

    @Test
    fun catalogPositionsAreInDegrees() {
        // M51 in the app's feed: RA 13.497975 h.
        val m51 = CatalogObject("m51", "Whirlpool Galaxy", raHours = 13.497975, decDegrees = 47.1951667)
        assertEquals("dss2red/5deg/202.4696_47.1952.jpg", skyImagePath(m51.raDegrees, m51.decDegrees))
    }

    @Test
    fun rejectsDeclinationOutsideTheSky() {
        assertFailsWith<IllegalArgumentException> { skyImagePath(10.0, 90.5) }
        assertFailsWith<IllegalArgumentException> { skyImagePath(Double.NaN, 0.0) }
    }

    @Test
    fun surveyAndSizeArePartOfThePath() {
        assertEquals(
            "dss2color/2deg/1.0000_2.0000.jpg",
            skyImagePath(1.0, 2.0, SkyImageSpec(surveyPath = "dss2color", hipsId = "CDS/P/DSS2/color", fieldDegrees = 2)),
        )
    }
}
