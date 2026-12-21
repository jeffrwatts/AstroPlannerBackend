package com.jeffrwatts.astroplanner.backend.skyimages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SurveyGapsTest {
    @Test
    fun noisySkyHasNoFlatArea() {
        assertEquals(0.0, flatShare(skyJpeg()))
    }

    @Test
    fun measuresTheBlankPartOfTheField() {
        val share = flatShare(skyJpeg(blankShare = 0.25))!!
        assertTrue(share in 0.2..0.3, "share=$share")
    }

    @Test
    fun notAnImage() {
        assertNull(flatShare("<html>error</html>".encodeToByteArray()))
    }
}
