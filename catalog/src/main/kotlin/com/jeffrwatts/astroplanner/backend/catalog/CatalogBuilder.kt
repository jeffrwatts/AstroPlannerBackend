package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.Designations
import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import com.jeffrwatts.astroplanner.backend.resolver.OpenNgcData
import com.jeffrwatts.astroplanner.backend.resolver.OpenNgcObject
import com.jeffrwatts.astroplanner.backend.resolver.TypeMapping
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * Builds the catalog from the Picks and the lists, in that order:
 * 1. **Picks** (AstroPlannerData's `dso.json`) keep their id, name, position and type as curated.
 * 2. **Messier**, **Caldwell**, then the **selections** add objects, or add their designations
 *    and catalogs to an object already there under any of its designations.
 *
 * An object's data comes from OpenNGC when OpenNGC knows it, otherwise from the catalogue that
 * named it ([VizierTables]). Nothing is guessed: what can't be resolved is left out and listed
 * in the report.
 */
class CatalogBuilder(private val openNgc: OpenNgcData, private val vizier: VizierTables) {

    private class Draft(
        val id: String,
        var name: String,
        /** True when [name] was chosen (a Pick's or a list's name), false when it is a fallback designation. */
        var nameChosen: Boolean,
        val designations: LinkedHashSet<String>,
        val aliases: LinkedHashSet<String>,
        val catalogs: MutableSet<String>,
        var featured: Boolean,
        val raDegrees: Double,
        val decDegrees: Double,
        val type: ObjectType,
        val subType: String,
        var size: Size?,
        /** A Pick framing several objects (`m106ngc4217`): no single size applies. */
        val combined: Boolean,
    )

    /** What a source says about one designation. */
    private data class Found(
        val designations: List<String>,
        val aliases: List<String>,
        val raDegrees: Double,
        val decDegrees: Double,
        val type: ObjectType,
        val subType: String,
        val size: Size?,
    )

    private val drafts = mutableListOf<Draft>()
    private val index = HashMap<String, Draft>()
    private val unresolved = mutableListOf<String>()
    private val conflicts = mutableListOf<String>()

    /** Pick ids replaced by their member objects ([addPicks]), for the report and checks. */
    val splitPicks = mutableListOf<String>()

    /**
     * Adds the Picks. A Pick in [splits] frames several objects; the catalog holds objects only,
     * so its members are added instead, each one a Pick.
     */
    fun addPicks(picks: List<Pick>, splits: Map<String, List<ListEntry>> = emptyMap()) {
        val unknown = splits.keys - picks.map { it.objectId }.toSet()
        unknown.forEach { unresolved += "picks-split.csv: no Pick with id $it" }
        // Single-object Picks first, so a member that is also a Pick of its own (NGC 3628) keeps that Pick's id and name.
        val (framing, oneObject) = picks.partition { it.objectId in splits }
        for (pick in oneObject) {
            val own = (Designations.inId(pick.objectId) + Designations.inText(pick.displayName)).distinctBy(Designations::key)
            val members = own.mapNotNull(::resolve)
            // One object under several names (`Cave Nebula (Caldwell9)` is Sh2-155 and C 9) still has a size.
            val single = own.isNotEmpty() && own.size == members.size && members.distinctBy { it.raDegrees to it.decDegrees }.size == 1
            val draft = Draft(
                id = pick.objectId,
                name = pick.displayName,
                nameChosen = true,
                designations = linkedSetOf(),
                aliases = linkedSetOf(),
                catalogs = sortedSetOf(),
                featured = true,
                raDegrees = pick.ra * 15.0,
                decDegrees = pick.dec,
                type = Inputs.objectType(pick.type),
                subType = pick.subType,
                size = if (single) members.firstOrNull()?.size else null,
                combined = !single,
            )
            drafts += draft
            attach(draft, own + members.flatMap { it.designations }, if (single) members.flatMap { it.aliases } else emptyList(), catalog = null)
        }
        for (pick in framing) {
            splitPicks += pick.objectId
            addEntries(splits.getValue(pick.objectId), featured = true)
        }
    }

    fun addList(entries: List<ListEntry>) = addEntries(entries, featured = false)

    private fun addEntries(entries: List<ListEntry>, featured: Boolean) {
        for (entry in entries) {
            val found = entry.designations.firstNotNullOfOrNull(::resolve)
            if (found == null) {
                unresolved += "${entry.catalog}: ${entry.designations.joinToString(", ")}"
                continue
            }
            val designations = (entry.designations.mapNotNull(Designations::canonical) + found.designations).withAbellClusterNames()
            val existing = designations.mapNotNull { index[Designations.key(it)] }.distinct()
            if (existing.size > 1) {
                conflicts += "${entry.designations.first()} matches ${existing.joinToString(" and ") { it.id }}; added to ${existing.first().id}"
            }
            val target = existing.firstOrNull() ?: newDraft(entry, found, designations).also { drafts += it }
            if (featured) target.featured = true
            if (!target.nameChosen && entry.name != null) {
                target.name = entry.name
                target.nameChosen = true
            }
            if (target.size == null && !target.combined) target.size = found.size
            attach(target, designations, found.aliases + listOfNotNull(entry.name), entry.catalog)
        }
    }

    private fun newDraft(entry: ListEntry, found: Found, designations: List<String>): Draft {
        val fallback = if (entry.catalog == "messier") entry.designations.first()
        else designations.firstOrNull { CatalogCode.of(Designations.key(it)) != "caldwell" } ?: designations.first()
        val name = entry.name ?: found.aliases.firstOrNull() ?: fallback
        return Draft(
            id = idFor(designations),
            name = name,
            nameChosen = entry.name != null || found.aliases.isNotEmpty(),
            designations = linkedSetOf(),
            aliases = linkedSetOf(),
            catalogs = sortedSetOf(),
            featured = false,
            raDegrees = found.raDegrees,
            decDegrees = found.decDegrees,
            type = found.type,
            subType = found.subType,
            size = found.size,
            combined = false,
        )
    }

    /** Adds designations, aliases and catalogs to [draft], and makes each designation find it. */
    private fun attach(draft: Draft, designations: List<String>, aliases: List<String>, catalog: String?) {
        for (d in designations.withAbellClusterNames()) {
            val key = Designations.key(d)
            val owner = index.getOrPut(key) { draft }
            if (owner !== draft) {
                conflicts += "$d is on both ${owner.id} and ${draft.id}; kept on ${owner.id}"
                continue
            }
            draft.designations += d
            CatalogCode.of(key)?.let { draft.catalogs += it }
        }
        if (catalog != null && catalog != "other" && catalog != "picks") draft.catalogs += catalog
        aliases.filter { it != draft.name }.forEach { draft.aliases += it }
    }

    /** People write `Abell 1656` for the Coma cluster; that name is added unless an Abell planetary has the number. */
    private fun List<String>.withAbellClusterNames(): List<String> = flatMap { d ->
        val n = ACO.matchEntire(d)?.groupValues?.get(1)?.toInt()
        if (n != null && n > LAST_ABELL_PN) listOf(d, "Abell $n") else listOf(d)
    }

    private fun resolve(designation: String): Found? {
        openNgc.find(designation)?.let { return fromOpenNgc(it) }
        val row = vizier.find(designation) ?: return null
        // An Arp galaxy that OpenNGC knows under its NGC number takes OpenNGC's data.
        row.sameAs?.let(openNgc::find)?.let { o -> return fromOpenNgc(o).let { it.copy(designations = listOf(row.designation) + it.designations) } }
        return Found(
            designations = listOfNotNull(row.designation, row.sameAs?.let(Designations::canonical)),
            aliases = emptyList(),
            raDegrees = row.raDegrees,
            decDegrees = row.decDegrees,
            type = row.type,
            subType = row.subType,
            size = row.size,
        )
    }

    private fun fromOpenNgc(o: OpenNgcObject): Found {
        val (type, subType) = TypeMapping.fromOpenNgc(o.type, o.hubble)
        return Found(
            designations = (
                listOfNotNull(Designations.canonical(o.displayDesignation)) +
                    listOfNotNull(o.messier.takeIf { it.isNotEmpty() }?.let { "M $it" }) +
                    o.crossRefs + o.identifiers.mapNotNull(Designations::canonical)
                ).distinctBy(Designations::key),
            aliases = o.commonNames,
            raDegrees = o.raDegrees,
            decDegrees = o.decDegrees,
            type = type,
            subType = subType,
            size = o.majorAxisArcmin?.let { Size(it, o.minorAxisArcmin) },
        )
    }

    private fun idFor(designations: List<String>): String {
        val keys = designations.map(Designations::key)
        val best = ID_PREFERENCE.firstNotNullOfOrNull { prefix -> keys.firstOrNull { it.startsWith(prefix) && it.drop(prefix.length).firstOrNull()?.isDigit() == true } }
            ?: keys.first()
        val taken = drafts.map { it.id }.toSet()
        return generateSequence(best) { "$it-2" }.first { it !in taken }
    }

    fun build(credits: List<Credit>): Pair<CatalogFile, String> {
        val objects = drafts.map { d ->
            CatalogObject(
                id = d.id,
                name = d.name,
                designations = d.designations.sortedBy { designationRank(it) },
                aliases = d.aliases.toList(),
                catalogs = d.catalogs.toList(),
                featured = d.featured,
                raHours = round7(d.raDegrees / 15.0),
                decDegrees = round7(d.decDegrees),
                type = d.type,
                subType = d.subType,
                sizeArcmin = d.size,
            )
        }.sortedBy { it.id }
        return CatalogFile(credits = credits, objects = objects) to report(objects)
    }

    private fun report(objects: List<CatalogObject>): String = buildString {
        appendLine("# Catalog build report")
        appendLine()
        appendLine("Generated by `./gradlew :catalog:run --args=build`. Review it with every change to the inputs.")
        appendLine()
        appendLine("## Counts")
        appendLine()
        appendLine("- Objects: ${objects.size}")
        appendLine("- AstroPlanner Picks: ${objects.count { it.featured }} (${splitPicks.size} Picks framing several objects are listed as their members: ${splitPicks.joinToString(", ")})")
        for ((code, label) in CATALOG_LABELS) appendLine("- $label: ${objects.count { code in it.catalogs }}")
        appendLine("- With a size: ${objects.count { it.sizeArcmin != null }}")
        appendLine()
        val messier = (1..110).filter { n -> objects.none { o -> o.designations.any { Designations.key(it) == "m$n" } } }
        val caldwell = (1..109).filter { n -> objects.none { o -> o.designations.any { Designations.key(it) == "c$n" } } }
        appendLine("## Completeness")
        appendLine()
        appendLine("- Messier missing: ${messier.ifEmpty { listOf("none") }.joinToString(", ")}")
        appendLine("- Caldwell missing: ${caldwell.ifEmpty { listOf("none") }.joinToString(", ")}")
        appendLine()
        section("Caldwell numbers that differ from OpenNGC's", caldwellMismatches(objects))
        section("Not resolved (left out)", unresolved)
        section("Designation conflicts", conflicts)
        section("Objects closer than 3′ to another (possible duplicates)", closePairs(objects))
        section("Without a size", objects.filter { it.sizeArcmin == null }.map { "${it.id} (${it.name})" })
    }

    /** OpenNGC records some Caldwell numbers among its identifiers (`IC 342` → `C 005`); each must agree with `caldwell.csv`. */
    private fun caldwellMismatches(objects: List<CatalogObject>): List<String> {
        val byKey = objects.flatMap { o -> o.designations.map { Designations.key(it) to o } }.toMap()
        return openNgc.objects.flatMap { row ->
            row.identifiers.filter { CALDWELL.matches(it) }.mapNotNull { c ->
                val ours = byKey[Designations.key(c)]
                val theirs = Designations.key(row.displayDesignation)
                if (ours != null && ours.designations.any { Designations.key(it) == theirs }) null
                else "${Designations.display(c)}: OpenNGC says ${row.displayDesignation}, the table says ${ours?.designations?.firstOrNull { !CALDWELL.matches(it) } ?: "nothing"}"
            }
        }
    }

    private fun StringBuilder.section(title: String, lines: List<String>) {
        appendLine("## $title (${lines.size})")
        appendLine()
        if (lines.isEmpty()) appendLine("None.") else lines.forEach { appendLine("- $it") }
        appendLine()
    }

    private fun closePairs(objects: List<CatalogObject>): List<String> = buildList {
        for (i in objects.indices) for (j in i + 1 until objects.size) {
            val a = objects[i]
            val b = objects[j]
            val arcmin = separationDegrees(a.raHours * 15, a.decDegrees, b.raHours * 15, b.decDegrees) * 60
            if (arcmin < 3.0) add("${a.id} and ${b.id}: ${"%.1f".format(arcmin)}′")
        }
    }

    private companion object {
        val ACO = Regex("""ACO (\d+)""")
        val CALDWELL = Regex("""C \d+""")
        /** Abell's planetary nebulae run to Abell 86; cluster numbers above that are unambiguous. */
        const val LAST_ABELL_PN = 86
        val ID_PREFERENCE = listOf("m", "ngc", "ic", "sh2-", "abell", "aco", "b", "ldn", "vdb", "arp", "mel", "cr", "c")
        val CATALOG_LABELS = listOf(
            "messier" to "Messier", "caldwell" to "Caldwell", "sharpless" to "Sharpless", "abell" to "Abell",
            "barnard" to "Barnard", "ldn" to "LDN", "vdb" to "vdB", "arp" to "Arp",
        )
        private val RANK_PREFIX = listOf("m", "c", "ngc", "ic", "sh2-", "abell", "aco", "b", "ldn", "vdb", "arp", "mel", "cr", "lbn", "ugc", "pgc")

        fun designationRank(d: String): Int {
            val key = Designations.key(d)
            val i = RANK_PREFIX.indexOfFirst { key.startsWith(it) && key.drop(it.length).firstOrNull()?.isDigit() == true }
            return if (i < 0) RANK_PREFIX.size else i
        }

        fun round7(x: Double) = Math.round(x * 1e7) / 1e7

        fun separationDegrees(ra1: Double, dec1: Double, ra2: Double, dec2: Double): Double {
            fun r(x: Double) = Math.toRadians(x)
            val c = sin(r(dec1)) * sin(r(dec2)) + cos(r(dec1)) * cos(r(dec2)) * cos(r(ra1 - ra2))
            return Math.toDegrees(acos(c.coerceIn(-1.0, 1.0)))
        }
    }
}
