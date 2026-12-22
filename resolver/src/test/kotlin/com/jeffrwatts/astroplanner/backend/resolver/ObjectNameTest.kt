package com.jeffrwatts.astroplanner.backend.resolver

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ObjectNameTest {
    @Test
    fun tidiesSpacing() {
        assertEquals("NGC 7380", ObjectName.parse("  NGC   7380 ")?.text)
    }

    @Test
    fun keyMatchesTheCatalogsIds() {
        assertEquals("m31", name("M 31").key)
        assertEquals("sh2-155", name("Sh2-155").key)
    }

    @Test
    fun acceptsRealIdentifiers() {
        listOf("[KPR2004b] 508", "Barnard's Loop", "2MASX J02212870+3922326", "Gaia DR2 332053546677806592", "M 1", "IC 59/IC 63")
            .forEach { assertEquals(it, ObjectName.parse(it)?.text, it) }
    }

    @Test
    fun refusesWhatNoObjectIsCalled() {
        listOf("", "   ", "a".repeat(65), "x\"; DROP", "<script>", "NGC 7380\n", "名前", "a&b", "100%")
            .forEach { assertNull(ObjectName.parse(it.replace("\n", "\u0000")), it) }
    }
}
