package com.jeffrwatts.astroplanner.backend.service

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

/** AAVSO's 20 seconds between chart requests, whatever the queue hands the worker. */
class SpacedVspSourceTest {
    @Test
    fun aBurstOfTasksIsSpacedTwentySecondsApart() = runTest {
        val starts = mutableListOf<Long>()
        val vsp = SpacedVspSource({ _, _, _ -> starts += testScheduler.currentTime; delay(2.seconds); "{}" }, timeSource = testScheduler.timeSource)

        (1..3).map { async { vsp.chart("s$it", 180, 15.0) } }.awaitAll()

        assertEquals(listOf(0L, 22_000L, 44_000L), starts, "each starts 20 s after the previous one ended")
    }

    @Test
    fun aRequestAfterAQuietSpellDoesNotWait() = runTest {
        val starts = mutableListOf<Long>()
        val vsp = SpacedVspSource({ _, _, _ -> starts += testScheduler.currentTime; "{}" }, timeSource = testScheduler.timeSource)

        vsp.chart("a", 180, 15.0)
        delay(60.seconds)
        vsp.chart("b", 180, 15.0)

        assertEquals(listOf(0L, 60_000L), starts)
    }

    @Test
    fun aFailedRequestStillCountsForTheSpacing() = runTest {
        val starts = mutableListOf<Long>()
        val vsp = SpacedVspSource(
            { _, _, _ -> starts += testScheduler.currentTime; if (starts.size == 1) error("VSP answered HTTP 503") else "{}" },
            timeSource = testScheduler.timeSource,
        )

        assertFailsWith<IllegalStateException> { vsp.chart("a", 180, 15.0) }
        vsp.chart("a", 180, 15.0)

        assertEquals(listOf(0L, 20_000L), starts)
    }
}
