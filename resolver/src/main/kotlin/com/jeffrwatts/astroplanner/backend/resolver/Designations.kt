package com.jeffrwatts.astroplanner.backend.resolver

/**
 * Catalog designations as people type them, reduced to one comparable form. Used wherever a
 * typed name is matched against our own data (the catalog build, the bundled OpenNGC copy, the
 * lookup service's catalog), so `Messier 42`, `M42` and `m 42` all meet, as do `Caldwell 9` and
 * `C9`, `Sharpless 155`, `Sh2-155` and `SH 2-155`, and `NGC0869` and `NGC 869`.
 *
 * The rules are deliberately few and written out: the app's search follows the same table
 * (AstroPlannerBackend `specs/catalog-v2.md`).
 */
object Designations {

    /** Spelled-out catalog names and their usual short prefix, longest first. */
    private val LONG_NAMES = listOf(
        "sharpless2-" to "sh2-",
        "sharpless" to "sh2-",
        "vandenbergh" to "vdb",
        "caldwell" to "c",
        "collinder" to "cr",
        "melotte" to "mel",
        "messier" to "m",
        "barnard" to "b",
        "lynds" to "ldn",
    )

    private val SHARPLESS = Regex("""^sh-?2-?(?=\d)""")
    private val LEADING_ZEROS = Regex("""^(sh2-|[a-z]+)0+(?=\d)""")

    /**
     * Lower case, no spaces, spelled-out catalog names shortened, Sharpless written `sh2-`, and
     * no leading zeros after the prefix: `Messier 042` → `m42`, `SH 2-155` → `sh2-155`.
     */
    fun key(text: String): String {
        var k = text.lowercase().replace(Regex("""\s+"""), "")
        for ((long, short) in LONG_NAMES) {
            if (k.startsWith(long) && k.length > long.length && k[long.length].isDigit()) {
                k = short + k.substring(long.length)
                break
            }
        }
        k = k.replace(SHARPLESS, "sh2-")
        return k.replace(LEADING_ZEROS, "$1")
    }

    /**
     * The usual written form of a designation: `ngc869` or `NGC0869` → `NGC 869`, `sh2-155` →
     * `Sh2-155`, `vdb141` → `vdB 141`. Text that isn't a known designation comes back unchanged.
     */
    fun display(text: String): String {
        val k = key(text)
        val match = DISPLAY_PATTERN.matchEntire(k) ?: return text
        val (prefix, number) = match.destructured
        val shown = DISPLAY_PREFIX[prefix] ?: return text
        return if (shown.endsWith("-")) "$shown$number" else "$shown $number"
    }

    /** [display]'s form if [text] is a designation in one of the catalogs above (not a common name), else null. */
    fun canonical(text: String): String? = if (DISPLAY_PATTERN.matches(key(text))) display(text) else null

    private val DISPLAY_PREFIX = mapOf(
        "m" to "M", "c" to "C", "ngc" to "NGC", "ic" to "IC", "sh2-" to "Sh2-", "b" to "B",
        "ldn" to "LDN", "lbn" to "LBN", "vdb" to "vdB", "abell" to "Abell", "aco" to "ACO",
        "arp" to "Arp", "mel" to "Mel", "cr" to "Cr", "pgc" to "PGC", "ugc" to "UGC", "wr" to "WR",
    )
    private val DISPLAY_PATTERN = Regex("""(m|c|ngc|ic|sh2-|b|ldn|lbn|vdb|abell|aco|arp|mel|cr|pgc|ugc|wr)(\d+)""")

    /** Designations written inside a name, as a person would write them: `Ghosts of Cass (IC59, IC63)`. */
    private val IN_TEXT = Regex(
        """(?<![A-Za-z])(M|NGC|IC|Sh ?2-|Sh2 ?-|B|Barnard|LDN|LBN|vdB|Abell|Arp|Mel|Cr|C|Caldwell|WR) ?(\d+)(?![\d])""",
    )

    /** Designations run together in an AstroPlanner object id: `m106ngc4217`, `ic59ic63`, `barn3ic348`. */
    private val IN_ID = Regex("""(ngc|ic|sh2-|vdb|ldn|lbn|barnard|barn|abell|arp|mel|wr|m|b)(\d+)""")

    /** Every designation found in [name] (a display name), in the usual written form. */
    fun inText(name: String): List<String> =
        IN_TEXT.findAll(name).map { display(it.groupValues[1] + it.groupValues[2]) }.distinct().toList()

    /** Every designation run together in an object id such as `m106ngc4217`. */
    fun inId(objectId: String): List<String> =
        IN_ID.findAll(objectId.lowercase()).map { m ->
            val prefix = when (val p = m.groupValues[1]) {
                "barn", "barnard" -> "b"
                else -> p
            }
            display(prefix + m.groupValues[2])
        }.distinct().toList()
}
