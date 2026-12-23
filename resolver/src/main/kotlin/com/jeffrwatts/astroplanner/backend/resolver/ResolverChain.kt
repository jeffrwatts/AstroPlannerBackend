package com.jeffrwatts.astroplanner.backend.resolver

import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Asks each resolver in order and returns the first object found.
 *
 * - "Not found" from one source moves on to the next: NED knows galaxies SIMBAD may not.
 * - A source that fails or takes longer than [timeout] also moves on, and counts toward its
 *   [CircuitBreaker]: after [failuresToOpen] failures in a row it is skipped for [openFor], so a
 *   service that is down costs one timeout, not one per lookup.
 * - The result is [ResolveOutcome.NotFound] only if every source answered "not found". If any
 *   could not answer, it is [ResolveOutcome.Unavailable], so the caller doesn't remember a name as
 *   unknown because of an outage.
 */
class ResolverChain(
    private val resolvers: List<NameResolver>,
    private val timeout: Duration = 8.seconds,
    failuresToOpen: Int = 3,
    openFor: Duration = 5.minutes,
    timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val breakers = resolvers.associate { it.name to CircuitBreaker(failuresToOpen, openFor, timeSource) }

    /** Each source's result for the last lookup, for logs and tests. */
    data class Attempt(val resolver: String, val outcome: String)

    data class Result(val outcome: ResolveOutcome, val attempts: List<Attempt>)

    suspend fun resolve(name: ObjectName): Result {
        val attempts = mutableListOf<Attempt>()
        var anyUnavailable = false
        for (resolver in resolvers) {
            val breaker = breakers.getValue(resolver.name)
            if (!breaker.allowsRequest()) {
                attempts += Attempt(resolver.name, "skipped: failing recently")
                anyUnavailable = true
                continue
            }
            val outcome = withTimeoutOrNull(timeout) { resolver.resolve(name) }
                ?: ResolveOutcome.Unavailable("no answer within $timeout")
            when (outcome) {
                is ResolveOutcome.Found -> {
                    breaker.recordSuccess()
                    attempts += Attempt(resolver.name, "found ${outcome.obj.mainId}")
                    return Result(outcome, attempts)
                }
                ResolveOutcome.NotFound -> {
                    breaker.recordSuccess()
                    attempts += Attempt(resolver.name, "not found")
                }
                is ResolveOutcome.Unavailable -> {
                    breaker.recordFailure()
                    anyUnavailable = true
                    attempts += Attempt(resolver.name, "unavailable: ${outcome.reason}")
                }
            }
        }
        val outcome = if (anyUnavailable) ResolveOutcome.Unavailable("no source found it, and some could not answer") else ResolveOutcome.NotFound
        return Result(outcome, attempts)
    }
}

/**
 * Closed: requests pass. After [failuresToOpen] failures in a row it opens and refuses requests
 * for [openFor]; then one request is let through to test the service again.
 */
class CircuitBreaker(
    private val failuresToOpen: Int,
    private val openFor: Duration,
    private val timeSource: TimeSource,
) {
    private var failures = 0
    private var openedAtMark: kotlin.time.TimeMark? = null

    @Synchronized
    fun allowsRequest(): Boolean {
        val opened = openedAtMark ?: return true
        if (opened.elapsedNow() < openFor) return false
        // Half open: let this one through. One more failure opens it again at once.
        openedAtMark = null
        failures = failuresToOpen - 1
        return true
    }

    @Synchronized
    fun recordSuccess() {
        failures = 0
        openedAtMark = null
    }

    @Synchronized
    fun recordFailure() {
        failures++
        if (failures >= failuresToOpen) openedAtMark = timeSource.markNow()
    }
}
