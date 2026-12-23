package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import com.jeffrwatts.astroplanner.backend.resolver.ResolveOutcome
import com.jeffrwatts.astroplanner.backend.resolver.ResolvedObject
import com.jeffrwatts.astroplanner.backend.resolver.ResolverChain
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class ResolveServiceTest {
    private val clock = TestClock()
    private val source = ScriptedSource()
    private val reference = ScriptedSource(ResolveOutcome.NotFound)
    private val store = InMemoryResolvedNameStore()

    private fun service(
        outsideLookups: Boolean = true,
        outsidePerMinute: Int = 100,
        store: ResolvedNameStore = this.store,
    ) = ResolveService(
        catalog = { CATALOG },
        reference = reference,
        outside = ResolverChain(listOf(source)),
        store = store,
        outsideLookups = outsideLookups,
        outsideLimiter = RateLimiter(outsidePerMinute, 1.minutes, clock),
        clock = clock,
    )

    @Test
    fun catalogAnswersFirstAndSaysWhichEntry() = runTest {
        val response = service().resolve(objectName("Wizard Nebula"))
        assertEquals(ResolveResponse.Status.found, response.status)
        assertEquals("ngc7380", response.obj?.catalogId)
        assertEquals(true, response.cached)
        assertEquals(0, source.calls)
    }

    @Test
    fun referenceDataAnswersBeforeTheStoreAndOutsideWithoutCountingOrStoring() = runTest {
        val m42 = ResolvedObject("NGC 1976", listOf("Orion Nebula", "M 42"), 83.82, -5.39, ObjectType.NEBULA, "Emission Nebula", "Cl+N", "openngc")
        reference.answer = ResolveOutcome.Found(m42)
        val response = service(outsidePerMinute = 0).resolve(objectName("M42"))
        assertEquals("NGC 1976", response.obj?.mainId)
        assertEquals("openngc", response.obj?.source)
        assertEquals(true, response.cached)
        assertNull(response.obj?.catalogId)
        assertEquals(0, source.calls)
        assertNull(store.get(objectName("M42").key))
    }

    @Test
    fun outsideAnswersAreStoredForEveryone() = runTest {
        val first = service().resolve(objectName("Arp 273"))
        val second = service().resolve(objectName("arp273"))
        assertEquals("UGC 1810", first.obj?.mainId)
        assertEquals(false, first.cached)
        assertEquals("UGC 1810", second.obj?.mainId)
        assertEquals(true, second.cached)
        assertEquals(1, source.calls)
        assertNull(second.obj?.catalogId)
    }

    @Test
    fun notFoundIsRememberedForADay() = runTest {
        source.answer = ResolveOutcome.NotFound
        repeat(3) { assertEquals(ResolveResponse.Status.notFound, service().resolve(objectName("Notreal 1")).status) }
        assertEquals(1, source.calls)

        clock += 25.hours
        service().resolve(objectName("Notreal 1"))
        assertEquals(2, source.calls)
    }

    @Test
    fun anOutageIsNeverRemembered() = runTest {
        source.answer = ResolveOutcome.Unavailable("down")
        assertEquals(ResolveResponse.Status.unavailable, service().resolve(objectName("Arp 273")).status)
        source.answer = ResolveOutcome.Found(ARP_273)
        assertEquals(ResolveResponse.Status.found, service().resolve(objectName("Arp 273")).status)
        assertEquals(2, source.calls)
    }

    @Test
    fun killSwitchStopsOutsideLookupsButNotTheCatalogOrCache() = runTest {
        service().resolve(objectName("Arp 273"))
        val paused = service(outsideLookups = false)
        assertEquals(ResolveResponse.Status.found, paused.resolve(objectName("Wizard Nebula")).status)
        assertEquals(ResolveResponse.Status.found, paused.resolve(objectName("Arp 273")).status)
        assertEquals(ResolveResponse.Status.unavailable, paused.resolve(objectName("Arp 274")).status)
        assertEquals(1, source.calls)
    }

    @Test
    fun globalOutsideLimit() = runTest {
        val service = service(outsidePerMinute = 2)
        listOf("A 1", "A 2").forEach { service.resolve(objectName(it)) }
        val third = service.resolve(objectName("A 3"))
        assertEquals(ResolveResponse.Status.unavailable, third.status)
        assertEquals(2, source.calls)
    }

    @Test
    fun aBrokenStoreDoesNotBreakLookups() = runTest {
        val broken = object : ResolvedNameStore {
            override suspend fun get(key: String): StoredAnswer? = error("firestore down")
            override suspend fun put(key: String, answer: StoredAnswer) = error("firestore down")
        }
        val response = service(store = broken).resolve(objectName("Arp 273"))
        assertIs<ResolveResponse>(response)
        assertEquals(ResolveResponse.Status.found, response.status)
    }
}
