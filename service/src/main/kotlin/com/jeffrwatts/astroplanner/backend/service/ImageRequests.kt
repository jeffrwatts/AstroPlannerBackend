package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.skyimages.FramedImage
import com.jeffrwatts.astroplanner.backend.skyimages.ImageBucket
import com.jeffrwatts.astroplanner.backend.skyimages.framedImagePath
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64
import java.util.UUID

/** A request for one object's survey images (`specs/image-requests.md`), the data of a Pub/Sub message. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ImageRequest(
    @EncodeDefault val version: Int = 1,
    val raDegrees: Double,
    val decDegrees: Double,
    val frameArcmin: Int,
    val name: String,
    /** For logs only: `lookup`, `photometry`, `campaigns` or `replay`. */
    val requestedBy: String,
) {
    /** Why the request can never succeed, or null when it is valid. */
    fun problem(): String? = when {
        version != 1 -> "version $version"
        !raDegrees.isFinite() || raDegrees < 0.0 || raDegrees >= 360.0 -> "right ascension $raDegrees"
        !decDegrees.isFinite() || decDegrees !in -90.0..90.0 -> "declination $decDegrees"
        frameArcmin !in 3..300 -> "frame $frameArcmin"
        else -> null
    }

    /** The hero's path: the message's `imagePath` attribute, so logs show which object a request is for. */
    fun heroPath(): String = framedImagePath(raDegrees, decDegrees, frameArcmin, FramedImage.HERO)
}

/** Sends image requests to the worker; a failure throws, and the caller logs it. */
fun interface ImageRequestPublisher {
    suspend fun publish(request: ImageRequest)
}

/** Pub/Sub over its REST API, as the service account the instance runs as. */
class PubSubImageRequestPublisher(
    private val client: HttpClient,
    private val tokens: AccessTokens,
    /** `projects/<p>/topics/<t>`. */
    private val topic: String,
) : ImageRequestPublisher {
    override suspend fun publish(request: ImageRequest) {
        val data = Base64.getEncoder().encodeToString(starJson.encodeToString(ImageRequest.serializer(), request).toByteArray())
        val body = buildJsonObject {
            putJsonArray("messages") {
                add(
                    buildJsonObject {
                        put("data", data)
                        putJsonObject("attributes") { put("imagePath", request.heroPath()) }
                    },
                )
            }
        }
        val response = client.post("https://pubsub.googleapis.com/v1/$topic:publish") {
            bearerAuth(tokens.token())
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        check(response.status.isSuccess()) { "publish ${request.heroPath()}: HTTP ${response.status.value} ${response.bodyAsText().take(200)}" }
    }
}

/** What Pub/Sub's push subscription posts: the message, base64 data and attributes. */
@Serializable
data class PushEnvelope(val message: PushMessage, val subscription: String = "", val deliveryAttempt: Int? = null)

@Serializable
data class PushMessage(val data: String = "", val attributes: Map<String, String> = emptyMap(), val messageId: String = "")

/**
 * The sky-image folders in the public bucket through the Cloud Storage JSON API. Checks and reads
 * need no credentials (the bucket is public) and bypass the edge cache. Writes use [tokens], only
 * create (`ifGenerationMatch=0`) and are only allowed under `dss2color/` (ops/setup-sky-image-worker.sh).
 */
class GcsImageBucket(private val client: HttpClient, private val bucket: String, private val tokens: AccessTokens) : ImageBucket {

    override suspend fun exists(path: String): Boolean {
        val response = client.get("$API/storage/v1/b/$bucket/o/${path.encodeURLParameter()}")
        if (response.status == HttpStatusCode.NotFound) return false
        check(response.status.isSuccess()) { "check $path: HTTP ${response.status.value}" }
        return true
    }

    override suspend fun read(path: String): ByteArray? {
        val response = client.get("$API/storage/v1/b/$bucket/o/${path.encodeURLParameter()}?alt=media")
        if (response.status == HttpStatusCode.NotFound) return null
        check(response.status.isSuccess()) { "read $path: HTTP ${response.status.value}" }
        return response.bodyAsBytes()
    }

    override suspend fun create(path: String, jpeg: ByteArray): Boolean {
        val boundary = "image-" + UUID.randomUUID()
        val metadata = buildJsonObject {
            put("name", path)
            put("contentType", IMAGE_CONTENT_TYPE)
            // As the Sky images workflow uploads them: an image's URL never changes what it serves.
            put("cacheControl", "public, max-age=31536000, immutable")
        }
        // GCS refuses an upload whose media part's type differs from the metadata's contentType.
        val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
            "--$boundary\r\nContent-Type: $IMAGE_CONTENT_TYPE\r\n\r\n"
        val body = head.toByteArray() + jpeg + "\r\n--$boundary--\r\n".toByteArray()
        val response = client.post("$API/upload/storage/v1/b/$bucket/o?uploadType=multipart&ifGenerationMatch=0") {
            bearerAuth(tokens.token())
            setBody(ByteArrayContent(body, ContentType.parse("multipart/related; boundary=$boundary")))
        }
        return when {
            response.status.isSuccess() -> true
            response.status == HttpStatusCode.PreconditionFailed -> false
            else -> error("write $path: HTTP ${response.status.value} ${response.bodyAsText().take(200)}")
        }
    }

    internal companion object {
        private const val API = "https://storage.googleapis.com"
        const val IMAGE_CONTENT_TYPE = "image/jpeg"
    }
}
