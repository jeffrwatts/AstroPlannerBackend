package com.jeffrwatts.astroplanner.backend.photometry

import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The campaigns file's rules (`specs/photometry-campaigns-v1.md`), offline. */
class CampaignsTest {
    private val today = LocalDate.parse("2026-12-28")
    private val page = Campaigns.parsePage(File("src/test/resources/campaigns-page.json").readText())

    private fun campaign(types: String? = "Photometry", start: String? = "2026-01-01", end: String? = null) =
        AavsoCampaign(id = 1, title = "t", requestedDataTypes = types, startDate = start, endDate = end)

    @Test
    fun parsesAavsosPage() {
        assertEquals(listOf(943, 938, 929, 907), page.results.map { it.id })
        val c938 = page.results.single { it.id == 938 }
        assertEquals("2027-04-30", c938.endDate)
        assertTrue("MP UMa" in c938.target!!)
    }

    @Test
    fun keepsCurrentPhotometryCampaignsOnly() {
        val kept = page.results.filter { Campaigns.isCurrentPhotometry(it, today) }.map { it.id }
        assertEquals(listOf(938, 929, 907), kept, "943 asks for spectroscopy only")
        assertTrue(Campaigns.isCurrentPhotometry(campaign(types = "Spectroscopy, Photometry"), today))
        assertFalse(Campaigns.isCurrentPhotometry(campaign(types = null), today))
    }

    @Test
    fun anEndDateDecidesWhenThereIsOne() {
        assertTrue(Campaigns.isCurrentPhotometry(campaign(end = "2026-12-28"), today), "ends today")
        assertFalse(Campaigns.isCurrentPhotometry(campaign(end = "2026-12-27"), today))
        assertFalse(Campaigns.isCurrentPhotometry(campaign(start = "2026-12-01", end = "2026-12-27"), today))
    }

    @Test
    fun openEndedCampaignsCountForTwoYears() {
        assertTrue(Campaigns.isCurrentPhotometry(campaign(start = "2024-12-28"), today))
        assertFalse(Campaigns.isCurrentPhotometry(campaign(start = "2024-12-27"), today), "a stale 'active' campaign")
        assertFalse(Campaigns.isCurrentPhotometry(campaign(start = null), today))
    }

    @Test
    fun namesMatchAsTheAppsSearchDoes() {
        assertEquals(Campaigns.key("V0380 Oph"), Campaigns.key("V380 Oph"))
        assertEquals("mpuma", Campaigns.key("MP UMa"))
        assertEquals("atoj1030204082002", Campaigns.key("ATO J103.0204-08.2002"))
        assertEquals("v1935cen", Campaigns.key("V1935 Cen"), "four digits stay")
    }

    @Test
    fun vsxIsAskedForItsZeroPaddedSpellingToo() {
        assertEquals(listOf("V380 Oph", "V0380 Oph"), Campaigns.vsxSpellings("V380 Oph"))
        assertEquals(listOf("V0336 Aps"), Campaigns.vsxSpellings("V0336 Aps"))
        assertEquals(listOf("V1935 Cen"), Campaigns.vsxSpellings("V1935 Cen"))
        assertEquals(listOf("RU Peg"), Campaigns.vsxSpellings(" RU Peg "))
    }

    @Test
    fun aVsxRowBecomesATargetWithTheIndexsIdScheme() {
        val row = VsxRow(
            oid = 20866, name = "V0380 Oph", type = "NL/VY", periodText = "0.153476600000", epochHjd = null,
            magnitudeBright = 14.3, bandBright = "V", magnitudeFaint = 1.2, faintIsAmplitude = true, bandFaint = "V",
            raDegrees = 267.55676, decDegrees = 6.09147,
        )
        val t = Campaigns.targetFromVsx("V380 Oph", row)
        assertEquals("vsx20866", t.id)
        assertEquals("V0380 Oph", t.vsxName)
        assertEquals(17.8371173, t.raHours)
        assertEquals(15.5, t.magnitudeFaint!!, 1e-9, "an amplitude is added to the bright end")
        assertNull(t.inIndex)
        assertNull(Campaigns.targetFromVsx("V0380 Oph", row).vsxName, "no vsxName when it is the same")
    }

    @Test
    fun theFileListsNewestFirstAndReadsBack() {
        val a = Campaigns.campaignOf(page.results.single { it.id == 907 }, listOf(CampaignTarget(name = "V7994 Sgr")))
        val b = Campaigns.campaignOf(page.results.single { it.id == 938 }, listOf(CampaignTarget(name = "MP UMa", id = "vsx136545", inIndex = true)))
        val file = CampaignsFile(fetchedAt = "2026-12-28T12:00:00Z", credits = Campaigns.CREDITS, campaigns = Campaigns.ordered(listOf(a, b)))
        assertEquals(listOf(938, 907), file.campaigns.map { it.id })
        val text = Campaigns.toText(file)
        assertEquals(file, Campaigns.parse(text))
        assertEquals(file.campaigns.size, text.lines().count { it.startsWith("    {\"id\":") }, "one campaign per line")
        assertTrue("1 unresolved" in Campaigns.report(file))
    }
}
