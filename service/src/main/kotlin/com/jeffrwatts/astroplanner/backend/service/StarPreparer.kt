package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.photometry.AAVSO_SPACING
import com.jeffrwatts.astroplanner.backend.photometry.CREDITS
import com.jeffrwatts.astroplanner.backend.photometry.ComparisonStar
import com.jeffrwatts.astroplanner.backend.photometry.Band
import com.jeffrwatts.astroplanner.backend.photometry.Kind
import com.jeffrwatts.astroplanner.backend.photometry.PhotometryTarget
import com.jeffrwatts.astroplanner.backend.photometry.Variable
import com.jeffrwatts.astroplanner.backend.photometry.VspChart
import com.jeffrwatts.astroplanner.backend.photometry.sexagesimal
import com.jeffrwatts.astroplanner.backend.resolver.USER_AGENT
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.net.URLEncoder
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** One chart request to AAVSO VSP; the raw JSON, or an exception when VSP should be asked again later. */
fun interface VspSource {
    suspend fun chart(name: String, fovArcmin: Int, magLimit: Double): String
}

/** VSP's chart API by star name. */
class HttpVspSource(private val client: HttpClient) : VspSource {
    override suspend fun chart(name: String, fovArcmin: Int, magLimit: Double): String {
        val url = "${VspChart.BASE}?star=${URLEncoder.encode(name, Charsets.UTF_8)}&fov=$fovArcmin&maglimit=$magLimit&format=json"
        val response = client.get(url) { header(HttpHeaders.UserAgent, USER_AGENT) }
        check(response.status.isSuccess()) { "VSP answered HTTP ${response.status.value}" }
        return response.bodyAsText()
    }
}

/**
 * [inner], with at least [spacing] between the end of one chart request and the start of the next.
 * Cloud Tasks lets a burst through before its rate applies (13 charts in a minute on 2026-12-28), and
 * the queue runs one task at a time, so spacing here holds AAVSO's 20 seconds whatever the queue does.
 * A new instance starts with no wait.
 */
class SpacedVspSource(
    private val inner: VspSource,
    private val spacing: Duration = AAVSO_SPACING,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : VspSource {
    private val lock = Mutex()
    private var lastEnded: TimeMark? = null

    override suspend fun chart(name: String, fovArcmin: Int, magLimit: Double): String = lock.withLock {
        lastEnded?.let { val wait = spacing - it.elapsedNow(); if (wait.isPositive()) delay(wait) }
        try {
            inner.chart(name, fovArcmin, magLimit)
        } finally {
            lastEnded = timeSource.markNow()
        }
    }
}

enum class PrepareOutcome {
    /** A new or changed star file was written. */
    WRITTEN,

    /** VSP gave the same comparison stars: only `fetchedAt` moved on. */
    REFRESHED,

    /** The file was fresh already, or another writer got there first. */
    NOTHING_TO_DO,

    /** Not a star on the list: nothing to ask AAVSO for. */
    NOT_ON_LIST,
}

/**
 * The worker's job for one task (backend ADR 0008): one VSP chart request, then the star file and the
 * raw answer. Throws when VSP or the bucket fails, so Cloud Tasks retries with backoff.
 */
class StarPreparer(
    private val variables: () -> Map<String, Variable>,
    private val vsp: VspSource,
    private val store: StarStore,
    private val clock: Clock = Clock.System,
    private val refreshAfterDays: Int = 60,
    /** Asked for the survey images of each new or changed star (backend ADR 0006); none locally. */
    private val images: ImageRequestPublisher? = null,
    /** Called once for an id the lists don't have, before giving up on it: a campaign star may be newer than the loaded list. */
    private val refresh: suspend () -> Unit = {},
) {
    private val log = LoggerFactory.getLogger(StarPreparer::class.java)

    suspend fun prepare(id: String): PrepareOutcome {
        val variable = variables()[id] ?: run { refresh(); variables()[id] } ?: return PrepareOutcome.NOT_ON_LIST
        val existing = store.read(StarPaths.star(id))
        val previous = existing?.let { starJson.decodeFromString(StarFile.serializer(), it.text) }
        val today = today(clock)
        // A retry or a duplicate task after a successful run must not ask AAVSO again.
        if (previous != null && daysBetween(previous.fetchedAt, today) < refreshAfterDays) return PrepareOutcome.NOTHING_TO_DO

        val fov = CHART_FOV_ARCMIN
        val magLimit = chartMagLimit(variable)
        val raw = vsp.chart(variable.name, fov, magLimit)
        val chart = VspChart.parse(raw)
        // Kept first and whatever follows; a second answer the same day is not kept.
        store.write(StarPaths.rawVsp(id, today), raw, ifGeneration = 0)

        val stars = comparisonsOf(chart)
        val unchanged = previous != null && sameComparisons(previous.star.comparisonStars, stars)
        val star = if (unchanged) previous!!.star else targetOf(variable, chart, stars, fov, magLimit)
        val file = StarFile(fetchedAt = today, credits = STAR_CREDITS, star = star)
        val text = starJson.encodeToString(StarFile.serializer(), file) + "\n"
        return when (store.write(StarPaths.star(id), text, ifGeneration = existing?.generation ?: 0)) {
            WriteResult.WRITTEN -> {
                log.info("{} ({}): {} comparison stars, chart {}{}", id, variable.name, stars.size, star.chartId, if (unchanged) ", unchanged" else "")
                if (!unchanged) requestImages(star)
                if (unchanged) PrepareOutcome.REFRESHED else PrepareOutcome.WRITTEN
            }
            WriteResult.CHANGED_MEANWHILE -> PrepareOutcome.NOTHING_TO_DO
        }
    }

    /** A failed request is logged, never failed: the star file is what the app waits for, and the images are extra. */
    private suspend fun requestImages(star: PhotometryTarget) {
        val publisher = images ?: return
        val request = ImageRequest(
            raDegrees = star.raHours * 15.0,
            decDegrees = star.decDegrees,
            frameArcmin = star.frameArcmin,
            name = star.name,
            requestedBy = "photometry",
        )
        try {
            publisher.publish(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("{}: image request not sent: {}", star.id, e.message)
        }
    }

    companion object {
        /**
         * The chart the comparison stars come from: 3° wide (VSP's "B" scale), the widest VSP charts to
         * the deep limit; wider ones stop at magnitude 12. Covers wide-field frames better than 2°,
         * and the app shows the stars in the user's frame.
         */
        const val CHART_FOV_ARCMIN = 180

        val STAR_CREDITS = CREDITS.filter { "Landolt" !in it.source }

        /**
         * At least 15; deeper for stars that fade below 14, so comparisons bracket the faint end. A
         * campaign star with no range in VSX gets 15.
         */
        fun chartMagLimit(v: Variable): Double =
            maxOf(15.0, ceil((v.magnitudeFaint ?: v.magnitudeBright ?: 14.0) + 1.0)).coerceAtMost(17.0)

        fun comparisonsOf(chart: VspChart): List<ComparisonStar> = chart.photometry.map { s ->
            ComparisonStar(s.auid, round(sexagesimal(s.ra), 7), round(sexagesimal(s.dec), 6), s.label, s.bands.map { Band(it.band, it.mag, it.error) })
        }.sortedWith(compareBy(nullsLast()) { star -> star.bands.firstOrNull { it.band == "V" }?.mag })

        fun targetOf(v: Variable, chart: VspChart, stars: List<ComparisonStar>, fov: Int, magLimit: Double) = PhotometryTarget(
            id = v.id, name = v.name, kind = Kind.VARIABLE,
            raHours = v.raHours, decDegrees = v.decDegrees, frameArcmin = FRAME_ARCMIN,
            auid = chart.auid, vsxOid = v.vsxOid, variableType = v.variableType,
            magnitudeBright = v.magnitudeBright, magnitudeFaint = v.magnitudeFaint, magnitudeBand = v.magnitudeBand,
            periodDays = v.periodDays, periodUncertaintyDays = v.periodUncertaintyDays, epochHjd = v.epochHjd, epochKind = v.epochKind,
            chartId = chart.chartid, chartFovArcmin = fov, chartMagLimit = magLimit, comparisonStars = stars,
        )

        /** The hero and thumbnail field of every variable, as the index lists it (`PhotometryIndex.VARIABLE_FRAME_ARCMIN`). */
        const val FRAME_ARCMIN = 30

        private fun round(x: Double, decimals: Int): Double {
            val f = 10.0.pow(decimals)
            return (x * f).roundToLong() / f
        }
    }
}

fun today(clock: Clock): String =
    java.time.Instant.ofEpochMilli(clock.now().toEpochMilliseconds()).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()

fun daysBetween(from: String, to: String): Long =
    java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(from), java.time.LocalDate.parse(to))
