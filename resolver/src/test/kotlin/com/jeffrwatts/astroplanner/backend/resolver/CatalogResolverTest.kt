package com.jeffrwatts.astroplanner.backend.resolver

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class CatalogResolverTest {
    private val feed = """
        {"version":2,"credits":[],"objects":[
          {"id":"ngc2237","name":"Rosette Nebula","designations":["C 49","NGC 2237","Sh2-275"],"aliases":["Skull"],
           "catalogs":["caldwell","sharpless"],"raHours":6.5333,"decDegrees":5.05,"type":"nebula","subType":"Emission Nebula","extra":1},
          {"id":"sh2-155","name":"Cave Nebula","designations":["C 9","Sh2-155","LBN 529"],
           "catalogs":["caldwell","sharpless"],"raHours":22.9516411,"decDegrees":62.6359159,"type":"nebula","subType":"Emission Nebula"}
        ]}
    """
    private val catalog = CatalogResolver.fromFeed(feed)

    private fun name(text: String) = requireNotNull(ObjectName.parse(text))

    @Test
    fun findsAnObjectByEachOfItsNames() = runTest {
        for (text in listOf("ngc2237", "NGC 2237", "C 49", "Caldwell 49", "c49", "Sh2-275", "Sharpless 275", "SH 2-275", "Rosette Nebula", "rosettenebula", "Skull")) {
            val found = assertIs<ResolveOutcome.Found>(catalog.resolve(name(text)), text).obj
            assertEquals("ngc2237", found.mainId, text)
            assertEquals(98.0, found.raDegrees, 1e-3)
            assertEquals(ObjectType.NEBULA, found.type)
            assertEquals("catalog", found.source)
        }
        assertEquals("sh2-155", assertIs<ResolveOutcome.Found>(catalog.resolve(name("Caldwell 9"))).obj.mainId)
    }

    @Test
    fun anythingElseIsNotFound() = runTest {
        assertEquals(ResolveOutcome.NotFound, catalog.resolve(name("Arp 273")))
    }

    @Test
    fun otherFormatVersionsAreRefused() {
        assertFailsWith<IllegalArgumentException> { CatalogResolver.fromFeed("""{"version":3,"objects":[]}""") }
    }
}
