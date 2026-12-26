package com.jeffrwatts.astroplanner.backend.resolver

/**
 * Answers names from the bundled OpenNGC copy ([OpenNgcData]), in memory, so NGC, IC and Messier
 * lookups and the common names OpenNGC records (`Rosette Nebula`, `Cave Nebula`) never depend on
 * an outside service.
 *
 * Caldwell numbers are not answered here: OpenNGC has only four of them (its addendum's `C`
 * entries), and the full set comes from AstroPlanner's catalog, which is asked first.
 */
class OpenNgcResolver(private val data: OpenNgcData) : NameResolver {
    override val name = "openngc"

    /** For tests: the same data read from CSV text in OpenNGC's format. */
    constructor(csvFiles: List<String>) : this(OpenNgcData(csvFiles))

    override suspend fun resolve(name: ObjectName): ResolveOutcome {
        val row = data.find(name.text) ?: return ResolveOutcome.NotFound
        if (row.isCaldwell && Designations.key(name.text) == Designations.key(row.designation)) return ResolveOutcome.NotFound
        val mainId = mainIdOf(row)
        val (type, subType) = TypeMapping.fromOpenNgc(row.type, row.hubble)
        val names = buildList {
            addAll(row.commonNames)
            if (row.messier.isNotEmpty()) add("M ${row.messier}")
            addAll(row.crossRefs)
            addAll(row.identifiers)
        }.filter { it != mainId }.distinct()
        return ResolveOutcome.Found(ResolvedObject(mainId, names, row.raDegrees, row.decDegrees, type, subType, row.type, this.name, row.majorAxisArcmin))
    }

    /** `NGC0869` → `NGC 869`. A Caldwell entry shows its best other identifier instead. */
    private fun mainIdOf(row: OpenNgcObject): String {
        if (!row.isCaldwell) return row.displayDesignation
        return row.identifiers.firstOrNull { it.startsWith("SH 2-") } ?: row.identifiers.firstOrNull() ?: row.commonNames.firstOrNull() ?: row.designation
    }

    companion object {
        /** Kept for callers that only need the resolver. */
        fun bundled(): OpenNgcResolver = OpenNgcResolver(OpenNgcData.bundled())
    }
}
