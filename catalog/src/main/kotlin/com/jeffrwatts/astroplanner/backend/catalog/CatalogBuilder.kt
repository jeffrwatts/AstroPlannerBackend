package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.Framing
import com.jeffrwatts.astroplanner.backend.resolver.Designations
import com.jeffrwatts.astroplanner.backend.resolver.ObjectType
import com.jeffrwatts.astroplanner.backend.resolver.OpenNgcData
import com.jeffrwatts.astroplanner.backend.resolver.OpenNgcObject
import com.jeffrwatts.astroplanner.backend.resolver.TypeMapping
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * Builds the catalog from the lists (Messier, Caldwell, then the selections). Each list entry adds
 * an object, or adds its designations and catalogs to an object already there under any of them.
 *
 * An object's data comes from OpenNGC when OpenNGC knows it, otherwise from the catalogue that
 * named it ([VizierTables]). Nothing is guessed: what can't be resolved is left out and listed in
 * the report.
 *
 * Names are generated (the source's common name, else the best designation) unless `names.csv`
 * gives one: see [applyNames].
 */
class CatalogBuilder(private val openNgc: OpenNgcData, private val vizier: VizierTables) {

    private class Draft(
        val id: String,
        val designations: LinkedHashSet<String>,
        /** Common names from the sources, best first. */
        val commonNames: LinkedHashSet<String>,
        val catalogs: MutableSet<String>,
        val raDegrees: Double,
        val decDegrees: Double,
        var type: ObjectType,
        var subType: String,
        /** OpenNGC's own type code when OpenNGC is the source (`Cl+N`), for the report. */
        val openNgcType: String?,
        var size: Size?,
        /** The sub-type from `types.csv`, if any, in place of the source's. */
        var typedByFile: Boolean = false,
        /** The name from `names.csv`, if any. */
        var nameOverride: String? = null,
        var sizedByFile: Boolean = false,
        /** The frame from `frames.csv`, if any, in place of the one worked out from the size. */
        var frameOverride: Int? = null,
    )

    /** What a source says about one designation. */
    private data class Found(
        val designations: List<String>,
        val commonNames: List<String>,
        val raDegrees: Double,
        val decDegrees: Double,
        val type: ObjectType,
        val subType: String,
        val size: Size?,
        val openNgcType: String? = null,
    )

    private val drafts = mutableListOf<Draft>()
    private val index = HashMap<String, Draft>()
    private val unresolved = mutableListOf<String>()
    private val conflicts = mutableListOf<String>()
    private val unusedNames = mutableListOf<String>()
    private val unusedSizes = mutableListOf<String>()
    private val replacedSizes = mutableListOf<String>()
    private val unusedFrames = mutableListOf<String>()
    private val replacedFrames = mutableListOf<String>()
    private val unusedTypes = mutableListOf<String>()
    private val replacedTypes = mutableListOf<String>()
    private val groups = mutableListOf<CatalogObject>()
    private val groupLines = mutableListOf<String>()

    fun addList(entries: List<ListEntry>) {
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
            val target = existing.firstOrNull() ?: newDraft(found, designations).also { drafts += it }
            if (target.size == null) target.size = found.size
            target.commonNames += found.commonNames
            attach(target, designations, entry.catalog)
        }
    }

    /**
     * Gives the objects in [names] (`names.csv`) their curated name. A row names its object by any
     * of its designations; the generated name stays findable as an alias.
     */
    fun applyNames(names: List<NameOverride>) {
        for (row in names) {
            val draft = index[Designations.key(row.designation)]
            if (draft == null) {
                unusedNames += "${row.designation};${row.name}"
                continue
            }
            if (draft.nameOverride != null) conflicts += "names.csv names ${draft.id} twice; kept \"${draft.nameOverride}\""
            else draft.nameOverride = row.name
        }
    }

    /** Sizes from `sizes.csv`, for objects no source sizes (or sizes wrongly); a row wins over the source. */
    fun applySizes(sizes: List<SizeOverride>) {
        for (row in sizes) {
            val draft = index[Designations.key(row.designation)]
            if (draft == null) {
                unusedSizes += row.designation
                continue
            }
            draft.size?.let { replacedSizes += "${draft.id}: ${it.major}′ from the source, ${row.size.major}′ from sizes.csv" }
            draft.size = row.size
            draft.sizedByFile = true
        }
    }

    /**
     * Frames from `frames.csv`, for objects whose interesting field is much larger than the object's
     * own size, such as a small reflection nebula at the head of a large globule. The size stays as
     * the sources give it; only the thumbnail and hero frame changes.
     */
    fun applyFrames(frames: List<FrameOverride>) {
        for (row in frames) {
            val draft = index[Designations.key(row.designation)]
            if (draft == null) {
                unusedFrames += row.designation
                continue
            }
            if (draft.frameOverride != null) {
                conflicts += "frames.csv frames ${draft.id} twice; kept ${draft.frameOverride}′"
                continue
            }
            draft.frameOverride = row.frameArcmin
            replacedFrames += "${draft.id}: ${Framing.frameArcmin(draft.size?.major, draft.type, draft.subType)}′ from the size, ${row.frameArcmin}′ from frames.csv"
        }
    }

    /**
     * Sub-types from `types.csv`, where a source types an object by what is least interesting to
     * photograph: OpenNGC calls the Orion Nebula an open cluster (`Cl+N`, a cluster with nebula),
     * as the catalog notebook in AstroPlannerData also corrected. The type follows the sub-type.
     */
    fun applyTypes(types: List<TypeOverride>) {
        for (row in types) {
            val draft = index[Designations.key(row.designation)]
            if (draft == null) {
                unusedTypes += row.designation
                continue
            }
            if (draft.typedByFile) {
                conflicts += "types.csv types ${draft.id} twice; kept ${draft.subType}"
                continue
            }
            replacedTypes += "${draft.id}: ${draft.subType} from the source, ${row.subType} from types.csv"
            draft.subType = row.subType
            draft.type = TypeOverrides.SUB_TYPES.getValue(row.subType)
            draft.typedByFile = true
        }
    }

    /**
     * Targets from `groups.csv` that frame several objects in one shot (ADR 0005, amended). Each is
     * an object of its own with no designations, so every designation still belongs to one object;
     * its members' designations are among its aliases, so it is found by them too. Call after the
     * lists, names, sizes, frames and types: a group is checked against the finished objects.
     */
    fun addGroups(entries: List<GroupEntry>) {
        for (g in entries) {
            val missing = g.members.filter { index[Designations.key(it)] == null }
            val clash = drafts.any { it.id == g.id } || groups.any { it.id == g.id } || index.containsKey(Designations.key(g.id))
            if (missing.isNotEmpty() || clash) {
                unresolved += "groups.csv ${g.id}: " + if (clash) "the id is already an object's or a designation's" else "members not in the catalog: ${missing.joinToString()}"
                continue
            }
            groups += CatalogObject(
                id = g.id,
                name = g.name,
                designations = emptyList(),
                aliases = (g.aliases + g.members.mapNotNull(Designations::canonical)).filter { it != g.name }.distinct(),
                catalogs = emptyList(),
                raHours = round7(g.raHours),
                decDegrees = round7(g.decDegrees),
                type = TypeOverrides.SUB_TYPES.getValue(g.subType),
                subType = g.subType,
                frameArcmin = g.frameArcmin,
            )
            groupLines += "${g.id} (${g.name}): ${g.members.joinToString(", ")}; ${g.frameArcmin}′ frame"
        }
    }

    private fun newDraft(found: Found, designations: List<String>) = Draft(
        id = idFor(designations),
        designations = linkedSetOf(),
        commonNames = linkedSetOf(),
        catalogs = sortedSetOf(),
        raDegrees = found.raDegrees,
        decDegrees = found.decDegrees,
        type = found.type,
        subType = found.subType,
        openNgcType = found.openNgcType,
        size = found.size,
    )

    /** Adds designations and catalogs to [draft], and makes each designation find it. */
    private fun attach(draft: Draft, designations: List<String>, catalog: String) {
        for (d in designations) {
            val key = Designations.key(d)
            val owner = index.getOrPut(key) { draft }
            if (owner !== draft) {
                conflicts += "$d is on both ${owner.id} and ${draft.id}; kept on ${owner.id}"
                continue
            }
            draft.designations += d
            CatalogCode.of(key)?.let { draft.catalogs += it }
        }
        if (catalog != "other") draft.catalogs += catalog
    }

    /** People write `Abell 1656` for the Coma cluster; that name is added unless an Abell planetary has the number. */
    private fun List<String>.withAbellClusterNames(): List<String> = flatMap { d ->
        val n = ACO.matchEntire(d)?.groupValues?.get(1)?.toInt()
        if (n != null && n > LAST_ABELL_PN) listOf(d, "Abell $n") else listOf(d)
    }.distinctBy(Designations::key)

    private fun resolve(designation: String): Found? {
        openNgc.find(designation)?.let { return fromOpenNgc(it) }
        val row = vizier.find(designation) ?: return null
        // An Arp galaxy that OpenNGC knows under its NGC number takes OpenNGC's data.
        row.sameAs?.let(openNgc::find)?.let { o -> return fromOpenNgc(o).let { it.copy(designations = listOf(row.designation) + it.designations) } }
        return Found(
            designations = listOfNotNull(row.designation, row.sameAs?.let(Designations::canonical)),
            commonNames = emptyList(),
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
            commonNames = o.commonNames,
            raDegrees = o.raDegrees,
            decDegrees = o.decDegrees,
            type = type,
            subType = subType,
            size = o.majorAxisArcmin?.let { Size(it, o.minorAxisArcmin) },
            openNgcType = o.type,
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
            val designations = d.designations.sortedBy { designationRank(it) }
            // With no common name, the designation people use: M before NGC, and a Caldwell number last.
            val generated = d.commonNames.firstOrNull() ?: designations.minBy { idRank(it) }
            val name = d.nameOverride ?: generated
            CatalogObject(
                id = d.id,
                name = name,
                designations = designations,
                aliases = (d.commonNames + generated).filter { it != name && it !in designations }.distinct(),
                catalogs = d.catalogs.toList(),
                raHours = round7(d.raDegrees / 15.0),
                decDegrees = round7(d.decDegrees),
                type = d.type,
                subType = d.subType,
                sizeArcmin = d.size,
                frameArcmin = d.frameOverride ?: Framing.frameArcmin(d.size?.major, d.type, d.subType),
            )
        }.plus(groups).sortedBy { it.id }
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
        for ((code, label) in CATALOG_LABELS) appendLine("- $label: ${objects.count { code in it.catalogs }}")
        appendLine("- With a size: ${objects.count { it.sizeArcmin != null }}")
        appendLine("- Named by names.csv: ${drafts.count { it.nameOverride != null }}")
        appendLine("- Sized by sizes.csv: ${drafts.count { it.sizedByFile }}")
        appendLine("- Framed by frames.csv: ${drafts.count { it.frameOverride != null }}")
        appendLine("- Typed by types.csv: ${drafts.count { it.typedByFile }}")
        appendLine("- Groups from groups.csv: ${groups.size}")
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
        section("names.csv rows matching no object", unusedNames)
        section("sizes.csv rows matching no object", unusedSizes)
        section("sizes.csv replacing a source size", replacedSizes)
        section("frames.csv rows matching no object", unusedFrames)
        section("frames.csv replacing a frame worked out from the size", replacedFrames)
        section("types.csv rows matching no object", unusedTypes)
        section("types.csv replacing a source type", replacedTypes)
        section("OpenNGC clusters with nebula (`Cl+N`) kept as Open Cluster (add to types.csv if the nebula is the target)",
            drafts.filter { it.openNgcType == "Cl+N" && !it.typedByFile }.map { "${it.id} (${it.nameOverride ?: it.commonNames.firstOrNull() ?: it.id})" })
        section("Groups (groups.csv)", groupLines)
        section("Designation conflicts", conflicts)
        section("Objects closer than 3′ to another (possible duplicates)", closePairs(objects))
        section("Without a size (groups aside)", objects.filter { it.sizeArcmin == null && groups.none { g -> g.id == it.id } }.map { "${it.id} (${it.name})" })
        section("Named only by a designation (add a name to names.csv if it has a better one)",
            objects.filter { it.name in it.designations }.map { it.name })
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
        val ID_PREFERENCE = listOf("m", "ngc", "ic", "sh2-", "abell", "aco", "b", "ldn", "vdb", "lbn", "arp", "mel", "cr", "wr", "c")
        val CATALOG_LABELS = listOf(
            "messier" to "Messier", "caldwell" to "Caldwell", "sharpless" to "Sharpless", "abell" to "Abell",
            "barnard" to "Barnard", "ldn" to "LDN", "vdb" to "vdB", "arp" to "Arp",
        )
        private val RANK_PREFIX = listOf("m", "c", "ngc", "ic", "sh2-", "abell", "aco", "b", "ldn", "vdb", "lbn", "arp", "mel", "cr", "wr", "ugc", "pgc")

        fun designationRank(d: String): Int {
            val key = Designations.key(d)
            val i = RANK_PREFIX.indexOfFirst { key.startsWith(it) && key.drop(it.length).firstOrNull()?.isDigit() == true }
            return if (i < 0) RANK_PREFIX.size else i
        }

        fun idRank(d: String): Int {
            val key = Designations.key(d)
            val i = ID_PREFERENCE.indexOfFirst { key.startsWith(it) && key.drop(it.length).firstOrNull()?.isDigit() == true }
            return if (i < 0) ID_PREFERENCE.size else i
        }

        fun round7(x: Double) = Math.round(x * 1e7) / 1e7

        fun separationDegrees(ra1: Double, dec1: Double, ra2: Double, dec2: Double): Double {
            fun r(x: Double) = Math.toRadians(x)
            val c = sin(r(dec1)) * sin(r(dec2)) + cos(r(dec1)) * cos(r(dec2)) * cos(r(ra1 - ra2))
            return Math.toDegrees(acos(c.coerceIn(-1.0, 1.0)))
        }
    }
}
