package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.photometry.EpochKind
import com.jeffrwatts.astroplanner.backend.photometry.Variable
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

class StarPreparationTest {
    private val clock = TestClock() // 2027-01-15
    private val mpUma = Variable(
        id = "vsx136545", vsxOid = 136545, name = "MP UMa", raHours = 11.3437978, decDegrees = 39.35017, variableType = "DSCT",
        magnitudeBright = 11.74, magnitudeFaint = 11.85, magnitudeBand = "V", periodDays = 0.0712805, periodUncertaintyDays = 5e-8,
        epochHjd = 2456824.769, epochKind = EpochKind.MAX,
    )
    private val list = mapOf(mpUma.id to mpUma)

    /** A real VSP answer for MP UMa (test resources); each call gets a new chart id, as VSP gives. */
    private class ScriptedVsp : VspSource {
        val calls = mutableListOf<Triple<String, Int, Double>>()
        var failing = false
        val answer = File("src/test/resources/vsp/mpuma.json").readText()

        override suspend fun chart(name: String, fovArcmin: Int, magLimit: Double): String {
            calls += Triple(name, fovArcmin, magLimit)
            check(!failing) { "VSP answered HTTP 503" }
            return answer.replace("X43505SJB", "X1000${calls.size}")
        }
    }

    private val vsp = ScriptedVsp()
    private val store = InMemoryStarStore()
    private val preparer = StarPreparer({ list }, vsp, store, clock)

    private fun stored(id: String = mpUma.id) = starJson.decodeFromString(StarFile.serializer(), assertNotNull(store.files[StarPaths.star(id)]).text)

    @Test
    fun aStarIsPreparedFromOneVspChart() = runTest {
        assertEquals(PrepareOutcome.WRITTEN, preparer.prepare(mpUma.id))

        assertEquals(listOf(Triple("MP UMa", 180, 15.0)), vsp.calls)
        val file = stored()
        assertEquals("2027-01-15", file.fetchedAt)
        assertEquals("vsx136545", file.star.id)
        assertEquals("X10001", file.star.chartId)
        assertEquals("000-BFQ-621", file.star.auid)
        assertEquals(0.0712805, file.star.periodDays)
        assertEquals(30, file.star.frameArcmin)
        assertEquals(listOf("109", "114", "120", "123"), file.star.comparisonStars.map { it.label })
        assertNotNull(store.files["photometry/raw/vsp/vsx136545/2027-01-15.json"], "the raw answer is kept under its day")
    }

    /** A campaign target as `CampaignTarget.toVariable` gives it: VSX's name, no ephemeris, no range. */
    private val v0380Oph = Variable(
        id = "vsx20866", vsxOid = 20866, name = "V0380 Oph", raHours = 17.8371173, decDegrees = 6.09147, variableType = "NL/VY",
        magnitudeBright = null, periodDays = null, periodUncertaintyDays = null, epochHjd = null, epochKind = null,
    )

    @Test
    fun aCampaignStarWithoutAnEphemerisIsPreparedToo() = runTest {
        val preparer = StarPreparer({ mapOf(v0380Oph.id to v0380Oph) }, vsp, store, clock)

        assertEquals(PrepareOutcome.WRITTEN, preparer.prepare(v0380Oph.id))
        assertEquals(listOf(Triple("V0380 Oph", 180, 15.0)), vsp.calls, "asked by VSX's name, to the default depth")
        val star = stored(v0380Oph.id).star
        assertEquals(null, star.periodDays)
        assertEquals(null, star.epochKind)
        assertEquals("NL/VY", star.variableType)
    }

    @Test
    fun anUnknownStarReloadsTheListsOnceBeforeGivingUp() = runTest {
        var lists = emptyMap<String, Variable>()
        var refreshes = 0
        val preparer = StarPreparer({ lists }, vsp, store, clock, refresh = { refreshes++; lists = mapOf(v0380Oph.id to v0380Oph) })

        assertEquals(PrepareOutcome.WRITTEN, preparer.prepare(v0380Oph.id), "published since the lists were loaded")
        assertEquals(1, refreshes)
        assertEquals(PrepareOutcome.NOT_ON_LIST, preparer.prepare("vsx1"))
        assertEquals(2, refreshes)
    }

    @Test
    fun aRetryAfterSuccessAsksAavsoNothing() = runTest {
        preparer.prepare(mpUma.id)
        clock += 2.hours

        assertEquals(PrepareOutcome.NOTHING_TO_DO, preparer.prepare(mpUma.id))
        assertEquals(1, vsp.calls.size)
    }

    @Test
    fun aRefreshWithTheSameStarsKeepsTheChartAndMovesFetchedAt() = runTest {
        preparer.prepare(mpUma.id)
        clock += 61.days

        assertEquals(PrepareOutcome.REFRESHED, preparer.prepare(mpUma.id))
        val file = stored()
        assertEquals("2027-03-17", file.fetchedAt)
        assertEquals("X10001", file.star.chartId, "VSP's new chart id alone is not a change")
        assertNotNull(store.files["photometry/raw/vsp/vsx136545/2027-03-17.json"])
    }

    @Test
    fun aRefreshWithChangedStarsRewritesTheStar() = runTest {
        preparer.prepare(mpUma.id)
        clock += 61.days
        val revised = vsp.answer.replace("\"mag\":10.927", "\"mag\":10.931")
        val changed = StarPreparer({ list }, { _, _, _ -> revised.replace("X43505SJB", "X2") }, store, clock)

        assertEquals(PrepareOutcome.WRITTEN, changed.prepare(mpUma.id))
        assertEquals("X2", stored().star.chartId)
    }

    @Test
    fun aWriterThatLosesTheRaceChangesNothing() = runTest {
        val racing = object : StarStore by store {
            override suspend fun read(path: String) = store.read(path).also {
                // Another worker writes between this one's read and its write.
                if (path == StarPaths.star(mpUma.id)) store.files[path] = StoredFile("{}", 7)
            }
        }
        assertEquals(PrepareOutcome.NOTHING_TO_DO, StarPreparer({ list }, vsp, racing, clock).prepare(mpUma.id))
        assertEquals("{}", store.files[StarPaths.star(mpUma.id)]!!.text)
    }

    @Test
    fun vspFailuresAreThrownForCloudTasksToRetry() = runTest {
        vsp.failing = true
        assertFailsWith<IllegalStateException> { preparer.prepare(mpUma.id) }
        assertTrue(store.files.isEmpty())
    }

    @Test
    fun starsOffTheListAreNeverSentToAavso() = runTest {
        assertEquals(PrepareOutcome.NOT_ON_LIST, preparer.prepare("vsx1"))
        assertTrue(vsp.calls.isEmpty())
    }

    @Test
    fun theChartGoesDeeperForStarsThatFadeBelow14() {
        assertEquals(15.0, StarPreparer.chartMagLimit(mpUma))
        assertEquals(16.0, StarPreparer.chartMagLimit(mpUma.copy(magnitudeFaint = 14.6)))
        assertEquals(17.0, StarPreparer.chartMagLimit(mpUma.copy(magnitudeFaint = 18.0)))
    }

    // The lookup service's side.

    @Test
    fun aNewStarAsksForItsImagesOnceAndARefreshDoesNot() = runTest {
        val sent = mutableListOf<ImageRequest>()
        val withImages = StarPreparer({ list }, vsp, store, clock, images = { sent += it })

        withImages.prepare(mpUma.id)
        clock += 2.hours
        withImages.prepare(mpUma.id)
        clock += 61.days
        withImages.prepare(mpUma.id)

        val request = sent.single()
        assertEquals(mpUma.raHours * 15.0, request.raDegrees, 1e-9)
        assertEquals(mpUma.decDegrees, request.decDegrees)
        assertEquals(30, request.frameArcmin)
        assertEquals("photometry", request.requestedBy)
        assertEquals("dss2color/hero/30arcmin/170.1570_39.3502.jpg", request.heroPath())
    }

    @Test
    fun aFailedImageRequestDoesNotFailTheStar() = runTest {
        val failing = StarPreparer({ list }, vsp, store, clock, images = { error("Pub/Sub answered HTTP 503") })

        assertEquals(PrepareOutcome.WRITTEN, failing.prepare(mpUma.id))
        assertNotNull(store.files[StarPaths.star(mpUma.id)])
    }

    @Test
    fun starIdsAreVsxIdsOnly() {
        assertTrue(StarPaths.isStarId("vsx25269"))
        listOf("vsx", "vsx0", "mpuma", "sa98", "vsx1/../x", "VSX12", "vsx12345678901").forEach { assertTrue(!StarPaths.isStarId(it), it) }
    }
}
