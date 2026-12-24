package com.jeffrwatts.astroplanner.backend.skyimages

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThumbnailTest {
    @Test
    fun takesTheCentreSquareOfAWideHero() {
        val hero = skyJpeg(side = 1200, height = 675)
        val thumb = squareThumbnail(hero, 400)!!
        val image = ImageIO.read(ByteArrayInputStream(thumb))
        assertEquals(400, image.width)
        assertEquals(400, image.height)
        assertTrue(thumb.size < hero.size)
    }

    @Test
    fun neverEnlarges() {
        val image = ImageIO.read(ByteArrayInputStream(squareThumbnail(skyJpeg(side = 300), 400)!!))
        assertEquals(300, image.width)
    }

    @Test
    fun refusesWhatIsNotAnImage() {
        assertNull(squareThumbnail(ByteArray(100), 400))
    }
}
