package com.jeffrwatts.astroplanner.backend.service

import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Counts requests per key in fixed windows and refuses past [limit] until the window ends.
 * In memory, per instance: enough to stop one caller from running up outside calls, and it
 * needs no storage of addresses or install IDs.
 */
class RateLimiter(
    private val limit: Int,
    private val window: Duration,
    private val clock: Clock = Clock.System,
) {
    private data class Count(val windowStart: Instant, val count: Int)

    private val counts = ConcurrentHashMap<String, Count>()

    /** Null if allowed (and counted); otherwise how long until the window ends. */
    fun acquire(key: String): Duration? {
        val now = clock.now()
        if (counts.size > MAX_KEYS) counts.entries.removeIf { now - it.value.windowStart >= window }
        var refusedFor: Duration? = null
        counts.compute(key) { _, current ->
            when {
                current == null || now - current.windowStart >= window -> Count(now, 1)
                current.count < limit -> current.copy(count = current.count + 1)
                else -> current.also { refusedFor = window - (now - current.windowStart) }
            }
        }
        return refusedFor
    }

    private companion object {
        const val MAX_KEYS = 10_000
    }
}
