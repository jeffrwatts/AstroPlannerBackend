package com.jeffrwatts.astroplanner.backend.resolver

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SesameResolverTest {
    private val endpoints = listOf("https://cds.example/sesame", "https://mirror.example/sesame")

    private fun sesame(reply: String) = SesameResolver(mockClient { ok(reply) }, endpoints)

    @Test
    fun commonNameResolvesToTheSimbadObject() = runTest {
        val obj = assertIs<ResolveOutcome.Found>(sesame(recorded("sesame_wizard.xml")).resolve(name("Wizard Nebula"))).obj
        assertEquals("SH 2-142", obj.mainId)
        assertEquals(341.88333333, obj.raDegrees)
        assertEquals(58.04833333, obj.decDegrees)
        assertEquals(ObjectType.NEBULA to "Emission Nebula", obj.type to obj.subType)
        assertEquals("HII", obj.sourceType)
        assertTrue("Wizard Nebula" in obj.names && "LBN 511" in obj.names, obj.names.toString())
    }

    @Test
    fun paddedIdentifiersAreTidied() = runTest {
        val obj = assertIs<ResolveOutcome.Found>(sesame(recorded("sesame_ngc7380.xml")).resolve(name("ngc7380"))).obj
        assertEquals("NGC 7380", obj.mainId)
        assertEquals(ObjectType.CLUSTER to "Open Cluster", obj.type to obj.subType)
        assertTrue("NGC 7380" !in obj.names)
    }

    @Test
    fun interactingGalaxies() = runTest {
        val obj = assertIs<ResolveOutcome.Found>(sesame(recorded("sesame_arp273.xml")).resolve(name("Arp 273"))).obj
        assertEquals("UGC 1810", obj.mainId)
        assertEquals(ObjectType.GALAXY to "Interacting Galaxies", obj.type to obj.subType)
    }

    @Test
    fun unknownName() = runTest {
        assertEquals(ResolveOutcome.NotFound, sesame(recorded("sesame_notfound.xml")).resolve(name("Notarealobject xyz123")))
    }

    @Test
    fun asksTheMirrorWhenTheFirstEndpointFails() = runTest {
        val asked = mutableListOf<String>()
        val resolver = SesameResolver(
            mockClient {
                asked += it.url.host
                if (it.url.host == "cds.example") respond("down", HttpStatusCode.ServiceUnavailable) else ok(recorded("sesame_ngc7380.xml"))
            },
            endpoints,
        )
        assertIs<ResolveOutcome.Found>(resolver.resolve(name("NGC 7380")))
        assertEquals(listOf("cds.example", "mirror.example"), asked)
    }

    @Test
    fun notFoundFromTheFirstEndpointIsFinal() = runTest {
        val asked = mutableListOf<String>()
        val resolver = SesameResolver(mockClient { asked += it.url.host; ok(recorded("sesame_notfound.xml")) }, endpoints)
        assertEquals(ResolveOutcome.NotFound, resolver.resolve(name("Notarealobject xyz123")))
        assertEquals(listOf("cds.example"), asked)
    }

    @Test
    fun anErrorPageIsAnOutageNotAnAnswer() = runTest {
        // CDS answered every request with this HTML page during an outage on 2026-12-21.
        val outcome = sesame("<!doctype html><html><head><title>Page unavailable — CDS</title></head></html>").resolve(name("M 31"))
        assertIs<ResolveOutcome.Unavailable>(outcome)
    }

    @Test
    fun theNameIsEncodedIntoThePath() = runTest {
        var path = ""
        SesameResolver(mockClient { path = it.url.encodedPath; ok(recorded("sesame_notfound.xml")) }, endpoints)
            .resolve(name("Barnard's Loop"))
        assertTrue(path.endsWith("/-oxpI/SNV"), path)
    }

    @Test
    fun aReplyCannotPullInExternalEntities() {
        val hostile = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]>
            <Sesame><Target><Resolver><oname>&e;</oname><jradeg>1</jradeg><jdedeg>2</jdedeg></Resolver></Target></Sesame>"""
        assertIs<ResolveOutcome.Unavailable>(SesameResolver(mockClient { ok("") }, endpoints).parse(hostile))
    }
}
