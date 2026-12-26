package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.skyimages.ImageBucket
import com.jeffrwatts.astroplanner.backend.skyimages.ObjectImageMaker
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

class ImageWorkerTest {
    private val dyPeg = ImageRequest(raDegrees = 347.1405, decDegrees = 17.2031, frameArcmin = 30, name = "DY Peg", requestedBy = "photometry")

    private fun push(request: String) =
        """{"message":{"data":"${Base64.getEncoder().encodeToString(request.toByteArray())}","attributes":{},"messageId":"1"},"subscription":"projects/p/subscriptions/s"}"""

    private fun push(request: ImageRequest) = push(starJson.encodeToString(ImageRequest.serializer(), request))

    /** A bucket that has everything, so the maker asks nothing of hips2fits; or one whose checks fail. */
    private class Bucket(val failing: Boolean = false) : ImageBucket {
        val checked = mutableListOf<String>()
        override suspend fun exists(path: String): Boolean {
            check(!failing) { "check $path: HTTP 503" }
            checked += path
            return true
        }
        override suspend fun read(path: String): ByteArray? = null
        override suspend fun create(path: String, jpeg: ByteArray) = false
    }

    private fun maker(bucket: ImageBucket) =
        ObjectImageMaker(HttpClient(MockEngine { error("no outside request expected") }), bucket, Duration.ZERO)

    @Test
    fun aRequestIsDoneAndAcknowledged() = testApplication {
        val bucket = Bucket()
        application { imageWorkerApi(maker(bucket)) }

        assertEquals(HttpStatusCode.NoContent, client.post(IMAGE_REQUESTS_PATH) { setBody(push(dyPeg)) }.status)
        assertEquals(
            listOf(
                "dss2color/hero/30arcmin/347.1405_17.2031.jpg",
                "dss2color/thumb/30arcmin/347.1405_17.2031.jpg",
                "dss2color/5deg/347.1405_17.2031.jpg",
                "dss2color/10deg/347.1405_17.2031.jpg",
            ),
            bucket.checked,
        )
    }

    @Test
    fun aFailureAsksPubSubToRetry() = testApplication {
        application { imageWorkerApi(maker(Bucket(failing = true))) }

        assertEquals(HttpStatusCode.InternalServerError, client.post(IMAGE_REQUESTS_PATH) { setBody(push(dyPeg)) }.status)
    }

    @Test
    fun aRequestThatCanNeverSucceedIsAcknowledgedAndDropped() = testApplication {
        val bucket = Bucket()
        application { imageWorkerApi(maker(bucket)) }

        for (body in listOf(push(dyPeg.copy(version = 2)), push(dyPeg.copy(decDegrees = 91.0)), push(dyPeg.copy(frameArcmin = 0)), push("not json"), "{}")) {
            assertEquals(HttpStatusCode.NoContent, client.post(IMAGE_REQUESTS_PATH) { setBody(body) }.status, body)
        }
        assertTrue(bucket.checked.isEmpty())
    }

    @Test
    fun validation() {
        assertNull(dyPeg.problem())
        assertEquals("right ascension 360.0", dyPeg.copy(raDegrees = 360.0).problem())
        assertEquals("frame 301", dyPeg.copy(frameArcmin = 301).problem())
    }

    @Test
    fun publishingSendsTheRequestWithItsHeroPath() = runTest {
        var url = ""
        var body = ""
        var auth: String? = null
        val engine = MockEngine { request ->
            url = request.url.toString()
            auth = request.headers["Authorization"]
            body = String(request.body.toByteArray())
            respond("""{"messageIds":["1"]}""", HttpStatusCode.OK)
        }
        PubSubImageRequestPublisher(HttpClient(engine), { "t" }, "projects/p/topics/sky-image-requests").publish(dyPeg)

        assertEquals("https://pubsub.googleapis.com/v1/projects/p/topics/sky-image-requests:publish", url)
        assertEquals("Bearer t", auth)
        val message = Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray.single().jsonObject
        assertEquals("dss2color/hero/30arcmin/347.1405_17.2031.jpg", message["attributes"]!!.jsonObject["imagePath"]!!.jsonPrimitive.content)
        val data = String(Base64.getDecoder().decode(message["data"]!!.jsonPrimitive.content))
        assertEquals(dyPeg, starJson.decodeFromString(ImageRequest.serializer(), data))
    }

    @Test
    fun theBucketCreatesOnlyWithTheMetadatasExactTypeAndReportsWhatWasThere() = runTest {
        val requests = mutableListOf<String>()
        var uploaded = ByteArray(0)
        val engine = MockEngine { request ->
            val u = request.url.toString()
            requests += "${request.method.value} $u"
            when {
                request.method == HttpMethod.Get && "missing" in u -> respond("", HttpStatusCode.NotFound)
                request.method == HttpMethod.Get -> respond(byteArrayOf(1, 2, 3), HttpStatusCode.OK)
                "there" in String(request.body.toByteArray()) -> respond("", HttpStatusCode.PreconditionFailed)
                else -> { uploaded = request.body.toByteArray(); respond("{}", HttpStatusCode.OK) }
            }
        }
        val bucket = GcsImageBucket(HttpClient(engine), "bucket", { "t" })

        assertFalse(bucket.exists("dss2color/5deg/missing.jpg"))
        assertTrue(bucket.exists("dss2color/5deg/a.jpg"))
        assertContentEquals(byteArrayOf(1, 2, 3), bucket.read("dss2color/5deg/a.jpg"))
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00, 0x7F, 0xFF.toByte(), 0xD9.toByte())
        assertTrue(bucket.create("dss2color/5deg/a.jpg", jpeg))
        assertFalse(bucket.create("dss2color/5deg/there.jpg", jpeg))

        assertEquals("GET https://storage.googleapis.com/storage/v1/b/bucket/o/dss2color%2F5deg%2Fmissing.jpg", requests[0])
        assertTrue(requests[3].startsWith("POST https://storage.googleapis.com/upload/storage/v1/b/bucket/o?uploadType=multipart&ifGenerationMatch=0"))
        val text = String(uploaded, Charsets.ISO_8859_1)
        assertTrue("\"contentType\":\"image/jpeg\"" in text)
        assertTrue("\r\nContent-Type: image/jpeg\r\n\r\n" in text)
        assertTrue("\"cacheControl\":\"public, max-age=31536000, immutable\"" in text)
        // The image's bytes go through unchanged, not as text.
        val start = text.indexOf("Content-Type: image/jpeg\r\n\r\n") + "Content-Type: image/jpeg\r\n\r\n".length
        assertContentEquals(jpeg, uploaded.copyOfRange(start, start + jpeg.size))
    }
}
