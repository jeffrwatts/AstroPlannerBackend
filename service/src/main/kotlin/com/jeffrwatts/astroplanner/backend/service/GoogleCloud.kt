package com.jeffrwatts.astroplanner.backend.service

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** An OAuth access token for Google APIs, as the service's own service account. */
fun interface AccessTokens {
    suspend fun token(): String
}

/**
 * Tokens from the Cloud Run metadata server: the service account the service runs as, with no key
 * anywhere. Kept until a minute before they expire.
 */
class MetadataAccessTokens(private val client: HttpClient, private val clock: Clock = Clock.System) : AccessTokens {
    @Serializable
    private data class TokenResponse(@SerialName("access_token") val accessToken: String, @SerialName("expires_in") val expiresIn: Long)

    private val mutex = Mutex()
    private var cached: Pair<String, Instant>? = null

    override suspend fun token(): String = mutex.withLock {
        cached?.takeIf { clock.now() < it.second }?.let { return it.first }
        val response = client.get(URL) { header("Metadata-Flavor", "Google") }
        check(response.status.isSuccess()) { "metadata server: HTTP ${response.status.value}" }
        val parsed = json.decodeFromString<TokenResponse>(response.bodyAsText())
        cached = parsed.accessToken to clock.now() + (parsed.expiresIn - 60).coerceAtLeast(0).seconds
        parsed.accessToken
    }

    private companion object {
        const val URL = "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token"
        val json = Json { ignoreUnknownKeys = true }
    }
}
