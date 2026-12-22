package com.jeffrwatts.astroplanner.backend.resolver

import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NedResolverTest {
    // NED's real header, which repeats its own name inside the value.
    private val nedContentType = "content-type: application/json; charset=utf-8"

    private fun ned(reply: String) = NedResolver(
        mockClient { respond(reply, HttpStatusCode.OK, headersOf("Content-Type", nedContentType)) },
        "https://ned.example/lookup",
    )

    @Test
    fun found() = runTest {
        val obj = assertIs<ResolveOutcome.Found>(ned(recorded("ned_arp273.json")).resolve(name("Arp 273"))).obj
        assertEquals("Arp 273", obj.mainId)
        assertEquals(35.3775, obj.raDegrees)
        assertEquals(ObjectType.GALAXY to "Interacting Galaxies", obj.type to obj.subType)
        assertEquals("ned", obj.source)
    }

    @Test
    fun notFound() = runTest {
        assertEquals(ResolveOutcome.NotFound, ned(recorded("ned_notfound.json")).resolve(name("Notarealobject xyz123")))
    }

    @Test
    fun serverErrorIsAnOutage() = runTest {
        val resolver = NedResolver(mockClient { respond("", HttpStatusCode.BadGateway) }, "https://ned.example/lookup")
        assertIs<ResolveOutcome.Unavailable>(resolver.resolve(name("M 31")))
    }

    @Test
    fun sendsTheNameAsJsonInAForm() = runTest {
        var sent = ""
        NedResolver(
            mockClient { sent = (it.body as FormDataContent).formData["json"].orEmpty(); respond(recorded("ned_notfound.json"), HttpStatusCode.OK) },
            "https://ned.example/lookup",
        ).resolve(name("Barnard's Loop"))
        assertEquals("""{"name":{"v":"Barnard's Loop"}}""", sent)
    }
}
