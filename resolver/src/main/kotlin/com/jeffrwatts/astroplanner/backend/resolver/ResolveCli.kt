package com.jeffrwatts.astroplanner.backend.resolver

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.system.exitProcess

const val USER_AGENT = "AstroPlanner (+https://github.com/jeffrwatts/AstroPlanner)"
const val CATALOG_FEED_URL = "https://storage.googleapis.com/astroplanner-sky-images/catalog/v2/catalog.json"

/** The chain in the order the service uses: our catalog, OpenNGC, then SIMBAD and NED. */
fun defaultChain(client: HttpClient, catalog: CatalogResolver) =
    ResolverChain(listOf(catalog, OpenNgcResolver.bundled(), SimbadResolver(client), NedResolver(client)))

fun resolverHttpClient() = HttpClient(CIO) {
    install(HttpTimeout) { requestTimeoutMillis = 8_000 }
    followRedirects = true
    defaultRequest { headers.append(HttpHeaders.UserAgent, USER_AGENT) }
}

/** Usage: `resolve <name>`. Prints each source's answer and the object found, as JSON. */
fun main(args: Array<String>) {
    val name = ObjectName.parse(args.joinToString(" ")) ?: run {
        System.err.println("Usage: resolve <name> (at most ${ObjectName.MAX_LENGTH} characters: letters, digits, spaces and +-.'()[]_/*:)")
        exitProcess(2)
    }
    val result = runBlocking {
        resolverHttpClient().use { client ->
            val catalog = CatalogResolver.fromFeed(client.get(CATALOG_FEED_URL).bodyAsText())
            defaultChain(client, catalog).resolve(name)
        }
    }
    result.attempts.forEach { println("${it.resolver}: ${it.outcome}") }
    val pretty = Json { prettyPrint = true }
    when (val outcome = result.outcome) {
        is ResolveOutcome.Found -> println(pretty.encodeToString(ResolvedObject.serializer(), outcome.obj))
        ResolveOutcome.NotFound -> { println("Not found."); exitProcess(1) }
        is ResolveOutcome.Unavailable -> { println("Unavailable: ${outcome.reason}"); exitProcess(3) }
    }
}
