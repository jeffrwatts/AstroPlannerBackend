package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNames
import java.io.File
import kotlin.system.exitProcess
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The objects to make images for: the app's catalog (`catalog/out/catalog.json`, `specs/catalog-v2.md`)
 * or a smaller file of the same shape. Right ascension in hours.
 */
@Serializable
data class SkyImageCatalog(val objects: List<CatalogObject>)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CatalogObject(@JsonNames("id") val objectId: String, val name: String, val raHours: Double, val decDegrees: Double) {
    val raDegrees: Double get() = raHours * 15.0
}

enum class Outcome { ALREADY_PRESENT, FROM_HIPS2FITS, FROM_SKYVIEW, FAILED }

data class ObjectResult(
    val obj: CatalogObject,
    val path: String,
    val outcome: Outcome,
    val bytes: Int = 0,
    val seconds: Double = 0.0,
    val note: String = "",
)

/**
 * Makes the image for each object that the bucket does not have yet and writes it under [outDir]
 * at its bucket path; the workflow uploads [outDir] afterwards. Images already in the bucket are
 * left alone: their URLs are cached on phones, so they never change.
 */
class SkyImageJob(
    private val client: HttpClient,
    private val publicBaseUrl: String,
    private val outDir: File,
    private val spec: SkyImageSpec = SkyImageSpec.DEFAULT,
    private val pause: Duration = 2.seconds,
) {
    suspend fun run(catalog: SkyImageCatalog): List<ObjectResult> {
        val results = mutableListOf<ObjectResult>()
        for ((index, obj) in catalog.objects.withIndex()) {
            if (index > 0) delay(pause) // One request at a time, with a pause, to be gentle on the services.
            results += makeImage(obj)
        }
        File(outDir, "${spec.surveyPath}/ATTRIBUTION.txt").apply { parentFile.mkdirs() }.writeText(ATTRIBUTION + "\n")
        return results
    }

    private suspend fun makeImage(obj: CatalogObject): ObjectResult {
        val path = skyImagePath(obj.raDegrees, obj.decDegrees, spec)
        if (client.head("$publicBaseUrl/$path").status == HttpStatusCode.OK) {
            return ObjectResult(obj, path, Outcome.ALREADY_PRESENT)
        }
        val sources = buildList {
            add(Outcome.FROM_HIPS2FITS to hips2fitsUrl(obj.raDegrees, obj.decDegrees, spec))
            if (spec.skyViewFallback) add(Outcome.FROM_SKYVIEW to skyViewUrl(obj.raDegrees, obj.decDegrees, spec))
        }
        val problems = mutableListOf<String>()
        for ((outcome, url) in sources) {
            val started = TimeSource.Monotonic.markNow()
            val image = fetchJpeg(url) { problems += "${outcome.name}: $it" } ?: continue
            File(outDir, path).apply { parentFile.mkdirs() }.writeBytes(image)
            val seconds = started.elapsedNow().inWholeMilliseconds / 1000.0
            return ObjectResult(obj, path, outcome, image.size, seconds, problems.joinToString("; "))
        }
        return ObjectResult(obj, path, Outcome.FAILED, note = problems.joinToString("; "))
    }

    /** The image's bytes, or null with the reason passed to [onProblem]. */
    private suspend fun fetchJpeg(url: String, onProblem: (String) -> Unit): ByteArray? = try {
        val response = client.get(url)
        val body = response.bodyAsBytes()
        when {
            !response.status.isSuccess() -> null.also { onProblem("HTTP ${response.status.value}") }
            response.contentType()?.match(ContentType.Image.JPEG) != true ->
                null.also { onProblem("not a JPEG (${response.contentType()})") }
            // A real 5° cut-out is hundreds of kilobytes; a few kilobytes means an error page or a blank field.
            body.size < MIN_IMAGE_BYTES -> null.also { onProblem("only ${body.size} bytes") }
            else -> {
                // A field the survey's plates do not cover comes back partly flat black or white.
                val flat = flatShare(body)
                when {
                    flat == null -> null.also { onProblem("not a readable image") }
                    flat > MAX_FLAT_SHARE -> null.also { onProblem("survey data missing in ${(flat * 100).toInt()}% of the field") }
                    else -> body
                }
            }
        }
    } catch (e: Exception) {
        null.also { onProblem(e.message ?: e::class.simpleName.orEmpty()) }
    }

    companion object {
        const val MIN_IMAGE_BYTES = 50_000

        /** Good fields measured 0–0.3 % flat (a burned-out nebula core); one with a gap in the plates, 16 %. */
        const val MAX_FLAT_SHARE = 0.02
    }
}

/** A Markdown table of the run, for the workflow's Summary page. */
fun report(results: List<ObjectResult>): String = buildString {
    appendLine("| Object | Path | Result | Size | Time | Notes |")
    appendLine("|---|---|---|---|---|---|")
    for (r in results) {
        val size = if (r.bytes > 0) "${r.bytes / 1024} KB" else ""
        val time = if (r.seconds > 0) "${"%.1f".format(r.seconds)} s" else ""
        appendLine("| ${r.obj.name} | `${r.path}` | ${r.outcome.name.lowercase().replace('_', ' ')} | $size | $time | ${r.note} |")
    }
}

/**
 * Usage: `sky-images <catalog.json> <out dir> <public base URL>`. Exits with 1 if any image could not
 * be made, after writing the others, so the workflow still uploads what succeeded.
 */
fun main(args: Array<String>) {
    require(args.size == 3) { "Usage: sky-images <catalog.json> <out dir> <public base URL>" }
    val (catalogFile, outDir, baseUrl) = args
    val catalog = Json { ignoreUnknownKeys = true }.decodeFromString<SkyImageCatalog>(File(catalogFile).readText())
    val client = HttpClient(CIO) {
        // hips2fits renders a 3000-pixel cut-out in about 25 s; SkyView is slower still.
        install(HttpTimeout) { requestTimeoutMillis = 180_000 }
        defaultRequest { headers.append(HttpHeaders.UserAgent, USER_AGENT) }
    }
    val results = runBlocking { client.use { SkyImageJob(it, baseUrl.trimEnd('/'), File(outDir)).run(catalog) } }
    val text = report(results)
    println(text)
    System.getenv("GITHUB_STEP_SUMMARY")?.let { File(it).appendText("## Sky images\n\n$text\n") }
    if (results.any { it.outcome == Outcome.FAILED }) exitProcess(1)
}
