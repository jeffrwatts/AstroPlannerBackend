package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration

class ObjectImageMakerTest {
    // A position near DY Peg, framed as a prepared variable star is.
    private val ra = 23.1427 * 15
    private val dec = 17.2031
    private val hero = "dss2color/hero/30arcmin/347.1405_17.2031.jpg"
    private val thumb = "dss2color/thumb/30arcmin/347.1405_17.2031.jpg"
    private val field5 = "dss2color/5deg/347.1405_17.2031.jpg"
    private val field10 = "dss2color/10deg/347.1405_17.2031.jpg"

    private class FakeBucket(initial: Map<String, ByteArray> = emptyMap()) : ImageBucket {
        val files = initial.toMutableMap()
        val created = mutableListOf<String>()
        override suspend fun exists(path: String) = path in files
        override suspend fun read(path: String) = files[path]
        override suspend fun create(path: String, jpeg: ByteArray): Boolean {
            if (path in files) return false
            files[path] = jpeg
            created += path
            return true
        }
    }

    private val heroJpeg = skyJpeg(side = 1200, height = 675)
    private val fieldJpeg = skyJpeg(side = 600)

    /** hips2fits as a mock: the hero for a 16:9 request, a field otherwise; [fail] answers 503 for fields of that size. */
    private fun client(fail: Int? = null, gap: Boolean = false, asked: MutableList<String> = mutableListOf()) = HttpClient(
        MockEngine { request ->
            val url = request.url
            asked += url.toString()
            val isHero = url.parameters["height"] == "675"
            val fov = url.parameters["fov"]
            when {
                !isHero && fail != null && fov == "$fail" -> respond("", HttpStatusCode.ServiceUnavailable)
                isHero -> respond(heroJpeg, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
                gap -> respond(skyJpeg(side = 600, blankShare = 0.5), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
                else -> respond(fieldJpeg, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
            }
        },
    )

    @Test
    fun makesAllFourImagesInTheWorkflowsOrder() = runTest {
        val bucket = FakeBucket()
        val asked = mutableListOf<String>()
        val result = ObjectImageMaker(client(asked = asked), bucket, Duration.ZERO).make(ra, dec, 30)

        assertEquals(listOf(hero, thumb, field5, field10), result.map { it.first })
        assertTrue(result.all { it.second == ImageOutcome.MADE })
        assertEquals(listOf(hero, thumb, field5, field10), bucket.created)
        assertEquals(3, asked.size) // the thumbnail is the hero shrunk
        assertTrue(asked.all { it.startsWith(HIPS2FITS_URL) })
    }

    @Test
    fun skipsWhatTheBucketHasAndAsksNothing() = runTest {
        val bucket = FakeBucket(listOf(hero, thumb, field5, field10).associateWith { heroJpeg })
        val asked = mutableListOf<String>()
        val result = ObjectImageMaker(client(asked = asked), bucket, Duration.ZERO).make(ra, dec, 30)

        assertTrue(result.all { it.second == ImageOutcome.ALREADY_PRESENT })
        assertEquals(emptyList(), asked)
    }

    @Test
    fun aFailureKeepsWhatWasMadeAndARetryMakesTheRest() = runTest {
        val bucket = FakeBucket()
        assertFailsWith<ImageFailure> { ObjectImageMaker(client(fail = 10), bucket, Duration.ZERO).make(ra, dec, 30) }
        assertEquals(listOf(hero, thumb, field5), bucket.created)

        val asked = mutableListOf<String>()
        val retry = ObjectImageMaker(client(asked = asked), bucket, Duration.ZERO).make(ra, dec, 30)
        assertEquals(ImageOutcome.MADE, retry.last().second)
        assertEquals(1, asked.size)
    }

    @Test
    fun aSurveyGapIsReportedNotRetried() = runTest {
        val bucket = FakeBucket()
        val result = ObjectImageMaker(client(gap = true), bucket, Duration.ZERO).make(ra, dec, 30)

        assertEquals(listOf(ImageOutcome.MADE, ImageOutcome.MADE, ImageOutcome.SURVEY_GAP, ImageOutcome.SURVEY_GAP), result.map { it.second })
        assertEquals(listOf(hero, thumb), bucket.created)
    }
}
