package com.jeffrwatts.astroplanner.backend.resolver

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * SIMBAD, asked directly with its script interface, on whichever of [mirrors] answers. SIMBAD
 * normalises names the way Sesame did (`sh2-142`, `Wizard Nebula`, `Arp 273`).
 *
 * - Each mirror gets [perMirrorTimeout], so a hung one costs seconds, not the chain's whole budget.
 * - The mirror that answered last is asked first next time: when the primary is down, every
 *   lookup doesn't pay for trying it again.
 * - "Not found" from one mirror is final, since they hold the same data.
 *
 * The name goes into a one-line script; [ObjectName] admits no line breaks, so a name can't add
 * commands of its own.
 */
class SimbadResolver(
    private val client: HttpClient,
    private val mirrors: List<String> = DEFAULT_MIRRORS,
    private val perMirrorTimeout: Duration = 2_500.milliseconds,
) : NameResolver {
    override val name = "simbad"

    private val preferred = AtomicInteger(0)

    override suspend fun resolve(name: ObjectName): ResolveOutcome {
        val first = preferred.get()
        val problems = mutableListOf<String>()
        for (i in mirrors.indices) {
            val index = (first + i) % mirrors.size
            val mirror = mirrors[index]
            when (val outcome = ask(mirror, name)) {
                is ResolveOutcome.Unavailable -> problems += "${hostOf(mirror)}: ${outcome.reason}"
                else -> {
                    preferred.set(index)
                    return outcome
                }
            }
        }
        return ResolveOutcome.Unavailable(problems.joinToString("; "))
    }

    private suspend fun ask(mirror: String, name: ObjectName): ResolveOutcome = try {
        val response = client.submitForm(
            url = "$mirror/simbad/sim-script",
            formParameters = parameters { append("script", script(name)) },
        ) { timeout { requestTimeoutMillis = perMirrorTimeout.inWholeMilliseconds } }
        if (!response.status.isSuccess()) ResolveOutcome.Unavailable("HTTP ${response.status.value}") else parse(response.bodyAsText())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ResolveOutcome.Unavailable(e.message ?: e::class.simpleName.orEmpty())
    }

    internal fun parse(reply: String): ResolveOutcome {
        if (reply.contains("::error::")) {
            val detail = reply.lowercase()
            return if ("not found" in detail || "incorrect format" in detail) {
                ResolveOutcome.NotFound
            } else {
                ResolveOutcome.Unavailable("SIMBAD error: ${reply.substringAfter("::error::").trim(':', ' ', '\n').take(80)}")
            }
        }
        val fields = reply.lineSequence().map { it.trim() }.firstOrNull { it.count { c -> c == '|' } >= 4 }?.split('|')
            ?: return ResolveOutcome.Unavailable("not a SIMBAD reply")
        val ra = fields[1].toDoubleOrNull()
        val dec = fields[2].toDoubleOrNull()
        if (ra == null || dec == null) return ResolveOutcome.Unavailable("reply without a position")

        // SIMBAD marks common names with "NAME " (`NAME Wizard Nebula`); the prefix is not part of the name.
        val mainId = tidyIdentifier(fields[0]).removePrefix("NAME ")
        val otype = fields[3].trim().takeIf { it.isNotEmpty() }
        val (type, subType) = otype?.let(TypeMapping::fromSimbad) ?: (ObjectType.OTHER to "Unknown")
        val names = readableOrder(fields[4].split('~').map(::tidyIdentifier).filter { it.isNotEmpty() })
            .map { it.removePrefix("NAME ") }
            .filter { it != mainId }
            .distinct()
        return ResolveOutcome.Found(ResolvedObject(mainId, names, ra, dec, type, subType, otype, this.name))
    }

    /**
     * SIMBAD lists identifiers in no useful order, and objects often have dozens (survey IDs
     * such as `2MASX J…`, `Gaia DR3 …`). People recognise common names first, then the visual
     * catalogs observers use; everything else keeps SIMBAD's order after them.
     */
    private fun readableOrder(ids: List<String>): List<String> =
        ids.sortedBy { id -> READABLE_PREFIXES.indexOfFirst { id.startsWith(it) }.let { if (it < 0) READABLE_PREFIXES.size else it } }

    private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/')

    companion object {
        /**
         * CDS in Strasbourg (the primary), then the mirrors at IDIA (Cape Town) and the Harvard-
         * Smithsonian Center for Astrophysics. CDS has been degraded since a security incident in
         * November 2026, and the CfA copy stops at 2026-10-14, so the order matters only when CDS
         * is up; otherwise the last mirror that answered goes first.
         */
        val DEFAULT_MIRRORS = listOf(
            "https://simbad.cds.unistra.fr",
            "https://simbad.idia.ac.za",
            "https://simbad.harvard.edu",
        )

        /** Identifier prefixes in the order people recognise them; `sortedBy` is stable. */
        private val READABLE_PREFIXES = listOf(
            "NAME ", "M ", "NGC ", "IC ", "SH 2-", "Sh 2-", "APG ", "Arp ", "Abell ", "ACO ", "Barnard ", "B ", "LDN ", "LBN ",
            "vdB ", "Cr ", "Mel ", "Ced ", "UGC ", "PGC ", "MCG",
        )

        // Main identifier | ICRS J2000 position in degrees | object type (3-letter code) | all identifiers, ~-separated.
        private const val FORMAT = "%MAIN_ID|%COO(d;A|D;ICRS;J2000)|%OTYPE(3)|%IDLIST[%*~]"

        internal fun script(name: ObjectName) = "output console=off script=off\nformat object \"$FORMAT\"\nquery id ${name.text}"
    }
}
