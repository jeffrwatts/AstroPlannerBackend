package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import com.jeffrwatts.astroplanner.backend.resolver.ResolveOutcome
import com.jeffrwatts.astroplanner.backend.resolver.ResolvedObject
import com.jeffrwatts.astroplanner.backend.resolver.ResolverChain
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class ResolveServiceTest {
    private val clock = TestClock()
    private val source = ScriptedSource()
    private val reference = ScriptedSource(ResolveOutcome.NotFound)
    private val store = InMemoryResolvedNameStore()
    private val published = mutableListOf<ImageRequest>()
    private val images = LookupImageRequests({ published += it })

    private fun service(
        outsideLookups: Boolean = true,
        outsidePerMinute: Int = 100,
        store: ResolvedNameStore = this.store,
        images: LookupImageRequests? = this.images,
    ) = ResolveService(
        catalog = { CATALOG },
        reference = reference,
        outside = ResolverChain(listOf(source)),
        store = store,
        outsideLookups = outsideLookups,
        outsideLimiter = RateLimiter(outsidePerMinute, 1.minutes, clock),
        clock = clock,
        images = images,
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

    @Test
    fun answersFromOutsideTheCatalogCarryTheirFrameAndAskForImagesOnce() = runTest {
        val first = service().resolve(objectName("Arp 273"))
        service().resolve(objectName("arp273"))

        val frame = assertNotNull(first.obj).frameArcmin
        assertEquals(30, frame, "a galaxy pair without a size: the catalog's default for its kind")
        assertEquals(listOf(ImageRequest(raDegrees = ARP_273.raDegrees, decDegrees = ARP_273.decDegrees, frameArcmin = frame, name = "UGC 1810", requestedBy = "lookup")), published)
    }

    @Test
    fun referenceAnswersAreFramedFromTheirSizeAndAskForImages() = runTest {
        val m76 = ResolvedObject("NGC 650", listOf("M 76"), 25.58, 51.575, ObjectType.NEBULA, "Planetary Nebula", "PN", "openngc", sizeArcmin = 4.8)
        reference.answer = ResolveOutcome.Found(m76)

        val obj = assertNotNull(service().resolve(objectName("M76")).obj)

        assertEquals(4.8, obj.sizeArcmin)
        assertEquals(9, obj.frameArcmin, "1.75 × 4.8′, rounded up")
        assertEquals(listOf("NGC 650"), published.map { it.name })
    }

    @Test
    fun catalogAnswersAskForNoImages() = runTest {
        val obj = assertNotNull(service().resolve(objectName("Wizard Nebula")).obj)
        assertEquals("ngc7380", obj.catalogId)
        assertEquals(emptyList(), published, "the Sky images workflow makes the catalog's")
    }

    @Test
    fun aFailedPublishDoesNotFailTheLookupAndIsTriedAgain() = runTest {
        var fail = true
        val flaky = LookupImageRequests({ if (fail) error("pubsub down") else published += it })

        assertEquals(ResolveResponse.Status.found, service(images = flaky).resolve(objectName("Arp 273")).status)
        fail = false
        service(images = flaky).resolve(objectName("Arp 273"))

        assertEquals(1, published.size)
    }
}
