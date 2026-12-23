package com.jeffrwatts.astroplanner.backend.resolver

import java.util.zip.GZIPInputStream

/**
 * OpenNGC (github.com/mattiaverga/OpenNGC, CC BY-SA 4.0), bundled with the service: every NGC
 * and IC object, plus its addendum (Messier objects outside NGC/IC, some Barnard, Melotte and
 * other well-known objects). Answers in memory, so NGC, IC and Messier lookups and the common
 * names OpenNGC records (`Rosette Nebula`, `Cave Nebula`) never depend on an outside service.
 *
 * Matches, in this order of precedence: the object's own designation (`NGC 7380`, `B 33`), its
 * Messier number (`M 31`), its common names, then its other identifiers (`PGC 2557`, `Sh2-155`).
 * Duplicate entries (`Dup`) lead to the object they duplicate; nonexistent ones (`NonEx`) are
 * left out. Caldwell numbers (the addendum's `C` designations) are not matched yet: they get a
 * proper name table with the full catalog.
 */
class OpenNgcResolver(csvFiles: List<String>) : NameResolver {
    override val name = "openngc"

    private class Row(
        val designation: String,
        val type: String,
        val ra: Double,
        val dec: Double,
        val hubble: String,
        val messier: String,
        val crossRefs: List<String>,
        val identifiers: List<String>,
        val commonNames: List<String>,
    )

    private val byKey: Map<String, Row>

    init {
        val rows = mutableListOf<Row>()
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
                        if (original != null) duplicates += designationKey(designation) to designationKey(original)
                    }
                    else -> {
                        val ra = sexagesimal(f.at("RA"))?.times(15.0) ?: continue
                        val dec = sexagesimal(f.at("Dec")) ?: continue
                        rows += Row(
                            designation = designation,
                            type = type,
                            ra = ra,
                            dec = dec,
                            hubble = f.at("Hubble"),
                            messier = f.at("M"),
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
        byKey = buildMap {
            rows.filterNot { it.designation.isCaldwell() }.forEach { putIfAbsent(designationKey(it.designation), it) }
            duplicates.forEach { (dup, original) -> get(original)?.let { putIfAbsent(dup, it) } }
            rows.filter { it.messier.isNotEmpty() }.forEach { putIfAbsent(designationKey("M${it.messier}"), it) }
            rows.forEach { row -> row.commonNames.forEach { putIfAbsent(designationKey(it), row) } }
            rows.forEach { row -> row.identifiers.forEach { putIfAbsent(designationKey(it), row) } }
        }
    }

    override suspend fun resolve(name: ObjectName): ResolveOutcome {
        val row = byKey[designationKey(name.text)] ?: return ResolveOutcome.NotFound
        val mainId = displayDesignation(row)
        val (type, subType) = TypeMapping.fromOpenNgc(row.type, row.hubble)
        val names = buildList {
            addAll(row.commonNames)
            if (row.messier.isNotEmpty()) add("M ${row.messier.trimStart('0')}")
            addAll(row.crossRefs)
            addAll(row.identifiers)
        }.filter { it != mainId }.distinct()
        return ResolveOutcome.Found(ResolvedObject(mainId, names, row.ra, row.dec, type, subType, row.type, this.name))
    }

    /** `NGC0869` → `NGC 869`, `B033` → `B 33`. A Caldwell entry shows its best other identifier. */
    private fun displayDesignation(row: Row): String {
        if (row.designation.isCaldwell()) {
            return row.identifiers.firstOrNull { it.startsWith("SH 2-") } ?: row.identifiers.firstOrNull() ?: row.commonNames.firstOrNull() ?: row.designation
        }
        val m = DESIGNATION.matchEntire(row.designation) ?: return row.designation
        val (prefix, number, rest) = m.destructured
        return "$prefix ${number.trimStart('0').ifEmpty { "0" }}$rest".trim()
    }

    companion object {
        private val DESIGNATION = Regex("""([A-Za-z]+)(\d+)(.*)""")
        private val LEADING_ZEROS = Regex("""^([a-z]+)0+(?=\d)""")

        private val MESSIER = Regex("""^messier(?=\d)""")

        /**
         * Lower case, no spaces, no leading zeros after a letter prefix, `messier` as `m`:
         * `NGC0869`, `ngc 869` → `ngc869`; `Messier 90` → `m90`.
         */
        internal fun designationKey(text: String) =
            text.lowercase().replace(" ", "").replace(MESSIER, "m").replace(LEADING_ZEROS, "$1")

        private fun String.isCaldwell() = matches(Regex("""C\d+"""))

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
        fun bundled(): OpenNgcResolver = OpenNgcResolver(
            listOf("NGC.csv.gz", "addendum.csv.gz").map { file ->
                val stream = requireNotNull(OpenNgcResolver::class.java.getResourceAsStream("/openngc/$file")) { "missing /openngc/$file" }
                GZIPInputStream(stream).bufferedReader().use { it.readText() }
            },
        )
    }
}
