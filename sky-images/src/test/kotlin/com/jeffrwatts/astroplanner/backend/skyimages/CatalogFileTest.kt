package com.jeffrwatts.astroplanner.backend.skyimages

import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogFileTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun readsTheAppsCatalogFile() {
        val file = File(System.getProperty("user.dir")).resolve("../catalog/out/catalog.json")
        val catalog = json.decodeFromString<SkyImageCatalog>(file.readText())
        assertTrue(catalog.objects.size > 300)
        val m42 = catalog.objects.single { it.objectId == "m42" }
        assertEquals("Orion Nebula", m42.name)
        assertEquals(123, m42.frameArcmin)
        assertTrue(catalog.objects.all { it.frameArcmin != null })
    }

    @Test
    fun theSampleHasFramesToo() {
        val file = File(System.getProperty("user.dir")).resolve("../catalog/out/sample.json")
        val sample = json.decodeFromString<SkyImageCatalog>(file.readText())
        assertTrue(sample.objects.isNotEmpty() && sample.objects.all { it.frameArcmin != null })
    }

    @Test
    fun stillReadsThePilotShape() {
        val catalog = json.decodeFromString<SkyImageCatalog>("""{"objects":[{"objectId":"m31","name":"Andromeda Galaxy","raHours":0.712,"decDegrees":41.27}]}""")
        assertEquals("m31", catalog.objects.single().objectId)
    }
}
