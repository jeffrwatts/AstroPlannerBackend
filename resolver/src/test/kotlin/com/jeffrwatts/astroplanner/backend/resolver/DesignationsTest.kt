package com.jeffrwatts.astroplanner.backend.resolver

import kotlin.test.Test
import kotlin.test.assertEquals

class DesignationsTest {
    @Test
    fun spellingsOfOneDesignationShareAKey() {
        val groups = listOf(
            listOf("M 42", "m42", "Messier 42", "messier042", "M042") to "m42",
            listOf("C 9", "c9", "Caldwell 9", "C009") to "c9",
            listOf("Sh2-155", "SH 2-155", "sh 2-155", "Sharpless 155", "Sharpless 2-155", "Sh2-0155") to "sh2-155",
            listOf("NGC 869", "NGC0869", "ngc869") to "ngc869",
            listOf("vdB 141", "van den Bergh 141", "VDB141") to "vdb141",
            listOf("B 33", "Barnard 33", "B033") to "b33",
            listOf("Rosette Nebula", "rosette nebula") to "rosettenebula",
        )
        for ((spellings, key) in groups) for (s in spellings) assertEquals(key, Designations.key(s), s)
    }

    @Test
    fun designationsAreShownTheUsualWay() {
        assertEquals("NGC 869", Designations.display("NGC0869"))
        assertEquals("Sh2-155", Designations.display("SH 2-155"))
        assertEquals("vdB 141", Designations.display("vdb141"))
        assertEquals("Wizard Nebula", Designations.display("Wizard Nebula"))
    }

    @Test
    fun designationsAreFoundInNamesAndIds() {
        assertEquals(listOf("IC 59", "IC 63"), Designations.inText("Ghosts of Cass (IC59, IC63)"))
        assertEquals(listOf("B 3", "IC 348", "LBN 749"), Designations.inText("Barnard 3, IC 348 and LBN 749"))
        assertEquals(listOf("NGC 4631", "NGC 4656"), Designations.inText("Whale (NGC 4631) & Hockey Stick (NGC 4656)"))
        assertEquals(listOf("Abell 1060"), Designations.inText("The Hydra Cluster (Abell 1060)"))
        assertEquals(emptyList(), Designations.inText("Comet of Dust"))
        assertEquals(listOf("M 106", "NGC 4217"), Designations.inId("m106ngc4217"))
        assertEquals(listOf("B 3", "IC 348"), Designations.inId("barn3ic348"))
        assertEquals(listOf("Sh2-101"), Designations.inId("sh2-101"))
        assertEquals(listOf("B 72"), Designations.inId("barnard72"))
        assertEquals(emptyList(), Designations.inId("markarian"))
    }
}
