package com.jeffrwatts.astroplanner.backend.service

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A file as stored, with the generation a conditional write must match. */
data class StoredFile(val text: String, val generation: Long)

enum class WriteResult {
    WRITTEN,

    /** Someone wrote the file since it was read (or created it first); nothing was written. */
    CHANGED_MEANWHILE,
}

/**
 * The prepared star files and raw VSP answers (specs/photometry-stars-v1.md). Reads and writes are
 * by full object path; every write is conditional, so two writers never overwrite each other.
 */
interface StarStore {
    suspend fun read(path: String): StoredFile?

    /** Writes [text] if the object is still at [ifGeneration]; 0 means it must not exist yet. */
    suspend fun write(path: String, text: String, ifGeneration: Long): WriteResult
}

/**
 * The public bucket through the Cloud Storage JSON API. Reads need no credentials (the bucket is
 * public) and bypass the edge cache, so a file written a moment ago is seen at once. Writes use
 * [tokens] and are only allowed under the star prefixes (ops/setup-photometry-preparation.sh).
 */
class GcsStarStore(private val client: HttpClient, private val bucket: String, private val tokens: AccessTokens?) : StarStore {

    override suspend fun read(path: String): StoredFile? {
        val response = client.get("$API/storage/v1/b/$bucket/o/${path.encodeURLParameter()}?alt=media")
        if (response.status == HttpStatusCode.NotFound) return null
        check(response.status.isSuccess()) { "read $path: HTTP ${response.status.value}" }
        val generation = response.headers["x-goog-generation"]?.toLongOrNull() ?: error("read $path: no generation")
        return StoredFile(response.bodyAsText(), generation)
    }

    override suspend fun write(path: String, text: String, ifGeneration: Long): WriteResult {
        val token = checkNotNull(tokens) { "this instance has no credentials to write" }.token()
        val boundary = "star-" + UUID.randomUUID()
        val metadata = buildJsonObject {
            put("name", path)
            put("contentType", FILE_CONTENT_TYPE)
            // The app gets a star from the lookup service, never from the edge cache; short in case someone browses.
            put("cacheControl", "public, max-age=300")
        }
        // GCS refuses an upload whose media part's type differs from the metadata's contentType, even in case alone.
        val body = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
            "--$boundary\r\nContent-Type: $FILE_CONTENT_TYPE\r\n\r\n$text\r\n--$boundary--\r\n"
        val response = client.post("$API/upload/storage/v1/b/$bucket/o?uploadType=multipart&ifGenerationMatch=$ifGeneration") {
            bearerAuth(token)
            setBody(io.ktor.http.content.TextContent(body, ContentType.parse("multipart/related; boundary=$boundary")))
        }
        return when {
            response.status.isSuccess() -> WriteResult.WRITTEN
            response.status == HttpStatusCode.PreconditionFailed -> WriteResult.CHANGED_MEANWHILE
            else -> error("write $path: HTTP ${response.status.value} ${response.bodyAsText().take(200)}")
        }
    }

    internal companion object {
        private const val API = "https://storage.googleapis.com"
        const val FILE_CONTENT_TYPE = "application/json; charset=utf-8"
    }
}

/** For local runs and tests: generations count up from 1 per path. */
class InMemoryStarStore : StarStore {
    val files = ConcurrentHashMap<String, StoredFile>()

    override suspend fun read(path: String) = files[path]

    override suspend fun write(path: String, text: String, ifGeneration: Long): WriteResult {
        val current = files[path]?.generation ?: 0
        if (current != ifGeneration) return WriteResult.CHANGED_MEANWHILE
        files[path] = StoredFile(text, current + 1)
        return WriteResult.WRITTEN
    }
}

internal val starJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
