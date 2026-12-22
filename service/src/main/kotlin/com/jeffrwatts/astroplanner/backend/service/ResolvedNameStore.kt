package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.resolver.ResolvedObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** What we already know about a name, keyed by `ObjectName.key`. */
sealed interface StoredAnswer {
    val storedAt: Instant

    data class Found(val obj: ResolvedObject, override val storedAt: Instant) : StoredAnswer

    data class NotFound(override val storedAt: Instant) : StoredAnswer
}

/**
 * Answers from outside services, kept so each name is looked up outside once for everyone.
 * "Not found" is kept for [NOT_FOUND_LIFETIME] only, since a source may learn the name later;
 * "unavailable" is never kept.
 */
interface ResolvedNameStore {
    suspend fun get(key: String): StoredAnswer?
    suspend fun put(key: String, answer: StoredAnswer)

    companion object {
        val NOT_FOUND_LIFETIME: Duration = 24.hours
    }
}

/** For local runs and tests; forgets everything on restart. */
class InMemoryResolvedNameStore : ResolvedNameStore {
    private val answers = ConcurrentHashMap<String, StoredAnswer>()
    override suspend fun get(key: String) = answers[key]
    override suspend fun put(key: String, answer: StoredAnswer) {
        answers[key] = answer
    }
}
