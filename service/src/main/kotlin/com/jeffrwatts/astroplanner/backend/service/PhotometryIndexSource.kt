package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.photometry.Campaigns
import com.jeffrwatts.astroplanner.backend.photometry.IndexFile
import com.jeffrwatts.astroplanner.backend.photometry.variables
import com.jeffrwatts.astroplanner.backend.photometry.Kind
import com.jeffrwatts.astroplanner.backend.photometry.Variable
import com.jeffrwatts.astroplanner.backend.photometry.toVariable
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.zip.GZIPInputStream
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * A published list of stars the worker may prepare, loaded at start and refreshed every few hours: the
 * photometry index's variables ([index], specs/photometry-index-v1.md) or the campaign targets
 * ([campaigns], specs/photometry-campaigns-v1.md). Only stars on these lists can be prepared, which
 * bounds what anyone can ask of AAVSO. Until the first load succeeds a list is empty.
 *
 * Cloud Run gives an instance little CPU between requests, so a load started in the background can
 * stall; [ensureLoaded] lets a request that needs the list load it while it holds the CPU. The file
 * is fetched gzip-compressed (about 0.8 MB instead of 4.8 MB) with its own, longer timeout.
 */
class PhotometryIndexSource(
    private val client: HttpClient,
    private val url: String,
    private val label: String = "photometry index",
    private val parse: (String) -> Map<String, Variable> = ::indexVariables,
) {
    private val log = LoggerFactory.getLogger(PhotometryIndexSource::class.java)

    @Volatile
    var current: Map<String, Variable> = emptyMap()
        private set

    private val loading = Mutex()

    fun start(scope: CoroutineScope) = scope.launch {
        while (true) {
            val loaded = loading.withLock { load() }
            delay(if (loaded) 6.hours else 1.minutes)
        }
    }

    @Volatile
    private var loadedAt: kotlin.time.TimeMark? = null

    /**
     * Loads the list again if the last load is older than [minAge]: for a star the list doesn't have,
     * which may have been published since. The age bounds how often a stream of unknown ids can reload.
     */
    suspend fun reloadIfOlderThan(minAge: kotlin.time.Duration) {
        loading.withLock { if (loadedAt?.let { it.elapsedNow() < minAge } != true) load() }
    }

    /** Loads the list now unless it is loaded; callers arriving during a load wait for that one. */
    suspend fun ensureLoaded() {
        if (current.isNotEmpty()) return
        loading.withLock { if (current.isEmpty()) load() }
    }

    private suspend fun load(): Boolean = try {
        val response = client.get(url) {
            header(HttpHeaders.AcceptEncoding, "gzip")
            timeout { requestTimeoutMillis = LOAD_TIMEOUT_MILLIS }
        }
        check(response.status.isSuccess()) { "HTTP ${response.status.value}" }
        val bytes = response.bodyAsBytes()
        val gzipped = response.headers[HttpHeaders.ContentEncoding]?.equals("gzip", ignoreCase = true) == true
        val text = (if (gzipped) GZIPInputStream(bytes.inputStream()).use { it.readBytes() } else bytes).decodeToString()
        current = parse(text)
        loadedAt = kotlin.time.TimeSource.Monotonic.markNow()
        log.info("{} loaded: {} stars", label, current.size)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("{} load failed: {}", label, e.message)
        false
    }

    companion object {
        private const val LOAD_TIMEOUT_MILLIS = 60_000L

        /** The index's variables. */
        fun indexVariables(text: String): Map<String, Variable> {
            val file = starJson.decodeFromString(IndexFile.serializer(), text)
            check(file.version == 1) { "index.json version ${file.version}" }
            return file.targets.filter { it.kind == Kind.VARIABLE }.associate { it.id to it.toVariable() }
        }

        /** The campaigns' resolved targets. */
        fun campaignVariables(text: String): Map<String, Variable> {
            val file = Campaigns.parse(text)
            check(file.version == 1) { "campaigns.json version ${file.version}" }
            return file.variables()
        }

        fun campaigns(client: HttpClient, url: String) = PhotometryIndexSource(client, url, "campaigns", ::campaignVariables)
    }
}
