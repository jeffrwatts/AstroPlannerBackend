package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.photometry.Variable
import com.jeffrwatts.astroplanner.backend.photometry.VariableFile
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
 * The published variable list (specs/variables-v1.md), loaded at start and refreshed every few hours.
 * Only stars on it can be prepared, which bounds what anyone can ask of AAVSO. Until the first load
 * succeeds it is empty and every star request is answered as unavailable.
 */
class VariableListSource(private val client: HttpClient, private val url: String) {
    private val log = LoggerFactory.getLogger(VariableListSource::class.java)

    @Volatile
    var current: Map<String, Variable> = emptyMap()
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
        val file = starJson.decodeFromString(VariableFile.serializer(), response.bodyAsText())
        check(file.version == 1) { "variables.json version ${file.version}" }
        current = file.variables.associateBy { it.id }
        log.info("variable list {} loaded: {} stars", file.vsxVersion, current.size)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("variable list load failed: {}", e.message)
        false
    }
}
