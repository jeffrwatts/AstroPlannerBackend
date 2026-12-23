package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.resolver.CatalogResolver
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * The app's catalog (`specs/catalog-v2.md`, published to the bucket by `:catalog`), loaded at start and refreshed every few hours. Until the first load
 * succeeds the catalog is empty, and lookups go to the store and outside sources instead.
 */
class CatalogSource(private val client: HttpClient, private val url: String) {
    private val log = LoggerFactory.getLogger(CatalogSource::class.java)

    @Volatile
    var current: CatalogResolver = CatalogResolver(emptyList())
        private set

    fun start(scope: CoroutineScope) = scope.launch {
        while (true) {
            val loaded = load()
            delay(if (loaded) 6.hours else 5.minutes)
        }
    }

    suspend fun load(): Boolean = try {
        val response = client.get(url)
        check(response.status.isSuccess()) { "HTTP ${response.status.value}" }
        current = CatalogResolver.fromFeed(response.bodyAsText())
        log.info("catalog loaded from {}", url)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("catalog load failed: {}", e.message)
        false
    }
}
