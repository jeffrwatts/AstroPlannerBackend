package com.jeffrwatts.astroplanner.backend.service

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MetadataAccessTokensTest {
    @Test
    fun asksTheMetadataServerForTheDefaultServiceAccountsToken() = runTest {
        val seen = mutableListOf<String>()
        val engine = MockEngine { request ->
            seen += request.url.toString()
            assertEquals("Google", request.headers["Metadata-Flavor"])
            respond(
                """{"access_token":"t1","expires_in":3599,"token_type":"Bearer"}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val tokens = MetadataAccessTokens(HttpClient(engine))

        assertEquals("t1", tokens.token())
        assertEquals("t1", tokens.token())
        assertEquals(
            listOf("http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token"),
            seen,
        )
    }
}
