package com.jeffrwatts.astroplanner.backend.service

import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

sealed interface PrepareAnswer {
    /** Queued now, queued already, or prepared already: the file is or will be in the bucket. */
    data object Accepted : PrepareAnswer

    /** Not a variable in the photometry index: it can never be prepared. */
    data object NotInIndex : PrepareAnswer

    /** Today's quota of new stars is used up. */
    data object DailyLimit : PrepareAnswer

    /** The index, the bucket or the queue could not be reached. */
    data object Unavailable : PrepareAnswer
}

/**
 * A request to prepare a star the bucket doesn't have yet (app ADR 0033). It never returns the star:
 * the app keeps reading the bucket. A star already prepared or queued costs nothing from the daily
 * quota, so retries and repeats are free.
 */
class PrepareRequests(
    private val variables: suspend () -> Set<String>,
    private val store: StarStore,
    private val queue: PrepareQueue,
    /** New stars queued a day (per instance), whatever the callers: bounds what reaches AAVSO. */
    private val dailyLimiter: RateLimiter,
) {
    private val log = LoggerFactory.getLogger(PrepareRequests::class.java)

    /** Stars this instance has queued: asking again costs nothing. Cloud Tasks merges what other instances queued. */
    private val queued = ConcurrentHashMap.newKeySet<String>()

    suspend fun request(id: String): PrepareAnswer = try {
        val known = variables()
        when {
            known.isEmpty() -> PrepareAnswer.Unavailable
            id !in known -> PrepareAnswer.NotInIndex
            id in queued || store.read(StarPaths.star(id)) != null -> PrepareAnswer.Accepted
            dailyLimiter.acquire(DAILY_KEY) != null -> PrepareAnswer.DailyLimit
            else -> {
                queue.enqueue(id, id)
                if (queued.size > MAX_REMEMBERED) queued.clear()
                queued += id
                PrepareAnswer.Accepted
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("prepare {}: {}", id, e.message)
        PrepareAnswer.Unavailable
    }

    companion object {
        private const val DAILY_KEY = "new-stars"
        private const val MAX_REMEMBERED = 10_000
        val DAY = 1.days
    }
}
