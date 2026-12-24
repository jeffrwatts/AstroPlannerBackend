package com.jeffrwatts.astroplanner.backend.skyimages

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThumbnailTest {
    @Test
    fun shrinksAHeroToThumbnailSize() {
        val hero = skyJpeg(side = 1200)
        val thumb = shrinkJpeg(hero, 400)!!
        val image = ImageIO.read(ByteArrayInputStream(thumb))
        assertEquals(400, image.width)
        assertEquals(400, image.height)
        assertTrue(thumb.size < hero.size)
    }

    @Test
    fun neverEnlarges() {
        val image = ImageIO.read(ByteArrayInputStream(shrinkJpeg(skyJpeg(side = 300), 400)!!))
        assertEquals(300, image.width)
    }

    @Test
    fun refusesWhatIsNotAnImage() {
        assertNull(shrinkJpeg(ByteArray(100), 400))
    }
}
