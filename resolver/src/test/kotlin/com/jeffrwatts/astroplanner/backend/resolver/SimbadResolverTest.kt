package com.jeffrwatts.astroplanner.backend.resolver

import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SimbadResolverTest {
    private val mirrors = listOf("https://primary.example", "https://mirror.example")

    private fun simbad(reply: String) = SimbadResolver(mockClient { ok(reply, "text/plain") }, mirrors)

    @Test
    fun commonNameResolvesWithItsIdentifiers() = runTest {
        val obj = assertIs<ResolveOutcome.Found>(simbad(recorded("simbad_sh2_142.txt")).resolve(name("Wizard Nebula"))).obj
        assertEquals("SH 2-142", obj.mainId)
        assertEquals(341.883, obj.raDegrees, 1e-6)
        assertEquals(58.048, obj.decDegrees, 1e-6)
        assertEquals(ObjectType.NEBULA, obj.type)
        assertEquals("Emission Nebula", obj.subType)
        assertEquals("HII", obj.sourceType)
        assertEquals("simbad", obj.source)
        // The common name comes first, without SIMBAD's "NAME " prefix and padding.
        assertEquals("Wizard Nebula", obj.names.first())
        assertTrue("LBN 511" in obj.names)
    }

    @Test
    fun galaxyPairMapsToInteractingGalaxies() = runTest {
        val obj = assertIs<ResolveOutcome.Found>(simbad(recorded("simbad_arp273.txt")).resolve(name("Arp 273"))).obj
        assertEquals("UGC 1810", obj.mainId)
        assertEquals("Interacting Galaxies", obj.subType)
        // Observers' catalogs come before survey IDs such as Gaia DR3.
        assertEquals("APG 273", obj.names.first())
        assertTrue(obj.names.indexOf("LEDA 8961") > obj.names.indexOf("APG 273"))
        assertTrue(obj.names.indexOf("Gaia DR3 332053546678251904") > obj.names.indexOf("MCG+06-06-023"))
    }

    @Test
    fun unknownNamesAreNotFound() = runTest {
        for (file in listOf("simbad_notfound.txt", "simbad_badformat.txt", "simbad_unknown_id.txt")) {
            assertEquals(ResolveOutcome.NotFound, simbad(recorded(file)).resolve(name("Notareal Object")), file)
        }
    }

    @Test
    fun downMirrorIsSkippedAndTheOneThatAnsweredGoesFirstNextTime() = runTest {
        val asked = mutableListOf<String>()
        val resolver = SimbadResolver(
            mockClient {
                asked += it.url.host
                if (it.url.host == "primary.example") respond("<html>Page unavailable</html>", HttpStatusCode.NotFound) else ok(recorded("simbad_sh2_142.txt"), "text/plain")
            },
            mirrors,
        )
        assertIs<ResolveOutcome.Found>(resolver.resolve(name("Sh2-142")))
        assertIs<ResolveOutcome.Found>(resolver.resolve(name("Sh2-142")))
        assertEquals(listOf("primary.example", "mirror.example", "mirror.example"), asked)
    }

    @Test
    fun notFoundFromOneMirrorIsFinal() = runTest {
        val asked = mutableListOf<String>()
        val resolver = SimbadResolver(mockClient { asked += it.url.host; ok(recorded("simbad_notfound.txt"), "text/plain") }, mirrors)
        assertEquals(ResolveOutcome.NotFound, resolver.resolve(name("Notareal Object")))
        assertEquals(listOf("primary.example"), asked)
    }

    @Test
    fun everyMirrorDownIsUnavailable() = runTest {
        val outcome = SimbadResolver(mockClient { respond("down", HttpStatusCode.ServiceUnavailable) }, mirrors).resolve(name("M 1"))
        val reason = assertIs<ResolveOutcome.Unavailable>(outcome).reason
        assertTrue("primary.example: HTTP 503" in reason && "mirror.example: HTTP 503" in reason, reason)
    }

    @Test
    fun scriptCarriesTheNameOnItsOwnLine() = runTest {
        var body = ""
        SimbadResolver(mockClient { body = it.body.toByteArray().decodeToString(); ok(recorded("simbad_notfound.txt"), "text/plain") }, mirrors)
            .resolve(name("Sh2-142"))
        val script = java.net.URLDecoder.decode(body.removePrefix("script="), Charsets.UTF_8)
        assertEquals("query id Sh2-142", script.lines().last())
    }
}
