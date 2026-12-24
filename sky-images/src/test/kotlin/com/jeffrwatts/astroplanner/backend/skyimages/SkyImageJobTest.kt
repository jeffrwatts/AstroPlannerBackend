package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration

class SkyImageJobTest {
    private val m51 = CatalogObject("m51", "Whirlpool Galaxy", 13.497975, 47.1951667)
    private val path = "dss2color/5deg/202.4696_47.1952.jpg"
    private val redPath = "dss2red/5deg/202.4696_47.1952.jpg"
    private val jpeg = skyJpeg()
    private val out: File = createTempDirectory().toFile()

    private fun job(
        spec: SkyImageSpec = SkyImageSpec.DEFAULT,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ) = SkyImageJob(HttpClient(MockEngine(handler)), "https://images.example", out, spec = spec, pause = Duration.ZERO)

    private fun MockRequestHandleScope.image(bytes: ByteArray = jpeg) =
        respond(bytes, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))

    private fun MockRequestHandleScope.status(code: HttpStatusCode) = respond("", code)

    @Test
    fun skipsAnImageTheBucketAlreadyHas() = runTest {
        val requests = mutableListOf<String>()
        val result = job { requests += "${it.method.value} ${it.url}"; image() }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.ALREADY_PRESENT, result.outcome)
        assertEquals(listOf("HEAD https://images.example/$path"), requests)
        assertFalse(File(out, path).exists())
    }

    @Test
    fun makesAMissingImageWithHips2fits() = runTest {
        val result = job {
            when {
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "alasky.cds.unistra.fr" -> image()
                else -> error("SkyView should not be asked")
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.FROM_HIPS2FITS, result.outcome)
        assertContentEquals(jpeg, File(out, path).readBytes())
        assertTrue(File(out, "dss2color/ATTRIBUTION.txt").readText().contains("CC BY-NC-SA 4.0"))
    }

    @Test
    fun colourDoesNotFallBackToGreyscale() = runTest {
        val result = job {
            when {
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "alasky.cds.unistra.fr" -> status(HttpStatusCode.ServiceUnavailable)
                else -> error("SkyView's greyscale DSS must not fill the colour folder")
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.FAILED, result.outcome)
        assertTrue("HTTP 503" in result.note)
        assertFalse(File(out, path).exists())
    }

    @Test
    fun greyscaleFallsBackToSkyViewWhenHips2fitsFails() = runTest {
        val result = job(SkyImageSpec.DSS2_RED) {
            when {
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "alasky.cds.unistra.fr" -> status(HttpStatusCode.ServiceUnavailable)
                else -> image()
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.FROM_SKYVIEW, result.outcome)
        assertTrue("HTTP 503" in result.note)
        assertTrue(File(out, redPath).exists())
    }

    @Test
    fun rejectsErrorPagesAndTinyImages() = runTest {
        val result = job(SkyImageSpec.DSS2_RED) {
            when {
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "alasky.cds.unistra.fr" ->
                    respond("<html>error</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html"))
                else -> image(ByteArray(100))
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.FAILED, result.outcome)
        assertTrue("not a JPEG" in result.note && "only 100 bytes" in result.note, result.note)
        assertFalse(File(out, redPath).exists())
    }

    @Test
    fun rejectsAFieldWithMissingSurveyData() = runTest {
        val result = job(SkyImageSpec.DSS2_RED) {
            when {
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "alasky.cds.unistra.fr" -> image(skyJpeg(blankShare = 0.2))
                else -> image()
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.FROM_SKYVIEW, result.outcome)
        assertTrue("survey data missing" in result.note, result.note)
    }

    @Test
    fun aFieldNoSourceCoversIsAGapNotAFailure() = runTest {
        val result = job(SkyImageSpec.DSS2_RED) {
            when (it.method) {
                HttpMethod.Head -> status(HttpStatusCode.NotFound)
                else -> image(skyJpeg(blankShare = 0.2))
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.SURVEY_GAP, result.outcome)
    }

    @Test
    fun aGapThenAServerErrorIsStillAFailure() = runTest {
        val result = job(SkyImageSpec.DSS2_RED) {
            when {
                it.method == HttpMethod.Head -> status(HttpStatusCode.NotFound)
                it.url.host == "alasky.cds.unistra.fr" -> image(skyJpeg(blankShare = 0.2))
                else -> status(HttpStatusCode.ServiceUnavailable)
            }
        }.run(SkyImageCatalog(listOf(m51))).single()

        assertEquals(Outcome.FAILED, result.outcome, "a rerun may get SkyView's image")
    }

    @Test
    fun reportListsEveryObject() {
        val text = report(listOf(ObjectResult(m51, path, Outcome.FROM_HIPS2FITS, bytes = 2_048_000, seconds = 25.4)))
        assertTrue("| Whirlpool Galaxy | `$path` | from hips2fits | 2000 KB | 25.4 s |" in text, text)
    }
}
