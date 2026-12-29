package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.photometry.EpochKind
import com.jeffrwatts.astroplanner.backend.photometry.Variable
import com.jeffrwatts.astroplanner.backend.resolver.ResolveOutcome
import com.jeffrwatts.astroplanner.backend.resolver.ResolverChain
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The prepare route (app ADR 0033), the worker route, the Cloud Tasks client and the bucket store. */
class PrepareApiTest {
    private val clock = TestClock()
    private val star = Variable("vsx136545", 136545, "MP UMa", 11.34, 39.35, "DSCT", 11.74, 11.85, "V", 0.0712805, 5e-8, 2456824.769, EpochKind.MAX)
    private val store = InMemoryStarStore()
    private val queue = InMemoryPrepareQueue()

    private fun io.ktor.server.testing.ApplicationTestBuilder.lookup(mode: AppCheckMode = AppCheckMode.OFF, perDay: Int = 100) = application {
        lookupApi(
            service = ResolveService({ CATALOG }, ScriptedSource(ResolveOutcome.NotFound), ResolverChain(emptyList()), InMemoryResolvedNameStore(), true, RateLimiter(100, 1.minutes, clock), clock),
            appCheck = { AppCheckResult.Missing },
            appCheckMode = mode,
            installLimiter = RateLimiter(100, 1.hours, clock),
            addressLimiter = RateLimiter(100, 1.hours, clock),
            prepare = PrepareRequests({ setOf(star.id) }, store, queue, RateLimiter(perDay, PrepareRequests.DAY, clock)),
        )
    }

    @Test
    fun aNewStarIsQueuedOnceAndAnswered202WithNoBody() = testApplication {
        lookup()
        val first = client.post("/v1/prepare/vsx136545")
        assertEquals(HttpStatusCode.Accepted, first.status)
        assertEquals("", first.bodyAsText())
        assertEquals(HttpStatusCode.Accepted, client.post("/v1/prepare/vsx136545").status)
        assertEquals(mapOf("vsx136545" to "vsx136545"), queue.tasks.toMap())
    }

    @Test
    fun aPreparedStarIsAcceptedWithoutQueueingOrUsingTheQuota() = testApplication {
        lookup(perDay = 1)
        StarPreparer({ mapOf(star.id to star) }, { _, _, _ -> VSP_ANSWER }, store, clock).prepare(star.id)
        repeat(3) { assertEquals(HttpStatusCode.Accepted, client.post("/v1/prepare/vsx136545").status) }
        assertTrue(queue.tasks.isEmpty())
    }

    @Test
    fun theDailyQuotaStopsNewStars() = testApplication {
        application {
            lookupApi(
                service = ResolveService({ CATALOG }, ScriptedSource(ResolveOutcome.NotFound), ResolverChain(emptyList()), InMemoryResolvedNameStore(), true, RateLimiter(100, 1.minutes, clock), clock),
                appCheck = { AppCheckResult.Missing },
                appCheckMode = AppCheckMode.OFF,
                installLimiter = RateLimiter(100, 1.hours, clock),
                addressLimiter = RateLimiter(100, 1.hours, clock),
                prepare = PrepareRequests({ setOf("vsx1", "vsx2") }, store, queue, RateLimiter(1, PrepareRequests.DAY, clock)),
            )
        }
        assertEquals(HttpStatusCode.Accepted, client.post("/v1/prepare/vsx1").status)
        val refused = client.post("/v1/prepare/vsx2")
        assertEquals(HttpStatusCode.TooManyRequests, refused.status)
        assertEquals((6 * 3600).toString(), refused.headers[HttpHeaders.RetryAfter])
        assertEquals(HttpStatusCode.Accepted, client.post("/v1/prepare/vsx1").status, "a star already queued costs nothing")
        assertEquals(setOf("vsx1"), queue.tasks.keys)
    }

    @Test
    fun badAndUnknownIds() = testApplication {
        lookup()
        assertEquals(HttpStatusCode.BadRequest, client.post("/v1/prepare/mpuma").status)
        assertEquals(HttpStatusCode.BadRequest, client.post("/v1/prepare/sa98").status)
        assertEquals(HttpStatusCode.NotFound, client.post("/v1/prepare/vsx7").status)
        assertTrue(queue.tasks.isEmpty())
    }

    @Test
    fun appCheckGuardsPreparation() = testApplication {
        lookup(AppCheckMode.ENFORCE)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/v1/prepare/vsx136545").status)
        assertTrue(queue.tasks.isEmpty())
    }

    @Test
    fun beforeTheIndexLoadsOrWhenTheQueueFailsItIsUnavailable() = runTest {
        assertEquals(PrepareAnswer.Unavailable, PrepareRequests({ emptySet() }, store, queue, RateLimiter(10, PrepareRequests.DAY, clock)).request("vsx136545"))
        val broken = PrepareRequests({ setOf(star.id) }, store, PrepareQueue { _, _ -> error("HTTP 500") }, RateLimiter(10, PrepareRequests.DAY, clock))
        assertEquals(PrepareAnswer.Unavailable, broken.request(star.id))
    }

    @Test
    fun theWorkerAnswers503ForRetriesAnd200OtherwiseOnce() = testApplication {
        var vspUp = false
        val preparer = StarPreparer({ mapOf(star.id to star) }, { _, _, _ ->
            check(vspUp) { "HTTP 503" }
            VSP_ANSWER
        }, store, clock)
        application { workerApi(preparer, ready = { true }) }

        assertEquals(HttpStatusCode.ServiceUnavailable, client.post(WORKER_PATH) { setBody("""{"id":"vsx136545"}""") }.status)
        vspUp = true
        val done = client.post(WORKER_PATH) { setBody("""{"id":"vsx136545"}""") }
        assertEquals(HttpStatusCode.OK, done.status)
        assertEquals("WRITTEN", done.bodyAsText())
        assertEquals(HttpStatusCode.OK, client.post(WORKER_PATH) { setBody("not json") }.status, "never retried")
    }

    @Test
    fun onlyTheQueuesLastAttemptGivesUp() {
        assertFalse(isLastAttempt(null))
        assertFalse(isLastAttempt("0"))
        assertFalse(isLastAttempt("${PREPARE_MAX_ATTEMPTS - 2}"))
        assertTrue(isLastAttempt("${PREPARE_MAX_ATTEMPTS - 1}"))
        assertTrue(isLastAttempt("$PREPARE_MAX_ATTEMPTS"))
        assertFalse(isLastAttempt("not a number"))
    }

    @Test
    fun theLastAttemptStillAnswers503() = testApplication {
        val preparer = StarPreparer({ mapOf(star.id to star) }, { _, _, _ -> error("HTTP 503") }, store, clock)
        application { workerApi(preparer, ready = { true }) }

        val last = client.post(WORKER_PATH) {
            header(TASK_RETRY_COUNT_HEADER, "${PREPARE_MAX_ATTEMPTS - 1}")
            setBody("""{"id":"vsx136545"}""")
        }
        assertEquals(HttpStatusCode.ServiceUnavailable, last.status)
    }

    @Test
    fun cloudTasksGetsANamedTaskSignedForTheWorker() = runTest {
        var sent: Pair<String, String>? = null
        val engine = MockEngine { request ->
            sent = request.url.toString() to String(request.body.toByteArray())
            if (sent!!.second.contains("vsx2")) respond("""{"error":{"code":409}}""", HttpStatusCode.Conflict)
            else respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val queue = CloudTasksQueue(io.ktor.client.HttpClient(engine), { "token" }, "projects/p/locations/l/queues/q", "https://worker.example", "tasks@p.iam.gserviceaccount.com")

        assertEquals(EnqueueResult.QUEUED, queue.enqueue("vsx136545-202703", "vsx136545"))
        val (url, body) = sent!!
        assertEquals("https://cloudtasks.googleapis.com/v2/projects/p/locations/l/queues/q/tasks", url)
        val task = Json.parseToJsonElement(body).jsonObject["task"]!!.jsonObject
        assertEquals("projects/p/locations/l/queues/q/tasks/vsx136545-202703", task["name"]!!.jsonPrimitive.content)
        val http = task["httpRequest"]!!.jsonObject
        assertEquals("https://worker.example/tasks/prepare-star", http["url"]!!.jsonPrimitive.content)
        assertEquals("""{"id":"vsx136545"}""", String(Base64.getDecoder().decode(http["body"]!!.jsonPrimitive.content)))
        assertEquals("tasks@p.iam.gserviceaccount.com", http["oidcToken"]!!.jsonObject["serviceAccountEmail"]!!.jsonPrimitive.content)

        assertEquals(EnqueueResult.ALREADY_QUEUED, queue.enqueue("vsx2", "vsx2"))
    }

    @Test
    fun theBucketIsWrittenConditionallyAndReadWithItsGeneration() = runTest {
        val requests = mutableListOf<String>()
        val engine = MockEngine { request ->
            requests += "${request.method.value} ${request.url}"
            when {
                request.method == HttpMethod.Get && "missing" in request.url.toString() -> respond("", HttpStatusCode.NotFound)
                request.method == HttpMethod.Get -> respond("""{"x":1}""", HttpStatusCode.OK, headersOf("x-goog-generation", "42"))
                "ifGenerationMatch=0" in request.url.toString() -> respond("", HttpStatusCode.PreconditionFailed)
                else -> respond("{}", HttpStatusCode.OK)
            }
        }
        val gcs = GcsStarStore(io.ktor.client.HttpClient(engine), "bucket", { "token" })

        assertEquals(StoredFile("""{"x":1}""", 42), gcs.read("photometry/v1/stars/vsx1.json"))
        assertEquals(null, gcs.read("photometry/v1/stars/missing.json"))
        assertEquals(WriteResult.WRITTEN, gcs.write("photometry/v1/stars/vsx1.json", "{}", 42))
        assertEquals(WriteResult.CHANGED_MEANWHILE, gcs.write("photometry/v1/stars/vsx1.json", "{}", 0))
        assertEquals("GET https://storage.googleapis.com/storage/v1/b/bucket/o/photometry%2Fv1%2Fstars%2Fvsx1.json?alt=media", requests[0])
        assertTrue(requests[2].startsWith("POST https://storage.googleapis.com/upload/storage/v1/b/bucket/o?uploadType=multipart&ifGenerationMatch=42"))
    }

    @Test
    fun anUploadsMediaPartHasExactlyTheMetadatasContentType() = runTest {
        var body = ""
        val engine = MockEngine { request ->
            body = String(request.body.toByteArray())
            respond("{}", HttpStatusCode.OK)
        }
        val gcs = GcsStarStore(io.ktor.client.HttpClient(engine), "bucket", { "token" })

        gcs.write("photometry/v1/stars/vsx1.json", """{"x":1}""", 0)

        val parts = body.split(Regex("--star-[0-9a-f-]+(--)?\\r\\n?")).filter { it.isNotBlank() }
        val metadata = parts[0].substringAfter("\r\n\r\n").trim()
        val mediaType = parts[1].substringBefore("\r\n").removePrefix("Content-Type: ")
        assertEquals(GcsStarStore.FILE_CONTENT_TYPE, mediaType)
        assertTrue("\"contentType\":\"$mediaType\"" in metadata, metadata)
        assertTrue(parts[1].contains("""{"x":1}"""))
    }

    private companion object {
        val VSP_ANSWER = File("src/test/resources/vsp/mpuma.json").readText()
    }
}
