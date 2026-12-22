package com.jeffrwatts.astroplanner.backend.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RateLimiterAndConfigTest {
    @Test
    fun limitResetsWhenTheWindowEnds() {
        val clock = TestClock()
        val limiter = RateLimiter(2, 1.minutes, clock)
        assertNull(limiter.acquire("a"))
        assertNull(limiter.acquire("a"))
        clock += 20.seconds
        assertEquals(40.seconds, limiter.acquire("a"))
        assertNull(limiter.acquire("b"), "keys are counted separately")
        clock += 40.seconds
        assertNull(limiter.acquire("a"))
    }

    @Test
    fun configFromTheEnvironment() {
        val config = Config.fromEnvironment(
            mapOf("PORT" to "9000", "APP_CHECK_MODE" to "monitor", "FIREBASE_PROJECT_NUMBER" to "662528039437", "OUTSIDE_LOOKUPS" to "off", "LIMIT_INSTALL_PER_HOUR" to "5"),
        )
        assertEquals(9000, config.port)
        assertEquals(AppCheckMode.MONITOR, config.appCheckMode)
        assertFalse(config.outsideLookups)
        assertEquals(5, config.limits.perInstallPerHour)
        assertFailsWith<IllegalArgumentException> { Config.fromEnvironment(mapOf("APP_CHECK_MODE" to "enforce")) }
    }

    @Test
    fun firestoreDocumentIdsAreSafeForAnyKey() {
        val id = FirestoreResolvedNameStore.documentId("ic59/ic63")
        assertEquals(64, id.length)
        assertFalse('/' in id)
    }
}
