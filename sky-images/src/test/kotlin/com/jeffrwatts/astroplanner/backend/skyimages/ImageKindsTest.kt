package com.jeffrwatts.astroplanner.backend.skyimages

import kotlin.test.Test
import kotlin.test.assertEquals

class ImageKindsTest {
    @Test
    fun allMakesEveryKindHeroesFirst() {
        assertEquals(listOf("heroes", "fields", "wide-fields"), IMAGE_KINDS["all"])
        assertEquals(listOf("wide-fields"), IMAGE_KINDS["wide-fields"])
    }
}
