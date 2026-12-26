package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.client.HttpClient
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The bucket as the image worker sees it: images are created once and never replaced. */
interface ImageBucket {
    suspend fun exists(path: String): Boolean

    /** The published image, or null when there is none. */
    suspend fun read(path: String): ByteArray?

    /** Writes [jpeg] at [path] only if nothing is there; false when something already was. */
    suspend fun create(path: String, jpeg: ByteArray): Boolean
}

/** What became of one image of an object. */
enum class ImageOutcome { ALREADY_PRESENT, MADE, SURVEY_GAP }

/** An image could not be made now (hips2fits down, a timeout, a bad answer, a failed upload); worth retrying. */
class ImageFailure(message: String) : Exception(message)

/**
 * The four images of one object (`specs/sky-images.md`), as the Sky images workflow makes them for
 * catalog objects: the hero and thumbnail framed at [frameArcmin], then the 5° and 10° fields.
 * Images the bucket has are skipped, so a repeated request costs only the existence checks. A field
 * the survey does not cover is reported, not retried: a retry would not change it. Any other problem
 * throws [ImageFailure] after the images made so far are stored, so a retry makes only the rest.
 */
class ObjectImageMaker(
    client: HttpClient,
    private val bucket: ImageBucket,
    /** Between hips2fits requests, to be gentle on the service, as the workflow is. */
    private val pause: Duration = 2.seconds,
) {
    private val heroFetcher = ImageFetcher(client, HeroImageJob.MIN_HERO_BYTES, HeroImageJob.MAX_FLAT_SHARE)
    private val fieldFetcher = ImageFetcher(client, SkyImageJob.MIN_IMAGE_BYTES, SkyImageJob.MAX_FLAT_SHARE)
    private var asked = false

    /** Each image's path and what became of it, in the order made. */
    suspend fun make(raDegrees: Double, decDegrees: Double, frameArcmin: Int): List<Pair<String, ImageOutcome>> {
        asked = false
        return framed(raDegrees, decDegrees, frameArcmin) +
            field(raDegrees, decDegrees, SkyImageSpec.DSS2_COLOR) +
            field(raDegrees, decDegrees, SkyImageSpec.DSS2_COLOR_WIDE)
    }

    private suspend fun framed(ra: Double, dec: Double, frame: Int): List<Pair<String, ImageOutcome>> {
        val heroPath = framedImagePath(ra, dec, frame, FramedImage.HERO)
        val thumbPath = framedImagePath(ra, dec, frame, FramedImage.THUMB)
        val heroPresent = bucket.exists(heroPath)
        val thumbPresent = bucket.exists(thumbPath)
        if (heroPresent && thumbPresent) return listOf(heroPath to ImageOutcome.ALREADY_PRESENT, thumbPath to ImageOutcome.ALREADY_PRESENT)

        // A hero already published is shrunk as it is, so its thumbnail matches it.
        val hero = if (heroPresent) {
            bucket.read(heroPath) ?: throw ImageFailure("$heroPath: could not read the published hero")
        } else {
            fetch(heroFetcher, heroUrl(ra, dec, frame), heroPath)
                ?: return listOf(heroPath to ImageOutcome.SURVEY_GAP, thumbPath to ImageOutcome.SURVEY_GAP)
        }
        val heroOutcome = if (heroPresent) ImageOutcome.ALREADY_PRESENT else store(heroPath, hero)
        val thumbOutcome = if (thumbPresent) {
            ImageOutcome.ALREADY_PRESENT
        } else {
            store(thumbPath, squareThumbnail(hero, FramedImage.THUMB.width) ?: throw ImageFailure("$thumbPath: could not make the thumbnail"))
        }
        return listOf(heroPath to heroOutcome, thumbPath to thumbOutcome)
    }

    private suspend fun field(ra: Double, dec: Double, spec: SkyImageSpec): List<Pair<String, ImageOutcome>> {
        val path = skyImagePath(ra, dec, spec)
        if (bucket.exists(path)) return listOf(path to ImageOutcome.ALREADY_PRESENT)
        val image = fetch(fieldFetcher, hips2fitsUrl(ra, dec, spec), path) ?: return listOf(path to ImageOutcome.SURVEY_GAP)
        return listOf(path to store(path, image))
    }

    /** The image, or null for a survey gap; throws for anything a retry may fix. */
    private suspend fun fetch(fetcher: ImageFetcher, url: String, path: String): ByteArray? {
        if (asked) delay(pause)
        asked = true
        var problem: FetchProblem? = null
        val image = fetcher.fetch(url) { problem = it }
        if (image != null) return image
        val reason = problem ?: FetchProblem("no image")
        if (reason.surveyGap) return null
        throw ImageFailure("$path: hips2fits: $reason")
    }

    private suspend fun store(path: String, jpeg: ByteArray): ImageOutcome =
        if (bucket.create(path, jpeg)) ImageOutcome.MADE else ImageOutcome.ALREADY_PRESENT
}
