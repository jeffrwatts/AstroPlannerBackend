package com.jeffrwatts.astroplanner.backend.service

import com.jeffrwatts.astroplanner.backend.resolver.CatalogEntry
import com.jeffrwatts.astroplanner.backend.resolver.CatalogResolver
import com.jeffrwatts.astroplanner.backend.resolver.NameResolver
import com.jeffrwatts.astroplanner.backend.resolver.ObjectName
import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import com.jeffrwatts.astroplanner.backend.resolver.ResolveOutcome
import com.jeffrwatts.astroplanner.backend.resolver.ResolvedObject
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

class TestClock(var now: Instant = Instant.fromEpochSeconds(1_800_000_000)) : Clock {
    override fun now() = now
    operator fun plusAssign(d: Duration) { now += d }
}

val ARP_273 = ResolvedObject("UGC 1810", listOf("Arp 273"), 35.37, 39.38, ObjectType.GALAXY, "Interacting Galaxies", "IG", "sesame")

val CATALOG = CatalogResolver(
    listOf(CatalogEntry("ngc7380", "Wizard Nebula", listOf("NGC 7380", "Sh2-142"), emptyList(), 22.7891694, 58.1324167, ObjectType.NEBULA, "Emission Nebula")),
)

/** An outside source with a scripted answer that counts how often it was asked. */
class ScriptedSource(var answer: ResolveOutcome = ResolveOutcome.Found(ARP_273)) : NameResolver {
    override val name = "scripted"
    var calls = 0
    override suspend fun resolve(name: ObjectName): ResolveOutcome { calls++; return answer }
}

fun objectName(text: String) = requireNotNull(ObjectName.parse(text))
