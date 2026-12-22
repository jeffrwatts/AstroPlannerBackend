package com.jeffrwatts.astroplanner.backend.resolver

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CatalogResolverTest {
    private val feed = """
        [{"displayName":"Wizard Nebula","objectId":"ngc7380","ra":22.7891694,"dec":58.1324167,
          "type":"nebula","subType":"Emission Nebula","constellation":"Cepheus","extra":1}]
    """
    private val catalog = CatalogResolver.fromFeed(feed)

    @Test
    fun findsByIdOrDisplayNameIgnoringCaseAndSpaces() = runTest {
        for (text in listOf("NGC 7380", "ngc7380", "wizard nebula", "WizardNebula")) {
            val found = assertIs<ResolveOutcome.Found>(catalog.resolve(name(text)), text).obj
            assertEquals("ngc7380", found.mainId)
            assertEquals(341.837541, found.raDegrees, 1e-6)
            assertEquals(ObjectType.NEBULA, found.type)
            assertEquals("catalog", found.source)
        }
    }

    @Test
    fun anythingElseIsNotFound() = runTest {
        assertEquals(ResolveOutcome.NotFound, catalog.resolve(name("Arp 273")))
    }
}
