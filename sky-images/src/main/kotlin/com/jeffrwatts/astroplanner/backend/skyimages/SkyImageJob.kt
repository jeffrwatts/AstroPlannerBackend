package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.HttpHeaders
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
data class CatalogObject(
    @JsonNames("id") val objectId: String,
    val name: String,
    val raHours: Double,
    val decDegrees: Double,
    /** The field of its thumbnail and hero, from the catalog; absent in files that predate it. */
    val frameArcmin: Int? = null,
) {
    val raDegrees: Double get() = raHours * 15.0
}

/**
 * What happened to one image. [SURVEY_GAP]: every source answered, but the survey does not cover
 * the field; the app shows its drawn picture there, and a rerun will not change it, so it is a
 * warning, not a failure. [FAILED]: anything else, which a rerun may fix.
 */
enum class Outcome { ALREADY_PRESENT, FROM_HIPS2FITS, FROM_SKYVIEW, SURVEY_GAP, FAILED }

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
    private val onResult: (index: Int, total: Int, result: ObjectResult) -> Unit = { _, _, _ -> },
) {
    private val fetcher = ImageFetcher(client, MIN_IMAGE_BYTES, MAX_FLAT_SHARE)

    suspend fun run(catalog: SkyImageCatalog): List<ObjectResult> {
        val results = mutableListOf<ObjectResult>()
        for ((index, obj) in catalog.objects.withIndex()) {
            if (index > 0) delay(pause) // One request at a time, with a pause, to be gentle on the services.
            results += makeImage(obj).also { onResult(index + 1, catalog.objects.size, it) }
        }
        File(outDir, "${spec.surveyPath}/ATTRIBUTION.txt").apply { parentFile.mkdirs() }.writeText(ATTRIBUTION + "\n")
        return results
    }

    private suspend fun makeImage(obj: CatalogObject): ObjectResult {
        val path = skyImagePath(obj.raDegrees, obj.decDegrees, spec)
        if (fetcher.exists("$publicBaseUrl/$path")) {
            return ObjectResult(obj, path, Outcome.ALREADY_PRESENT)
        }
        val sources = buildList {
            add(Outcome.FROM_HIPS2FITS to hips2fitsUrl(obj.raDegrees, obj.decDegrees, spec))
            if (spec.skyViewFallback) add(Outcome.FROM_SKYVIEW to skyViewUrl(obj.raDegrees, obj.decDegrees, spec))
        }
        val problems = mutableListOf<String>()
        var allSurveyGaps = true
        for ((outcome, url) in sources) {
            val started = TimeSource.Monotonic.markNow()
            val image = fetcher.fetch(url) {
                problems += "${outcome.name}: $it"
                allSurveyGaps = allSurveyGaps && it.surveyGap
            } ?: continue
            File(outDir, path).apply { parentFile.mkdirs() }.writeBytes(image)
            val seconds = started.elapsedNow().inWholeMilliseconds / 1000.0
            return ObjectResult(obj, path, outcome, image.size, seconds, problems.joinToString("; "))
        }
        val outcome = if (allSurveyGaps && problems.isNotEmpty()) Outcome.SURVEY_GAP else Outcome.FAILED
        return ObjectResult(obj, path, outcome, note = problems.joinToString("; "))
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

private val catalogJson = Json { ignoreUnknownKeys = true }

/** One line per object as the run goes, so the workflow's live log shows how far it has got. */
fun progressLine(index: Int, total: Int, r: ObjectResult): String {
    val details = listOfNotNull(
        r.outcome.name.lowercase().replace('_', ' '),
        if (r.bytes > 0) "${r.bytes / 1024} KB" else null,
        if (r.seconds > 0) "${"%.1f".format(r.seconds)} s" else null,
        r.note.ifBlank { null },
    )
    return "[$index/$total] ${r.obj.name}: ${details.joinToString(", ")}"
}

/** What each `images` choice makes, in order. `all` makes the heroes first, the quickest. */
internal val IMAGE_KINDS = mapOf(
    "all" to listOf("heroes", "fields", "wide-fields"),
    "heroes" to listOf("heroes"),
    "fields" to listOf("fields"),
    "wide-fields" to listOf("wide-fields"),
)

/**
 * Usage: `sky-images <all|heroes|fields|wide-fields> <catalog.json> <out dir> <public base URL>`.
 * `heroes` makes the framed hero images and thumbnails, `fields` the 5° field images, `wide-fields`
 * the 10° ones, and `all` each in turn. Images already published are skipped. Exits with 1 if any
 * image failed, after writing the others, so the workflow still uploads what succeeded; a field
 * the survey does not cover ([Outcome.SURVEY_GAP]) is reported as a warning and does not fail it.
 */
fun main(args: Array<String>) {
    val kinds = IMAGE_KINDS[args.firstOrNull()]
    require(args.size == 4 && kinds != null) {
        "Usage: sky-images <all|heroes|fields|wide-fields> <catalog.json> <out dir> <public base URL>"
    }
    val (_, catalogFile, outDir, baseUrl) = args
    val catalog = catalogJson.decodeFromString<SkyImageCatalog>(File(catalogFile).readText())
    val client = HttpClient(CIO) {
        // hips2fits renders a 3000-pixel cut-out in about 25 s; SkyView is slower still.
        install(HttpTimeout) { requestTimeoutMillis = 180_000 }
        defaultRequest { headers.append(HttpHeaders.UserAgent, USER_AGENT) }
    }
    val base = baseUrl.trimEnd('/')
    var failed = false
    client.use { http ->
        for (kind in kinds) {
            val progress = { index: Int, total: Int, r: ObjectResult -> println("$kind ${progressLine(index, total, r)}"); System.out.flush() }
            val results = runBlocking {
                when (kind) {
                    "heroes" -> HeroImageJob(http, base, File(outDir), onResult = progress).run(catalog)
                    "fields" -> SkyImageJob(http, base, File(outDir), onResult = progress).run(catalog)
                    else -> SkyImageJob(http, base, File(outDir), SkyImageSpec.DSS2_COLOR_WIDE, onResult = progress).run(catalog)
                }
            }
            val text = report(results)
            println(text)
            System.getenv("GITHUB_STEP_SUMMARY")?.let { File(it).appendText("## Sky images ($kind)\n\n$text\n") }
            // A survey gap is a warning: it is listed, but only a real failure fails the run.
            results.filter { it.outcome == Outcome.SURVEY_GAP }.forEach { println("::warning::$kind: ${it.obj.name}: ${it.note}") }
            failed = failed || results.any { it.outcome == Outcome.FAILED }
        }
    }
    if (failed) exitProcess(1)
}
