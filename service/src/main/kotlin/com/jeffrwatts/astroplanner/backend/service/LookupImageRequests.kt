package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.resolver.ResolvedObject
import kotlinx.coroutines.withTimeout
import org.slf4j.LoggerFactory
import java.util.Collections
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Asks the image worker for a looked-up object's survey images (ADR 0006), so a saved object gets
 * its hero, thumbnail and fields as a catalog object does. Each object is asked for once per
 * instance: the worker skips images the bucket has, so a repeat after a restart costs little.
 *
 * Published inside the lookup, with a short timeout, rather than after it: Cloud Run gives an
 * instance CPU only while it answers a request, so work left for later may not run. A failed or
 * slow publish is logged and the lookup is answered anyway.
 */
class LookupImageRequests(
    private val publisher: ImageRequestPublisher,
    private val timeout: Duration = 3.seconds,
    private val remembered: Int = 10_000,
) {
    private val log = LoggerFactory.getLogger(LookupImageRequests::class.java)
    private val asked: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    suspend fun request(obj: ResolvedObject, frameArcmin: Int) {
        val request = ImageRequest(
            raDegrees = obj.raDegrees,
            decDegrees = obj.decDegrees,
            frameArcmin = frameArcmin,
            name = obj.mainId,
            requestedBy = "lookup",
        )
        if (request.problem() != null) return
        val path = request.heroPath()
        if (!asked.add(path)) return
        if (asked.size > remembered) asked.clear()
        try {
            withTimeout(timeout) { publisher.publish(request) }
        } catch (e: CancellationException) {
            // A timeout is a failed publish; the caller's own cancellation is not swallowed.
            if (e !is kotlinx.coroutines.TimeoutCancellationException) throw e
            asked.remove(path)
            log.warn("image request for {} timed out", obj.mainId)
        } catch (e: Exception) {
            asked.remove(path)
            log.warn("image request for {} failed: {}", obj.mainId, e.message)
        }
    }
}
