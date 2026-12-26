package com.jeffrwatts.astroplanner.backend.service

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhotometryIndexSourceTest {
    /** One variable and one standard field: only the variable can be prepared. */
    private val list = """{"version":1,"vsxVersion":"2026-10-18","credits":[],"targets":[""" +
        """{"id":"vsx53248","kind":"variable","name":"DY Phe","raHours":23.5795067,"decDegrees":-48.90529,"frameArcmin":30,"vsxOid":53248,"variableType":"RRC","magnitudeBright":11.03,"magnitudeFaint":11.48,"magnitudeBand":"V","periodDays":0.3195464,"periodUncertaintyDays":5.0E-8,"epochHjd":2457744.581,"epochKind":"max"},""" +
        """{"id":"sa98","kind":"standard_field","name":"SA 98","raHours":6.8666667,"decDegrees":-0.33,"frameArcmin":30}]}"""

    private fun gzip(text: String): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.encodeToByteArray()) } }.toByteArray()

    @Test
    fun loadsTheGzippedListOnDemandOnce() = runTest {
        var calls = 0
        val engine = MockEngine { request ->
            calls++
            assertEquals("gzip", request.headers[HttpHeaders.AcceptEncoding])
            respond(gzip(list), HttpStatusCode.OK, headersOf(HttpHeaders.ContentEncoding, "gzip"))
        }
        val source = PhotometryIndexSource(HttpClient(engine) { install(HttpTimeout) }, "https://example.test/index.json")

        listOf(async { source.ensureLoaded() }, async { source.ensureLoaded() }).awaitAll()
        source.ensureLoaded()

        assertEquals(setOf("vsx53248"), source.current.keys)
        assertEquals(1, calls)
    }

    @Test
    fun readsAnUncompressedAnswerToo() = runTest {
        val engine = MockEngine { respond(list, HttpStatusCode.OK) }
        val source = PhotometryIndexSource(HttpClient(engine) { install(HttpTimeout) }, "https://example.test/index.json")

        source.ensureLoaded()

        assertEquals("DY Phe", source.current.getValue("vsx53248").name)
    }

    @Test
    fun aFailedLoadLeavesTheListEmptyAndIsTriedAgain() = runTest {
        var calls = 0
        val engine = MockEngine { calls++; respond("", HttpStatusCode.ServiceUnavailable) }
        val source = PhotometryIndexSource(HttpClient(engine) { install(HttpTimeout) }, "https://example.test/index.json")

        source.ensureLoaded()
        source.ensureLoaded()

        assertTrue(source.current.isEmpty())
        assertEquals(2, calls)
    }
}
