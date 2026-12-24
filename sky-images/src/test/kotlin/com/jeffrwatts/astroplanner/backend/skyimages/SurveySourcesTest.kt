package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.http.Url
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SurveySourcesTest {
    @Test
    fun hips2fitsRequestsTheImageCentredOnThePath() {
        val url = Url(hips2fitsUrl(202.4696, 47.1952))
        val p = url.parameters
        assertEquals("CDS/P/DSS2/color", p["hips"])
        assertEquals("3000", p["width"])
        assertEquals("3000", p["height"])
        assertEquals("5", p["fov"])
        assertEquals("TAN", p["projection"])
        assertEquals("202.4696", p["ra"])
        assertEquals("47.1952", p["dec"])
        assertEquals("jpg", p["format"])
        assertEquals(null, p["stretch"], "colour is not stretched: it would show the plate joins")
    }

    @Test
    fun greyscaleIsStretched() {
        val p = Url(hips2fitsUrl(202.4696, 47.1952, SkyImageSpec.DSS2_RED)).parameters
        assertEquals("CDS/P/DSS2/red", p["hips"])
        assertEquals("asinh", p["stretch"])
        assertEquals("0.5%", p["min_cut"])
        assertEquals("99.99%", p["max_cut"])
    }

    @Test
    fun heroIsItsFrameTallAndSixteenNinthsWide() {
        val p = Url(heroUrl(202.4696, 47.1952, 24)).parameters
        assertEquals("CDS/P/DSS2/color", p["hips"])
        assertEquals("0.711111", p["fov"], "hips2fits takes the fov along the width: 24′ × 16/9")
        assertEquals("1200", p["width"])
        assertEquals("675", p["height"])
        assertEquals("202.4696", p["ra"])
        assertEquals(null, p["stretch"])
    }

    @Test
    fun smallFramesAreNotMadeFinerThanTheSurvey() {
        assertEquals(800 to 450, heroSize(3), "0.4″ per pixel")
        assertEquals(1067 to 600, heroSize(4))
        assertEquals(1200 to 675, heroSize(5))
        assertEquals(1200 to 675, heroSize(300))
        val p = Url(heroUrl(283.3959, 33.0286, 3)).parameters
        assertEquals("800", p["width"])
        assertEquals("450", p["height"])
    }

    @Test
    fun skyViewMatchesTheAppsRequest() {
        assertEquals(
            "https://skyview.gsfc.nasa.gov/current/cgi/runquery.pl?Survey=DSS&Position=83.8187,-5.3897" +
                "&coordinates=J2000&Projection=Tan&Size=5.0&Pixels=3000&Scaling=Log&Return=JPEG",
            skyViewUrl(83.8187, -5.3897, SkyImageSpec.DSS2_RED),
        )
    }

    @Test
    fun attributionNamesTheLicence() {
        assertTrue("CC BY-NC-SA 4.0" in ATTRIBUTION)
        assertTrue("NAG W-2166" in ATTRIBUTION)
    }
}
