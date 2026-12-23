package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.resolver.ResolveOutcome
import com.jeffrwatts.astroplanner.backend.resolver.ResolverChain
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class LookupApiTest {
    private val clock = TestClock()
    private val source = ScriptedSource()
    private val installId = "3f1c2a9e-8b7d-4c6a-9e2f-1a2b3c4d5e6f"

    private fun ApplicationTestBuilder.api(
        mode: AppCheckMode = AppCheckMode.OFF,
        verifier: AppCheckVerifier = AppCheckVerifier { AppCheckResult.Missing },
        perInstall: Int = 100,
        perAddress: Int = 100,
    ) = application {
        lookupApi(
            service = ResolveService({ CATALOG }, ScriptedSource(ResolveOutcome.NotFound), ResolverChain(listOf(source)), InMemoryResolvedNameStore(), true, RateLimiter(100, 1.minutes, clock), clock),
            appCheck = verifier,
            appCheckMode = mode,
            installLimiter = RateLimiter(perInstall, 1.hours, clock),
            addressLimiter = RateLimiter(perAddress, 1.hours, clock),
        )
    }

    @Test
    fun foundNotFoundAndUnavailableMapToStatusCodes() = testApplication {
        api()
        val found = client.get("/v1/objects/resolve?name=Arp%20273")
        assertEquals(HttpStatusCode.OK, found.status)
        val body = Json.decodeFromString<ResolveResponse>(found.bodyAsText())
        assertEquals("UGC 1810", body.obj?.mainId)

        source.answer = ResolveOutcome.NotFound
        assertEquals(HttpStatusCode.NotFound, client.get("/v1/objects/resolve?name=Notreal").status)
        source.answer = ResolveOutcome.Unavailable("down")
        assertEquals(HttpStatusCode.ServiceUnavailable, client.get("/v1/objects/resolve?name=Other").status)
    }

    @Test
    fun badNamesAreRefusedBeforeAnyLookup() = testApplication {
        api()
        assertEquals(HttpStatusCode.BadRequest, client.get("/v1/objects/resolve").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/v1/objects/resolve?name=%3Cscript%3E").status)
        assertEquals(0, source.calls)
    }

    @Test
    fun perInstallLimitWithRetryAfter() = testApplication {
        api(perInstall = 2)
        repeat(2) { client.get("/v1/objects/resolve?name=M31") { header(INSTALL_ID_HEADER, installId) } }
        val refused = client.get("/v1/objects/resolve?name=M31") { header(INSTALL_ID_HEADER, installId) }
        assertEquals(HttpStatusCode.TooManyRequests, refused.status)
        assertEquals((60 * 60).toString(), refused.headers[HttpHeaders.RetryAfter])
    }

    @Test
    fun withoutAValidInstallIdTheAddressLimitApplies() = testApplication {
        api(perAddress = 1)
        client.get("/v1/objects/resolve?name=M31") { header(INSTALL_ID_HEADER, "not-a-uuid"); header(HttpHeaders.XForwardedFor, "203.0.113.9") }
        val refused = client.get("/v1/objects/resolve?name=M31") { header(HttpHeaders.XForwardedFor, "198.51.100.1, 203.0.113.9") }
        assertEquals(HttpStatusCode.TooManyRequests, refused.status, "the caller-supplied first entry must not change the address")
    }

    @Test
    fun enforcedAppCheckRefusesCallersWithoutAValidToken() = testApplication {
        api(mode = AppCheckMode.ENFORCE, verifier = { token -> if (token == "good") AppCheckResult.Valid("app") else AppCheckResult.Invalid("bad") })
        assertEquals(HttpStatusCode.Unauthorized, client.get("/v1/objects/resolve?name=M31").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/v1/objects/resolve?name=M31") { header(FirebaseAppCheckVerifier.HEADER, "forged") }.status)
        assertEquals(HttpStatusCode.OK, client.get("/v1/objects/resolve?name=Wizard%20Nebula") { header(FirebaseAppCheckVerifier.HEADER, "good") }.status)
    }

    @Test
    fun monitoredAppCheckOnlyLogs() = testApplication {
        api(mode = AppCheckMode.MONITOR)
        assertEquals(HttpStatusCode.OK, client.get("/v1/objects/resolve?name=Wizard%20Nebula").status)
    }

    @Test
    fun healthCheck() = testApplication {
        api()
        assertTrue(client.get("/health").bodyAsText() == "ok")
    }
}
