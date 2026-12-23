package com.jeffrwatts.astroplanner.backend.resolver

import java.util.zip.GZIPInputStream

/** One OpenNGC entry, as the resolver and the catalog build read it. */
data class OpenNgcObject(
    /** OpenNGC's own name: `NGC0869`, `IC0434`, `B033`, `C009`. */
    val designation: String,
    /** OpenNGC's type code: `G`, `OCl`, `HII`, `DrkN`, … */
    val type: String,
    val raDegrees: Double,
    val decDegrees: Double,
    /** IAU abbreviation, e.g. `Per`; empty when OpenNGC has none. */
    val constellation: String,
    /** Major and minor axis in arcminutes; null when OpenNGC has no size. */
    val majorAxisArcmin: Double?,
    val minorAxisArcmin: Double?,
    val hubble: String,
    /** Messier number without leading zeros, or empty. */
    val messier: String,
    /** `NGC 869`, `IC 1805`: the NGC and IC numbers this entry is also known by. */
    val crossRefs: List<String>,
    /** Other catalog identifiers (`PGC 2557`, `SH 2-155`), padding removed. */
    val identifiers: List<String>,
    val commonNames: List<String>,
) {
    /** True for the addendum's Caldwell entries (`C009`, `C014`, `C041`, `C099`). */
    val isCaldwell: Boolean get() = CALDWELL.matches(designation)

    /** OpenNGC's designation in the usual written form: `NGC0869` → `NGC 869`, `B033` → `B 33`. */
    val displayDesignation: String get() {
        if (isCaldwell) return "C ${designation.drop(1).trimStart('0')}"
        val m = SPLIT.matchEntire(designation) ?: return designation
        val (prefix, number, rest) = m.destructured
        return "$prefix ${number.trimStart('0').ifEmpty { "0" }}$rest".trim()
    }

    private companion object {
        val CALDWELL = Regex("""C\d+""")
        val SPLIT = Regex("""([A-Za-z]+)(\d+)(.*)""")
    }
}

/**
 * OpenNGC (github.com/mattiaverga/OpenNGC, CC BY-SA 4.0): every NGC and IC object, plus its
 * addendum (Messier objects outside NGC/IC, some Barnard, Melotte, Caldwell and other well-known
 * objects). Read once into memory and looked up by any designation (see [Designations.key]).
 *
 * Lookup precedence: the entry's own designation (`NGC 7380`, `B 33`, `C 9`), its Messier number
 * (`M 31`), its common names, then its other identifiers (`PGC 2557`, `Sh2-155`). Duplicate
 * entries (`Dup`) lead to the entry they duplicate; nonexistent ones (`NonEx`) are left out.
 */
class OpenNgcData(csvFiles: List<String>) {

    val objects: List<OpenNgcObject>
    private val byKey: Map<String, OpenNgcObject>

    init {
        val rows = mutableListOf<OpenNgcObject>()
        val duplicates = mutableListOf<Pair<String, String>>()  // duplicate's key → original's key
        for (text in csvFiles) {
            val lines = text.lineSequence().filter { it.isNotBlank() }.iterator()
            val header = lines.next().split(';').map { it.trim() }
            val col = header.withIndex().associate { (i, h) -> h to i }
            fun List<String>.at(name: String) = getOrNull(col.getValue(name))?.trim().orEmpty()
            for (line in lines) {
                val f = line.split(';')
                val designation = f.at("Name")
                when (val type = f.at("Type")) {
                    "NonEx" -> continue
                    "Dup" -> {
                        val original = f.at("NGC").takeIf { it.isNotEmpty() }?.let { "NGC$it" }
                            ?: f.at("IC").takeIf { it.isNotEmpty() }?.let { "IC$it" }
                            ?: f.at("M").takeIf { it.isNotEmpty() }?.let { "M$it" }
                        if (original != null) duplicates += Designations.key(designation) to Designations.key(original)
                    }
                    else -> {
                        val ra = sexagesimal(f.at("RA"))?.times(15.0) ?: continue
                        val dec = sexagesimal(f.at("Dec")) ?: continue
                        rows += OpenNgcObject(
                            designation = designation,
                            type = type,
                            raDegrees = ra,
                            decDegrees = dec,
                            constellation = f.at("Const"),
                            majorAxisArcmin = f.at("MajAx").toDoubleOrNull(),
                            minorAxisArcmin = f.at("MinAx").toDoubleOrNull(),
                            hubble = f.at("Hubble"),
                            messier = f.at("M").trimStart('0'),
                            crossRefs = listOfNotNull(
                                f.at("NGC").takeIf { it.isNotEmpty() }?.let { "NGC $it" },
                                f.at("IC").takeIf { it.isNotEmpty() }?.let { "IC $it" },
                            ).flatMap(::splitRefs),
                            identifiers = f.at("Identifiers").split(',').map(::tidyIdentifier).filter { it.isNotEmpty() },
                            commonNames = f.at("Common names").split(',').map { it.trim() }.filter { it.isNotEmpty() },
                        )
                    }
                }
            }
        }
        objects = rows
        byKey = buildMap {
            rows.forEach { putIfAbsent(Designations.key(it.designation), it) }
            duplicates.forEach { (dup, original) -> get(original)?.let { putIfAbsent(dup, it) } }
            rows.filter { it.messier.isNotEmpty() }.forEach { putIfAbsent(Designations.key("M${it.messier}"), it) }
            rows.forEach { row -> row.commonNames.forEach { putIfAbsent(Designations.key(it), row) } }
            rows.forEach { row -> row.identifiers.forEach { putIfAbsent(Designations.key(it), row) } }
        }
    }

    /** The entry known by [name] (any designation, common name or identifier), or null. */
    fun find(name: String): OpenNgcObject? = byKey[Designations.key(name)]

    companion object {
        /** OpenNGC's NGC/IC cross-reference columns can hold several, comma-separated (`NGC 0869,0884`). */
        private fun splitRefs(ref: String): List<String> {
            val prefix = ref.substringBefore(' ')
            return ref.substringAfter(' ').split(',').map { "$prefix ${it.trim().trimStart('0')}" }
        }

        /** `HH:MM:SS.s` or `±DD:MM:SS.s` → decimal hours or degrees. */
        internal fun sexagesimal(text: String): Double? {
            val parts = text.trim().ifEmpty { return null }.split(':')
            if (parts.size != 3) return null
            val sign = if (parts[0].startsWith("-")) -1 else 1
            val (a, b, c) = parts.map { it.trimStart('+', '-').toDoubleOrNull() ?: return null }
            return sign * (a + b / 60 + c / 3600)
        }

        /** The copy bundled in this module's resources (`openngc/`), version noted in its README. */
        fun bundled(): OpenNgcData = OpenNgcData(
            listOf("NGC.csv.gz", "addendum.csv.gz").map { file ->
                val stream = requireNotNull(OpenNgcData::class.java.getResourceAsStream("/openngc/$file")) { "missing /openngc/$file" }
                GZIPInputStream(stream).bufferedReader().use { it.readText() }
            },
        )
    }
}
