package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.resolver.CatalogResolver
import com.jeffrwatts.astroplanner.backend.resolver.NameResolver
import com.jeffrwatts.astroplanner.backend.resolver.ObjectName
import com.jeffrwatts.astroplanner.backend.resolver.ResolveOutcome
import com.jeffrwatts.astroplanner.backend.resolver.ResolvedObject
import com.jeffrwatts.astroplanner.backend.resolver.ResolverChain
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/**
 * Answers a lookup from the cheapest place that can:
 * 1. our catalog, in memory;
 * 2. reference data bundled with the service (OpenNGC), also in memory;
 * 3. the store of earlier answers;
 * 4. the outside sources, unless the kill switch is off or the global outside limit is reached.
 *
 * Steps 1 and 2 cost nothing, so they are neither stored nor counted against the outside limit.
 * Answers from outside are stored for everyone. A failing store never fails a lookup: it is
 * logged, and the lookup goes on as if nothing were stored.
 *
 * Every answer but the catalog's asks [images] for the object's survey images (ADR 0006): the
 * catalog's objects have theirs from the Sky images workflow, and the others have none until asked.
 */
class ResolveService(
    private val catalog: () -> CatalogResolver,
    private val reference: NameResolver,
    private val outside: ResolverChain,
    private val store: ResolvedNameStore,
    private val outsideLookups: Boolean,
    private val outsideLimiter: RateLimiter,
    private val clock: Clock = Clock.System,
    private val images: LookupImageRequests? = null,
) {
    private val log = LoggerFactory.getLogger(ResolveService::class.java)

    suspend fun resolve(name: ObjectName): ResolveResponse {
        (catalog().resolve(name) as? ResolveOutcome.Found)?.let {
            return ResolveResponse(ResolveResponse.Status.found, it.obj.toDto(catalogId = it.obj.mainId), cached = true)
        }

        (reference.resolve(name) as? ResolveOutcome.Found)?.let {
            return found(it.obj, cached = true)
        }

        when (val stored = safely("read") { store.get(name.key) }) {
            is StoredAnswer.Found -> return found(stored.obj, cached = true)
            is StoredAnswer.NotFound ->
                if (clock.now() - stored.storedAt < ResolvedNameStore.NOT_FOUND_LIFETIME) {
                    return ResolveResponse(ResolveResponse.Status.notFound, cached = true)
                }
            null -> Unit
        }

        if (!outsideLookups) return unavailable("Looking up objects outside the catalog is paused.")
        if (outsideLimiter.acquire(GLOBAL) != null) return unavailable("Too many lookups right now; try again in a minute.")

        val result = outside.resolve(name)
        log.info("outside lookup '{}': {}", name.key, result.attempts.joinToString("; ") { "${it.resolver} ${it.outcome}" })
        return when (val outcome = result.outcome) {
            is ResolveOutcome.Found -> {
                safely("write") { store.put(name.key, StoredAnswer.Found(outcome.obj, clock.now())) }
                found(outcome.obj, cached = false)
            }
            ResolveOutcome.NotFound -> {
                safely("write") { store.put(name.key, StoredAnswer.NotFound(clock.now())) }
                ResolveResponse(ResolveResponse.Status.notFound)
            }
            is ResolveOutcome.Unavailable -> unavailable("The lookup services are not answering; try again later.")
        }
    }

    /** An answer from outside the catalog: its images are asked for, then it is returned. */
    private suspend fun found(obj: ResolvedObject, cached: Boolean): ResolveResponse {
        val dto = obj.toDto()
        images?.request(obj, dto.frameArcmin)
        return ResolveResponse(ResolveResponse.Status.found, dto, cached = cached)
    }

    private fun unavailable(message: String) = ResolveResponse(ResolveResponse.Status.unavailable, message = message)

    private suspend fun <T> safely(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("store $what failed", e)
        null
    }

    private companion object {
        const val GLOBAL = "all"
    }
}
