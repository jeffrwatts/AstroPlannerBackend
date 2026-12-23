package com.jeffrwatts.astroplanner.backend.resolver

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OpenNgcResolverTest {
    private val header = "Name;Type;RA;Dec;Const;MajAx;MinAx;PosAng;B-Mag;V-Mag;J-Mag;H-Mag;K-Mag;SurfBr;Hubble;Pax;Pm-RA;Pm-Dec;RadVel;Redshift;Cstar U-Mag;Cstar B-Mag;Cstar V-Mag;M;NGC;IC;Cstar Names;Identifiers;Common names;NED notes;OpenNGC notes;Sources"

    // Rows in OpenNGC's own format: Name;Type;RA;Dec;...;Hubble(15th);...;M(24th);NGC;IC;Cstar Names;Identifiers;Common names;...
    private fun row(name: String, type: String, ra: String, dec: String, hubble: String = "", m: String = "", ngc: String = "", ic: String = "", ids: String = "", common: String = ""): String {
        val f = MutableList(32) { "" }
        f[0] = name; f[1] = type; f[2] = ra; f[3] = dec; f[14] = hubble; f[23] = m; f[24] = ngc; f[25] = ic; f[27] = ids; f[28] = common
        return f.joinToString(";")
    }

    private val resolver = OpenNgcResolver(
        listOf(
            listOf(
                header,
                row("NGC0224", "G", "00:42:44.35", "+41:16:08.6", hubble = "Sb", m = "031", ids = "PGC 002557,UGC 00454", common = "Andromeda Galaxy"),
                row("NGC2237", "Cl+N", "06:30:54.6", "+05:02:57", common = "Rosette A"),
                row("NGC7380", "Cl+N", "22:47:21.0", "+58:07:54"),
                row("NGC0650", "PN", "01:42:19.9", "+51:34:31", m = "076", common = "Little Dumbbell Nebula"),
                row("NGC0651", "Dup", "", "", ngc = "0650"),
                row("NGC0006", "NonEx", "", ""),
            ).joinToString("\n"),
            listOf(
                header,
                row("B033", "DrkN", "05:40:59.0", "-02:27:30", common = "Horsehead Nebula"),
                row("C009", "HII", "22:57:54.0", "+62:31:06", ids = "LBN 529,SH 2-155", common = "Cave Nebula"),
            ).joinToString("\n"),
        ),
    )

    private suspend fun found(text: String) = assertIs<ResolveOutcome.Found>(resolver.resolve(name(text)), text).obj

    @Test
    fun designationsMatchWithOrWithoutSpacesAndZeros() = runTest {
        for (text in listOf("NGC 224", "ngc224", "NGC 0224", "M 31", "m31", "Messier 31", "messier31", "Andromeda Galaxy", "PGC 2557", "UGC 454")) {
            assertEquals("NGC 224", found(text).mainId, text)
        }
    }

    @Test
    fun objectCarriesPositionTypeAndOtherNames() = runTest {
        val obj = found("M31")
        assertEquals(10.6848, obj.raDegrees, 1e-3)
        assertEquals(41.2691, obj.decDegrees, 1e-3)
        assertEquals(ObjectType.GALAXY, obj.type)
        assertEquals("Spiral Galaxy", obj.subType)
        assertEquals("G", obj.sourceType)
        assertEquals("openngc", obj.source)
        assertEquals(listOf("Andromeda Galaxy", "M 31", "PGC 002557", "UGC 00454"), obj.names)
    }

    @Test
    fun negativeDeclinationAndAddendumDesignations() = runTest {
        val obj = found("B 33")
        assertEquals("B 33", obj.mainId)
        assertEquals(-2.4583, obj.decDegrees, 1e-3)
        assertEquals("Dark Nebula", obj.subType)
        assertEquals("B 33", found("Horsehead Nebula").mainId)
    }

    @Test
    fun commonNamesAndIdentifiersFindAddendumObjectsButCaldwellNumbersDoNot() = runTest {
        val cave = found("Cave Nebula")
        assertEquals("SH 2-155", cave.mainId)
        assertEquals(344.475, cave.raDegrees, 1e-3)
        assertEquals("SH 2-155", found("Sh2-155").mainId)
        assertEquals(ResolveOutcome.NotFound, resolver.resolve(name("C 9")))
        assertEquals(ResolveOutcome.NotFound, resolver.resolve(name("C009")))
    }

    @Test
    fun duplicatesLeadToTheOriginalAndNonexistentEntriesAreLeftOut() = runTest {
        assertEquals("NGC 650", found("NGC 651").mainId)
        assertEquals(ResolveOutcome.NotFound, resolver.resolve(name("NGC 6")))
    }

    @Test
    fun unknownNameIsNotFound() = runTest {
        assertEquals(ResolveOutcome.NotFound, resolver.resolve(name("Arp 273")))
    }

    @Test
    fun bundledCopyLoadsAndAnswers() = runTest {
        val bundled = OpenNgcResolver.bundled()
        val m42 = assertIs<ResolveOutcome.Found>(bundled.resolve(name("M42"))).obj
        assertEquals("NGC 1976", m42.mainId)
        assertTrue(m42.names.any { it.contains("Orion") }, m42.names.toString())
        val ngc7380 = assertIs<ResolveOutcome.Found>(bundled.resolve(name("ngc7380"))).obj
        assertEquals(341.8, ngc7380.raDegrees, 0.1)
        assertEquals("SH 2-155", assertIs<ResolveOutcome.Found>(bundled.resolve(name("Cave Nebula"))).obj.mainId)
    }
}
