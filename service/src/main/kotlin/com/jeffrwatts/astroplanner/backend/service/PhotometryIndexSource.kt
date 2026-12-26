package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.photometry.IndexFile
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
 * The variables of the published photometry index (specs/photometry-index-v1.md), loaded at start and
 * refreshed every few hours. Only stars on it can be prepared, which bounds what anyone can ask of
 * AAVSO. Until the first load succeeds it is empty and the worker answers that it is not ready.
 *
 * Cloud Run gives an instance little CPU between requests, so a load started in the background can
 * stall; [ensureLoaded] lets a request that needs the list load it while it holds the CPU. The file
 * is fetched gzip-compressed (about 0.8 MB instead of 4.8 MB) with its own, longer timeout.
 */
class PhotometryIndexSource(private val client: HttpClient, private val url: String) {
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
        val file = starJson.decodeFromString(IndexFile.serializer(), text)
        check(file.version == 1) { "index.json version ${file.version}" }
        current = file.targets.filter { it.kind == Kind.VARIABLE }.associate { it.id to it.toVariable() }
        log.info("photometry index {} loaded: {} variables", file.vsxVersion, current.size)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("photometry index load failed: {}", e.message)
        false
    }

    private companion object {
        const val LOAD_TIMEOUT_MILLIS = 60_000L
    }
}
