package com.jeffrwatts.astroplanner.backend.resolver

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf

/** A reply recorded from the real service on 2026-12-22 (`src/test/resources/recorded/`). */
fun recorded(file: String): String =
    requireNotNull(object {}.javaClass.getResource("/recorded/$file")) { "no recording $file" }.readText()

fun name(text: String) = requireNotNull(ObjectName.parse(text))

fun mockClient(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
    HttpClient(MockEngine(handler)) { followRedirects = true }

fun MockRequestHandleScope.ok(body: String, contentType: String = "text/xml") =
    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, contentType))
