package com.jeffrwatts.astroplanner.backend.resolver

/**
 * A name as typed by a user, checked and tidied before it goes anywhere: trimmed, runs of spaces
 * collapsed, at most [MAX_LENGTH] characters from a small set. Identifiers and common names need
 * no more (`NGC 7380`, `Sh2-142`, `[KPR2004b] 508`, `Barnard's Loop`, `2MASX J02212870+3922326`),
 * and anything else is refused before reaching an outside service.
 */
@JvmInline
value class ObjectName private constructor(val text: String) {
    /**
     * The form used to match our own data: lower case without spaces, so `M 31`, `m31` and `M31`
     * meet the catalog's `m31`.
     */
    val key: String get() = text.lowercase().replace(" ", "")

    override fun toString() = text

    companion object {
        const val MAX_LENGTH = 64
        private val ALLOWED = Regex("""[A-Za-z0-9 +\-.'()\[\]_/*:]+""")

        /** The tidied name, or null if it is empty, too long or has characters outside the set. */
        fun parse(raw: String): ObjectName? {
            val text = raw.trim().replace(Regex("""\s+"""), " ")
            return if (text.isNotEmpty() && text.length <= MAX_LENGTH && ALLOWED.matches(text)) ObjectName(text) else null
        }
    }
}

/** SIMBAD pads identifiers to fixed columns (`NGC  7380`); this collapses the padding. */
internal fun tidyIdentifier(id: String): String = id.trim().replace(Regex("""\s+"""), " ")
