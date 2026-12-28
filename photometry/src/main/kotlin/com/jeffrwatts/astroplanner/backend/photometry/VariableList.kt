package com.jeffrwatts.astroplanner.backend.photometry

import java.io.File
import kotlin.math.abs

/**
 * The timeable variables of the photometry index (ADR 0008, `specs/photometry-index-v1.md`): VSX
 * stars with an ephemeris, bright and deep enough to time with a small telescope.
 */
object VariableList {
    /** A fixed date, so the report doesn't change from one build to the next. */
    const val REPORT_DATE_JD = 2461406.5
    const val REPORT_DATE_TEXT = "2027-01-01"

    private val PULSATING = listOf("DSCT", "HADS", "SXPHE", "RR", "CEP", "DCEP", "CW", "BLAP", "ROAP")
    private val ECLIPSING = Regex("^E[ABW]?($|[/:+ ])")

    /** Pulsating stars are timed by their maxima, eclipsing binaries by their minima; others have no ephemeris here. */
    fun epochKindOf(type: String): EpochKind? = when {
        PULSATING.any { type.startsWith(it) } -> EpochKind.MAX
        ECLIPSING.containsMatchIn(type) -> EpochKind.MIN
        else -> null
    }

    /**
     * Half a unit in the last significant decimal of [periodText], VizieR's zero padding removed.
     * Parsed from text rather than computed with `pow`, whose last bit can differ between CPUs,
     * so the committed output rebuilds identically everywhere.
     */
    fun periodUncertaintyDays(periodText: String): Double {
        val decimals = periodText.substringAfter('.', "").trimEnd('0').length
        return "5E-${decimals + 1}".toDouble()
    }

    /** Brighter than this at maximum. */
    const val BRIGHTER_THAN = 13.0

    /** At least this much between maximum and minimum, in the same band. */
    const val MIN_AMPLITUDE = 0.1

    /**
     * How many of each group the published list keeps, best timed first; null keeps every star that
     * passes. The list is small enough to publish whole, so it does.
     */
    val QUOTAS: Map<Group, Int>? = null

    /** The VizieR query, constrained on the server to rows worth filtering: confirmed, bright, with period and epoch. */
    fun query(mirror: String) =
        "$mirror/viz-bin/asu-tsv?-source=B/vsx/vsx&-out=${VsxRow.COLUMNS}&-out.max=unlimited" +
            "&V=0&max=%3C$BRIGHTER_THAN&Period=%3E0&Epoch=%3E0"

    enum class Group(val label: String) {
        DELTA_SCUTI("δ Scuti, HADS, SX Phe"),
        RR_LYRAE("RR Lyrae"),
        CEPHEID("Cepheids"),
        ECLIPSING("Eclipsing"),
    }

    /** The group a VSX type belongs to, or null for one this list leaves out (uncertain, combined, slow or irregular). */
    fun groupOf(type: String): Group? {
        if (':' in type || '|' in type) return null
        if (epochKindOf(type) == null) return null
        return when {
            listOf("DSCT", "HADS", "SXPHE").any { type.startsWith(it) } -> Group.DELTA_SCUTI
            type.startsWith("RR") -> Group.RR_LYRAE
            listOf("DCEP", "CEP", "CW").any { type.startsWith(it) } -> Group.CEPHEID
            epochKindOf(type) == EpochKind.MIN -> Group.ECLIPSING
            else -> null
        }
    }

    /** Maximum to minimum in one band, or the amplitude VSX gives; null when the two are in different bands. */
    fun amplitudeOf(row: VsxRow): Double? {
        val faint = row.magnitudeFaint ?: return null
        if (row.faintIsAmplitude) return faint
        val bright = row.magnitudeBright ?: return null
        return if (row.bandBright == row.bandFaint) faint - bright else null
    }

    fun passes(row: VsxRow): Boolean {
        val bright = row.magnitudeBright ?: return false
        return bright < BRIGHTER_THAN && row.periodDays != null && row.epochHjd != null &&
            groupOf(row.type) != null && (amplitudeOf(row) ?: 0.0) >= MIN_AMPLITUDE
    }

    /** How far a prediction may drift on the report date, in minutes: cycles since the epoch × the period's precision. */
    fun driftMinutes(row: VsxRow): Double {
        val period = row.periodDays!!
        val cycles = abs(REPORT_DATE_JD - row.epochHjd!!) / period
        return cycles * periodUncertaintyDays(row.periodText) * 1440
    }

    /** The stars kept: every passing star, or per [quotas] the best timed of each group, brightest first on a tie. */
    fun select(rows: List<VsxRow>, quotas: Map<Group, Int>? = QUOTAS): List<VsxRow> {
        val passing = rows.filter(::passes)
        val kept = if (quotas == null) {
            passing
        } else {
            passing.groupBy { groupOf(it.type)!! }.flatMap { (group, stars) ->
                stars.sortedWith(compareBy<VsxRow>({ driftMinutes(it) }, { it.magnitudeBright })).take(quotas[group] ?: 0)
            }
        }
        return kept.sortedBy { it.oid }
    }

    /** Every row of a VizieR TSV answer: `#` comments, a header, a units line and a dashes line, then the rows. */
    fun parseRows(text: String, source: String): List<VsxRow> {
        val lines = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }
        require(lines.size >= 3) { "$source: not a VizieR table" }
        return lines.drop(3).map { row -> VsxRow.parse(lines.take(3).joinToString("\n") + "\n" + row, source) }
    }

    /** VSX's release, from VizieR's table title (`Variable Star indeX, Version 2026-10-18`). */
    fun vsxVersionOf(text: String): String =
        Regex("""^#Title: Variable Star indeX, Version (\d{4}-\d{2}-\d{2})""", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)
            ?: error("VizieR's answer names no VSX version")

    /**
     * The cache file for an answer: VizieR's comment lines and table header, a count of passing stars
     * per group (so the report can say what the quotas left out), then only the rows kept.
     */
    fun cacheText(answer: String, kept: List<VsxRow>, passingByGroup: Map<Group, Int>): String {
        val lines = answer.lines()
        val comments = lines.filter { it.startsWith("#") }
        val table = lines.filter { it.isNotBlank() && !it.startsWith("#") }
        val keptOids = kept.map { it.oid }.toSet()
        val rows = table.drop(3).filter { row -> row.substringBefore('\t').trim().toLongOrNull() in keptOids }
        val counts = Group.entries.joinToString(", ") { "${it.name}=${passingByGroup[it] ?: 0}" }
        return (comments + "#AstroPlanner passing: $counts" + table.take(3) + rows).joinToString("\n") + "\n"
    }

    fun passingCountsOf(cacheText: String): Map<Group, Int> =
        Regex("""^#AstroPlanner passing: (.*)$""", RegexOption.MULTILINE).find(cacheText)?.groupValues?.get(1)
            ?.split(", ")?.associate { it.substringBefore('=').let(Group::valueOf) to it.substringAfter('=').toInt() }
            ?: error("The cache names no passing counts; run `fetch-variables`")

    fun build(cache: File, credits: List<Credit>): Pair<VariableFile, String> {
        require(cache.exists()) { "Missing ${cache.path}; run the job with `fetch-variables` first." }
        val text = cache.readText()
        val rows = parseRows(text, cache.path)
        val version = vsxVersionOf(text)
        val variables = rows.map { row ->
            val faint = row.magnitudeFaint?.let { if (row.faintIsAmplitude) row.magnitudeBright?.plus(it) else it }
            Variable(
                id = "vsx${row.oid}",
                vsxOid = row.oid,
                name = row.name,
                raHours = round(row.raDegrees / 15, 7),
                decDegrees = row.decDegrees,
                variableType = row.type,
                magnitudeBright = row.magnitudeBright!!,
                magnitudeFaint = faint?.let { round(it, 3) },
                magnitudeBand = row.bandBright.ifEmpty { null },
                periodDays = row.periodDays!!,
                periodUncertaintyDays = periodUncertaintyDays(row.periodText),
                epochHjd = row.epochHjd!!,
                epochKind = epochKindOf(row.type)!!,
            )
        }
        return VariableFile(vsxVersion = version, credits = credits, variables = variables) to report(rows, version, passingCountsOf(text))
    }

    private fun report(rows: List<VsxRow>, version: String, passing: Map<Group, Int>): String = buildString {
        appendLine("# Variable list report")
        appendLine()
        appendLine("Generated by `./gradlew :photometry:run --args=build` from `cache/vsx-list/variables.tsv` (VSX $version, VizieR `B/vsx/vsx`).")
        appendLine(
            "Kept: confirmed, period and epoch, brighter than $BRIGHTER_THAN at maximum, amplitude at least $MIN_AMPLITUDE mag, " +
                "a type below (uncertain and combined types left out).",
        )
        appendLine("Timing ± is cycles since the epoch × the period's precision, on ${REPORT_DATE_TEXT}.")
        appendLine()
        appendLine("| Group | Passing | Kept |")
        appendLine("|---|---|---|")
        val keptByGroup = rows.groupingBy { groupOf(it.type)!! }.eachCount()
        Group.entries.forEach { appendLine("| ${it.label} | ${passing[it] ?: 0} | ${keptByGroup[it] ?: 0} |") }
        appendLine("| **All** | ${passing.values.sum()} | ${rows.size} |")
        appendLine()
        appendLine("## Timing")
        appendLine()
        val drifts = rows.map(::driftMinutes).sorted()
        fun share(limit: Double) = "%.0f%%".format(100.0 * drifts.count { it <= limit } / drifts.size)
        appendLine("| Timing ± on ${REPORT_DATE_TEXT} | Share of stars |")
        appendLine("|---|---|")
        listOf(1.0, 5.0, 15.0, 60.0).forEach { appendLine("| ≤ ${it.toInt()} min | ${share(it)} |") }
        appendLine()
        appendLine("## Most common types")
        appendLine()
        appendLine("| Type | Stars |")
        appendLine("|---|---|")
        rows.groupingBy { it.type }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).take(20)
            .forEach { appendLine("| ${it.key} | ${it.value} |") }
        appendLine()
        appendLine("## Brightest of each group")
        appendLine()
        appendLine("| Group | VSX OID | Name | Type | Max | Period (d) | Timing ± (min) |")
        appendLine("|---|---|---|---|---|---|---|")
        rows.groupBy { groupOf(it.type)!! }.toSortedMap().forEach { (group, stars) ->
            stars.sortedWith(compareBy({ it.magnitudeBright }, { it.oid })).take(5).forEach { r ->
                appendLine("| ${group.label} | ${r.oid} | ${r.name} | ${r.type} | ${r.magnitudeBright} | ${r.periodDays} | ${"%.1f".format(driftMinutes(r))} |")
            }
        }
    }

    /** Rounded through text, so the result doesn't depend on the CPU. */
    private fun round(x: Double, decimals: Int): Double = java.math.BigDecimal(x).setScale(decimals, java.math.RoundingMode.HALF_UP).toDouble()
}

/** The variable list as built, before it joins the index. */
data class VariableFile(
    /** The VSX release the list was built from, as VizieR names it. */
    val vsxVersion: String,
    val credits: List<Credit>,
    val variables: List<Variable>,
)

/**
 * A star the photometry worker can prepare: one of the variable list, read back from the index
 * ([IndexEntry.toVariable]), or a campaign target ([CampaignTarget.toVariable]), which may have no
 * range, period or ephemeris.
 */
data class Variable(
    /** `vsx<oid>`: stable, and never a catalog id. */
    val id: String,
    val vsxOid: Long,
    val name: String,
    val raHours: Double,
    val decDegrees: Double,
    val variableType: String?,
    val magnitudeBright: Double?,
    val magnitudeFaint: Double? = null,
    val magnitudeBand: String? = null,
    val periodDays: Double?,
    val periodUncertaintyDays: Double?,
    val epochHjd: Double?,
    val epochKind: EpochKind?,
)
