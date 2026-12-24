package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration

class HeroImageJobTest {
    private val m51 = CatalogObject("m51", "Whirlpool Galaxy", 13.497975, 47.1951667, frameArcmin = 24)
    private val heroPath = "dss2color/hero/24arcmin/202.4696_47.1952.jpg"
    private val thumbPath = "dss2color/thumb/24arcmin/202.4696_47.1952.jpg"
    private val jpeg = skyJpeg(side = 1200, height = 675)
    private val out: File = createTempDirectory().toFile()

    private fun job(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HeroImageJob(HttpClient(MockEngine(handler)), "https://images.example", out, pause = Duration.ZERO)

    private fun MockRequestHandleScope.image(bytes: ByteArray = jpeg) = respond(bytes, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))

    private fun MockRequestHandleScope.status(code: HttpStatusCode) = respond("", code)

    @Test
    fun skipsAnObjectWhoseImagesTheBucketHas() = runTest {
        val requests = mutableListOf<String>()
        val result = job { requests += "${it.method.value} ${it.url}"; image() }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.ALREADY_PRESENT, result.outcome)
        assertEquals(listOf("HEAD https://images.example/$heroPath", "HEAD https://images.example/$thumbPath"), requests)
        assertFalse(File(out, heroPath).exists())
    }

    @Test
    fun makesTheHeroAndShrinksItForTheThumbnail() = runTest {
        val asked = mutableListOf<String>()
        val result = job {
            when {
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "alasky.cds.unistra.fr" -> { asked += it.url.parameters["fov"]!!; image() }
                else -> error("only hips2fits should be asked")
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.FROM_HIPS2FITS, result.outcome)
        assertEquals(listOf("0.711111"), asked, "one request, 24′ tall and 16/9 of that wide")
        assertContentEquals(jpeg, File(out, heroPath).readBytes())
        assertEquals(400, ImageIO.read(ByteArrayInputStream(File(out, thumbPath).readBytes())).width)
        assertTrue(File(out, "dss2color/ATTRIBUTION.txt").exists())
    }

    @Test
    fun aMissingThumbnailIsMadeFromThePublishedHero() = runTest {
        val result = job {
            when {
                it.method == HttpMethod.Head && it.url.encodedPath.contains("/hero/") -> status(HttpStatusCode.OK)
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "images.example" -> image()
                else -> error("hips2fits should not be asked")
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.ALREADY_PRESENT, result.outcome)
        assertFalse(File(out, heroPath).exists(), "the published hero is not replaced")
        assertTrue(File(out, thumbPath).exists())
    }

    @Test
    fun aPublishedThumbnailIsNeverReplaced() = runTest {
        val result = job {
            when {
                it.method == HttpMethod.Head && it.url.encodedPath.contains("/thumb/") -> status(HttpStatusCode.OK)
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "alasky.cds.unistra.fr" -> image()
                else -> error("unexpected request")
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.FROM_HIPS2FITS, result.outcome)
        assertTrue(File(out, heroPath).exists())
        assertFalse(File(out, thumbPath).exists(), "the existing thumbnail stays as published")
    }

    @Test
    fun failsWithoutAFallbackWhenHips2fitsFails() = runTest {
        val result = job {
            when {
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "alasky.cds.unistra.fr" -> status(HttpStatusCode.ServiceUnavailable)
                else -> error("no fallback for colour")
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.FAILED, result.outcome)
        assertTrue("HTTP 503" in result.note)
        assertFalse(File(out, thumbPath).exists())
    }

    @Test
    fun aFieldTheSurveyDoesNotCoverIsAGapNotAFailure() = runTest {
        val result = job {
            when (it.method) {
                HttpMethod.Head -> status(HttpStatusCode.NotFound)
                else -> image(skyJpeg(side = 1200, blankShare = 0.3, height = 675))
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.SURVEY_GAP, result.outcome)
        assertTrue("survey data missing" in result.note, result.note)
        assertFalse(File(out, heroPath).exists())
    }

    @Test
    fun anObjectWithoutAFrameIsReported() = runTest {
        val result = job { error("nothing should be asked") }.run(SkyImageCatalog(listOf(m51.copy(frameArcmin = null)))).single()
        assertEquals(Outcome.FAILED, result.outcome)
        assertTrue("frameArcmin" in result.note)
    }

    @Test
    fun reportsProgressForEachObject() = runTest {
        val lines = mutableListOf<String>()
        HeroImageJob(HttpClient(MockEngine { image() }), "https://images.example", out, pause = Duration.ZERO) { i, n, r ->
            lines += progressLine(i, n, r)
        }.run(SkyImageCatalog(listOf(m51, m51.copy(name = "Second"))))
        assertEquals(listOf("[1/2] Whirlpool Galaxy: already present", "[2/2] Second: already present"), lines)
    }
}
