package com.jeffrwatts.astroplanner.backend.photometry

import com.jeffrwatts.astroplanner.backend.resolver.USER_AGENT
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.seconds

/**
 * `campaigns [previous.json]`: asks AAVSO for its active campaigns, keeps the current photometry ones,
 * resolves every target and writes `build/campaigns/campaigns.json` and its report. Names resolved in
 * [previous] (yesterday's published file) are reused, so a day asks only about new names.
 *
 * Resolution, first answer wins: the photometry index (same name key as the app's search), VSX through
 * VizieR by exact name, then AAVSO's star search for the name VSX uses (aliases such as survey ids),
 * spaced like every AAVSO call and capped per run; names left over are tried again the next day.
 */
suspend fun fetchCampaigns(index: IndexFile, previous: CampaignsFile?, out: File) {
    val client = HttpClient(CIO) {
        install(HttpTimeout) { requestTimeoutMillis = 60_000 }
        defaultRequest { header(HttpHeaders.UserAgent, USER_AGENT) }
    }
    val today = LocalDate.now(ZoneOffset.UTC)
    val fetchedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()

    val all = fetchAllPages(client) ?: run {
        client.close()
        System.err.println("AAVSO didn't return every page of campaigns; nothing written")
        exitProcess(1)
    }
    val current = all.filter { Campaigns.isCurrentPhotometry(it, today) }

    val byKey = index.targets.filter { it.kind == Kind.VARIABLE }.groupBy { Campaigns.key(it.name) }
        .filterValues { it.size == 1 }.mapValues { it.value.single() }
    val known = previous?.campaigns.orEmpty().flatMap { it.targets }.filter { it.resolved }.associateBy { it.name }
    var aavsoLookups = 0

    val campaigns = current.map { c ->
        val targets = c.target.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { name ->
            byKey[Campaigns.key(name)]?.let { return@map Campaigns.targetFromIndex(name, it) }
            known[name]?.let { return@map it.copy(inIndex = null) }
            vsxByName(client, name)?.let { return@map Campaigns.targetFromVsx(name, it) }
            if (aavsoLookups < MAX_AAVSO_LOOKUPS) {
                if (aavsoLookups++ > 0) delay(AAVSO_SPACING)
                val alias = aavsoName(client, name)
                if (alias != null && alias != name) {
                    byKey[Campaigns.key(alias)]?.let { return@map Campaigns.targetFromIndex(name, it) }
                    vsxByName(client, alias)?.let { return@map Campaigns.targetFromVsx(name, it) }
                }
            }
            CampaignTarget(name = name)
        }
        Campaigns.campaignOf(c, targets)
    }
    client.close()

    val file = CampaignsFile(fetchedAt = fetchedAt, credits = Campaigns.CREDITS, campaigns = Campaigns.ordered(campaigns))
    out.mkdirs()
    File(out, "campaigns.json").writeText(Campaigns.toText(file))
    val report = Campaigns.report(file)
    File(out, "campaigns-report.md").writeText(report)
    print(report)
}

/** AAVSO's star search answers once per few seconds per address; more than this a day waits for tomorrow. */
private const val MAX_AAVSO_LOOKUPS = 15

/** Every page, spaced; a page refused three times leaves the whole answer out rather than publish part of it. */
private suspend fun fetchAllPages(client: HttpClient): List<AavsoCampaign>? {
    val campaigns = mutableListOf<AavsoCampaign>()
    var url: String? = Campaigns.URL
    var first = true
    while (url != null) {
        if (!first) delay(AAVSO_SPACING)
        first = false
        val page = (1..3).firstNotNullOfOrNull { attempt ->
            if (attempt > 1) delay(60.seconds)
            runCatching { client.get(url!!) }.getOrNull()?.takeIf { it.status.isSuccess() }?.bodyAsText()
                ?.let { runCatching { Campaigns.parsePage(it) }.getOrNull() }
        } ?: return null
        campaigns += page.results
        url = page.next
    }
    return campaigns
}

private val VIZIER_MIRRORS = listOf("https://vizier.cfa.harvard.edu", "https://vizier.idia.ac.za", "https://vizier.cds.unistra.fr")

/** VSX's row for [name] by exact name (as written, then zero-padded), from the first VizieR mirror that answers. */
private suspend fun vsxByName(client: HttpClient, name: String): VsxRow? {
    for (spelling in Campaigns.vsxSpellings(name)) {
        for (mirror in VIZIER_MIRRORS) {
            val url = "$mirror/viz-bin/asu-tsv?-source=B/vsx/vsx&-out=${VsxRow.COLUMNS}&Name=${spelling.encodeURLParameter()}"
            val text = runCatching { client.get(url) }.getOrNull()?.takeIf { it.status.isSuccess() }?.bodyAsText() ?: continue
            val rows = runCatching { VariableList.parseRows(text, mirror) }.getOrNull() ?: continue
            if (rows.size == 1) return rows.single()
            break // this mirror answered: no row, or more than one, for this spelling
        }
    }
    return null
}

/** The name AAVSO's star search gives [name] (VSX's own, for aliases), or null. */
private suspend fun aavsoName(client: HttpClient, name: String): String? {
    val url = "https://api.aavso.org/v2/api/stars/search/?name=${name.encodeURLParameter()}"
    val text = runCatching { client.get(url) }.getOrNull()?.takeIf { it.status.isSuccess() }?.bodyAsText() ?: return null
    return runCatching { Json.parseToJsonElement(text).jsonObject["name"]?.jsonPrimitive?.content }.getOrNull()
}
