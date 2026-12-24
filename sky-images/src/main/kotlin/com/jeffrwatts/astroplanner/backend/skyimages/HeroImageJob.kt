package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.client.HttpClient
import kotlinx.coroutines.delay
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Makes each object's hero image and thumbnail that the bucket does not have yet, writing them under
 * [outDir] at their bucket paths (`specs/sky-images.md`). One hips2fits request per object, framed at
 * the catalog's `frameArcmin` (its height; 16:9); the thumbnail is the hero's centre square shrunk,
 * so it costs no request. Like the
 * field images, images already in the bucket are left alone, and DSS2 colour has no fallback.
 */
class HeroImageJob(
    private val client: HttpClient,
    private val publicBaseUrl: String,
    private val outDir: File,
    private val spec: SkyImageSpec = SkyImageSpec.DEFAULT,
    private val pause: Duration = 2.seconds,
    private val onResult: (index: Int, total: Int, result: ObjectResult) -> Unit = { _, _, _ -> },
) {
    private val fetcher = ImageFetcher(client, MIN_HERO_BYTES, MAX_FLAT_SHARE)

    suspend fun run(catalog: SkyImageCatalog): List<ObjectResult> {
        val results = mutableListOf<ObjectResult>()
        for ((index, obj) in catalog.objects.withIndex()) {
            if (index > 0) delay(pause) // One request at a time, with a pause, to be gentle on the service.
            results += makeImages(obj).also { onResult(index + 1, catalog.objects.size, it) }
        }
        File(outDir, "${spec.surveyPath}/ATTRIBUTION.txt").apply { parentFile.mkdirs() }.writeText(ATTRIBUTION + "\n")
        return results
    }

    private suspend fun makeImages(obj: CatalogObject): ObjectResult {
        val frame = obj.frameArcmin
            ?: return ObjectResult(obj, "", Outcome.FAILED, note = "no frameArcmin in the catalog file")
        val heroPath = framedImagePath(obj.raDegrees, obj.decDegrees, frame, FramedImage.HERO, spec)
        val thumbPath = framedImagePath(obj.raDegrees, obj.decDegrees, frame, FramedImage.THUMB, spec)
        val heroPresent = fetcher.exists("$publicBaseUrl/$heroPath")
        val thumbPresent = fetcher.exists("$publicBaseUrl/$thumbPath")
        if (heroPresent && thumbPresent) return ObjectResult(obj, heroPath, Outcome.ALREADY_PRESENT)

        val problems = mutableListOf<String>()
        var surveyGap = false
        val started = TimeSource.Monotonic.markNow()
        // A hero already published is shrunk as it is, so its thumbnail matches it.
        val hero = if (heroPresent) {
            fetcher.fetch("$publicBaseUrl/$heroPath") { problems += "bucket: $it" }
        } else {
            fetcher.fetch(heroUrl(obj.raDegrees, obj.decDegrees, frame, spec)) {
                problems += "FROM_HIPS2FITS: $it"
                surveyGap = it.surveyGap
            }
        } ?: return ObjectResult(obj, heroPath, if (surveyGap) Outcome.SURVEY_GAP else Outcome.FAILED, note = problems.joinToString("; "))

        val thumb = if (thumbPresent) {
            null // a published thumbnail is never replaced
        } else {
            squareThumbnail(hero, FramedImage.THUMB.width)
                ?: return ObjectResult(obj, heroPath, Outcome.FAILED, note = "could not make the thumbnail")
        }
        if (!heroPresent) File(outDir, heroPath).apply { parentFile.mkdirs() }.writeBytes(hero)
        thumb?.let { File(outDir, thumbPath).apply { parentFile.mkdirs() }.writeBytes(it) }
        val seconds = started.elapsedNow().inWholeMilliseconds / 1000.0
        val outcome = if (heroPresent) Outcome.ALREADY_PRESENT else Outcome.FROM_HIPS2FITS
        val note = (problems + listOfNotNull(if (heroPresent) "thumbnail made from the published hero" else null)).joinToString("; ")
        return ObjectResult(obj, heroPath, outcome, hero.size + (thumb?.size ?: 0), seconds, note)
    }

    companion object {
        /** A 3′ hero (800 × 450 pixels) is 20–35 KB; a non-JPEG error page is caught before this. */
        const val MIN_HERO_BYTES = 8_000

        /**
         * Trial heroes measured 0–1 % flat, the Hyades 4.3 % (5° of dark sky shrunk to 1200 px); a field
         * with a gap in the plates, 16 %.
         */
        const val MAX_FLAT_SHARE = 0.10
    }
}
