package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.Designations
import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import java.io.File
import kotlin.math.PI
import kotlin.math.sqrt

/** One row of a source catalogue from VizieR, already in the build's terms. */
data class VizierEntry(
    val designation: String,
    val raDegrees: Double,
    val decDegrees: Double,
    val type: ObjectType,
    val subType: String,
    val size: Size?,
    /** Another designation the row gives for the same object (an Arp galaxy's NGC number), if any. */
    val sameAs: String? = null,
)

/**
 * The original catalogues for the objects OpenNGC doesn't cover, as VizieR serves them: positions
 * and sizes from the catalogue that named the object. Fetched once with `fetch` and committed in
 * `cache/vizier/`, so the build is reproducible and never waits on CDS.
 */
class VizierTables(private val dir: File) {

    /** What to fetch: file name → VizieR query (columns kept small; J2000 positions added by VizieR). */
    enum class Table(val file: String, val query: String) {
        SHARPLESS("sharpless.tsv", "-source=VII/20&-out=Sh2,Diam"),
        BARNARD("barnard.tsv", "-source=VII/220A&-out=Barn,Diam"),
        LDN("ldn.tsv", "-source=VII/7A&-out=LDN,Area"),
        VDB("vdb.tsv", "-source=VII/21&-out=VdB,BRadMax,RRadMax"),
        ACO("aco.tsv", "-source=VII/110A&-out=ACO"),
        PN("pn.tsv", "-source=V/84/main&-out=PNG,Name"),
        PN_DIAMETERS("pn-diameters.tsv", "-source=V/84/diam&-out=PNG,oDiam"),
        ARP("arp.tsv", "-source=VII/192&-out=Arp,Name,Size"),
        LBN("lbn.tsv", "-source=VII/9&-out=Seq,Diam1,Diam2"),
        WOLF_RAYET("wolf-rayet.tsv", "-source=III/215&-out=WR"),
        ;

        fun url(mirror: String) = "$mirror/viz-bin/asu-tsv?$query&-out.add=_RAJ2000,_DEJ2000&-out.max=unlimited"
    }

    private val byKey: Map<String, VizierEntry> by lazy {
        buildMap {
            fun add(e: VizierEntry) = putIfAbsent(Designations.key(e.designation), e)
            rows(Table.SHARPLESS).filter { it.int("Sh2") != null }.forEach { r ->
                add(entry("Sh2-${r.int("Sh2")}", r, ObjectType.NEBULA, "Emission Nebula", r.double("Diam")?.let { Size(it) }))
            }
            rows(Table.BARNARD).filter { it.text("Barn").isNotEmpty() }.forEach { r ->
                add(entry("B ${r.text("Barn")}", r, ObjectType.NEBULA, "Dark Nebula", r.double("Diam")?.let { Size(it) }))
            }
            rows(Table.LDN).filter { it.int("LDN") != null }.forEach { r ->
                // Lynds gives an area in square degrees; the size is the diameter of a circle that large.
                val diameter = r.double("Area")?.let { 2 * sqrt(it / PI) * 60 }
                add(entry("LDN ${r.int("LDN")}", r, ObjectType.NEBULA, "Dark Nebula", diameter?.let { Size(round1(it)) }))
            }
            rows(Table.VDB).filter { it.int("VdB") != null }.forEach { r ->
                // Van den Bergh gives the largest radius on the blue and red plates.
                val radius = listOfNotNull(r.double("BRadMax"), r.double("RRadMax")).maxOrNull()
                add(entry("vdB ${r.int("VdB")}", r, ObjectType.NEBULA, "Reflection Nebula", radius?.let { Size(round1(2 * it)) }))
            }
            rows(Table.ACO).filter { it.int("ACO") != null }.forEach { r ->
                add(entry("ACO ${r.int("ACO")}", r, ObjectType.GALAXY, "Cluster of Galaxies", null))
            }
            val pnDiameters = rows(Table.PN_DIAMETERS).associate { it.text("PNG") to it.double("oDiam")?.takeIf { d -> d > 0 } }
            rows(Table.PN).filter { ABELL_PN.matches(it.text("Name")) }.forEach { r ->
                val number = ABELL_PN.matchEntire(r.text("Name"))!!.groupValues[1]
                // Diameters are in arcseconds.
                val diameter = pnDiameters[r.text("PNG")]?.let { round1(it / 60) }
                add(entry("Abell $number", r, ObjectType.NEBULA, "Planetary Nebula", diameter?.let { Size(it) }))
            }
            rows(Table.LBN).filter { it.int("Seq") != null }.forEach { r ->
                // Lynds' bright nebulae are numbered by their sequence in the catalogue.
                val major = r.double("Diam1")
                add(entry("LBN ${r.int("Seq")}", r, ObjectType.NEBULA, "Bright Nebula", major?.let { Size(it, r.double("Diam2")?.takeIf { m -> m != it }) }))
            }
            rows(Table.WOLF_RAYET).filter { it.text("WR").isNotEmpty() }.forEach { r ->
                add(entry("WR ${r.text("WR")}", r, ObjectType.STAR, "Wolf-Rayet Star", null))
            }
            rows(Table.ARP).filter { it.int("Arp") != null }.forEach { r ->
                add(entry("Arp ${r.int("Arp")}", r, ObjectType.GALAXY, "Interacting Galaxies", r.double("Size")?.let { Size(it) }, sameAs = r.text("Name")))
            }
        }
    }

    /** The row for [designation] (`Sh2-101`, `B 33`, `Abell 39`, `ACO 1656`, `Arp 273`), or null. */
    fun find(designation: String): VizierEntry? = byKey[Designations.key(designation)]

    private fun entry(designation: String, r: Row, type: ObjectType, subType: String, size: Size?, sameAs: String? = null) =
        VizierEntry(designation, r.double("_RAJ2000")!!, r.double("_DEJ2000")!!, type, subType, size, sameAs?.let(::firstDesignation))

    /** Arp's names read `NGC 4038 + 39` or `MESSIER 65 + 66`; the first designation stands for the object. */
    private fun firstDesignation(name: String): String? =
        Designations.inText(name.replace("MESSIER", "M")).firstOrNull() ?: name.trim().takeIf { it.isNotEmpty() }

    private class Row(private val values: Map<String, String>) {
        fun text(column: String) = values[column].orEmpty().trim()
        fun double(column: String) = text(column).toDoubleOrNull()
        fun int(column: String): Int? = text(column).toIntOrNull()
    }

    /** VizieR's TSV: `#` comments, a header, a units line and a dashes line, then rows. */
    private fun rows(table: Table): List<Row> {
        val file = File(dir, table.file)
        require(file.exists()) { "Missing ${file.path}; run the job with `fetch` first." }
        val lines = file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        val header = lines.first().split('\t').map { it.trim() }
        val rows = lines.drop(3).map { line -> Row(header.zip(line.split('\t')).toMap()) }
        // The diameters table has no positions of its own; it is joined to the main table by PNG number.
        return if (table == Table.PN_DIAMETERS) rows else rows.filter { it.double("_RAJ2000") != null && it.double("_DEJ2000") != null }
    }

    companion object {
        /** VizieR mirrors, in the order tried. CDS's own has been unreliable since November 2026. */
        val MIRRORS = listOf("https://vizier.cfa.harvard.edu", "https://vizier.idia.ac.za", "https://vizier.cds.unistra.fr")

        /** Abell's planetaries are named `A 39` in the Strasbourg-ESO catalogue. */
        private val ABELL_PN = Regex("""A (\d+)""")

        private fun round1(x: Double) = Math.round(x * 10) / 10.0
    }
}
