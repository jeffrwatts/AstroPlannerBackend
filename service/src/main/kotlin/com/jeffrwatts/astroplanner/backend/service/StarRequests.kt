package com.jeffrwatts.astroplanner.backend.service

import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

sealed interface StarAnswer {
    /** The prepared star file, as stored. */
    data class Ready(val text: String) : StarAnswer

    /** Queued (now or earlier); ask again later. */
    data object Preparing : StarAnswer

    /** Not a star on the published list. */
    data object NotOnList : StarAnswer

    /** Today's quota of new stars is used up; cached stars are still answered. */
    data object DailyLimit : StarAnswer

    /** The list, the bucket or the queue could not be reached. */
    data object Unavailable : StarAnswer
}

/**
 * A request to add a star (backend ADR 0008): the cached file when there is one, otherwise a task in the
 * throttled queue. A file older than [refreshAfterDays] is answered as it is and refreshed in the
 * background, named by star and month so repeated requests make one refresh.
 */
class StarRequests(
    private val variables: suspend () -> Set<String>,
    private val store: StarStore,
    private val queue: PrepareQueue,
    /** New preparations allowed a day (per instance), whatever the callers: bounds what reaches AAVSO. */
    private val dailyLimiter: RateLimiter,
    private val clock: Clock = Clock.System,
    private val refreshAfterDays: Int = 60,
) {
    private val log = LoggerFactory.getLogger(StarRequests::class.java)

    /** Task names this instance has queued: asking again for one costs nothing from the daily quota. */
    private val queued = ConcurrentHashMap.newKeySet<String>()

    suspend fun request(id: String): StarAnswer = try {
        val known = variables()
        when {
            known.isEmpty() -> StarAnswer.Unavailable
            id !in known -> StarAnswer.NotOnList
            else -> answer(id)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("star {}: {}", id, e.message)
        StarAnswer.Unavailable
    }

    private suspend fun answer(id: String): StarAnswer {
        val stored = store.read(StarPaths.star(id))
        if (stored == null) {
            return if (enqueueOnce(id, id)) StarAnswer.Preparing else StarAnswer.DailyLimit
        }
        val fetchedAt = starJson.decodeFromString(StarFile.serializer(), stored.text).fetchedAt
        val today = today(clock)
        if (daysBetween(fetchedAt, today) >= refreshAfterDays) {
            // The answer doesn't wait for the refresh, nor fail with it; past the quota it waits for another day.
            runCatching { enqueueOnce("$id-${today.substring(0, 7).replace("-", "")}", id) }
                .onFailure { log.warn("refresh {}: {}", id, it.message) }
        }
        return StarAnswer.Ready(stored.text)
    }

    /** False when today's quota is used up. Cloud Tasks merges names other instances queued. */
    private suspend fun enqueueOnce(taskName: String, id: String): Boolean {
        if (taskName in queued) return true
        if (dailyLimiter.acquire(DAILY_KEY) != null) return false
        queue.enqueue(taskName, id)
        if (queued.size > MAX_REMEMBERED) queued.clear()
        queued += taskName
        return true
    }

    companion object {
        private const val DAILY_KEY = "new-stars"
        private const val MAX_REMEMBERED = 10_000
        val DAY = 1.days
    }
}
