package com.jeffrwatts.astroplanner.backend.catalog

import com.jeffrwatts.astroplanner.backend.resolver.OpenNgcData
import com.jeffrwatts.astroplanner.backend.resolver.USER_AGENT
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.system.exitProcess

/** AstroPlannerData's published feed of hand-curated objects: the Picks. */
const val PICKS_URL = "https://jeffrwatts.github.io/AstroPlannerData/mobile/dso.json"

/** Paths, relative to the `catalog/` module. */
object CatalogPaths {
    val data = File("data")
    val cache = File("cache")
    val vizier = File(cache, "vizier")
    val picks = File(cache, "picks-dso.json")
    val out = File("out")
    val catalog = File(out, "catalog.json")
    val report = File(out, "report.md")
}

val CREDITS = listOf(
    Credit("OpenNGC, by Mattia Verga", "https://github.com/mattiaverga/OpenNGC", "CC BY-SA 4.0"),
    Credit("VizieR catalogue service, CDS, Strasbourg", "https://vizier.cds.unistra.fr"),
    Credit("Sharpless (1959), Catalogue of HII Regions (VII/20)", "https://cdsarc.cds.unistra.fr/viz-bin/cat/VII/20"),
    Credit("Barnard (1927), Catalogue of Dark Objects (VII/220A)", "https://cdsarc.cds.unistra.fr/viz-bin/cat/VII/220A"),
    Credit("Lynds (1962), Catalogue of Dark Nebulae (VII/7A)", "https://cdsarc.cds.unistra.fr/viz-bin/cat/VII/7A"),
    Credit("van den Bergh (1966), Catalogue of Reflection Nebulae (VII/21)", "https://cdsarc.cds.unistra.fr/viz-bin/cat/VII/21"),
    Credit("Abell, Corwin and Olowin (1989), Rich Clusters of Galaxies (VII/110A)", "https://cdsarc.cds.unistra.fr/viz-bin/cat/VII/110A"),
    Credit("Acker et al. (1992), Strasbourg-ESO Catalogue of Galactic Planetary Nebulae (V/84)", "https://cdsarc.cds.unistra.fr/viz-bin/cat/V/84"),
    Credit("Arp (1966), Atlas of Peculiar Galaxies (VII/192)", "https://cdsarc.cds.unistra.fr/viz-bin/cat/VII/192"),
)

private val json = Json { prettyPrint = true; encodeDefaults = false; explicitNulls = false }

/**
 * `build` rebuilds `out/catalog.json` and `out/report.md` from `data/` and `cache/`, offline.
 * `fetch` refreshes `cache/`: the VizieR tables and the Picks feed.
 */
fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        "build" -> {
            val (catalog, report) = buildCatalog()
            CatalogPaths.out.mkdirs()
            CatalogPaths.catalog.writeText(json.encodeToString(CatalogFile.serializer(), catalog) + "\n")
            CatalogPaths.report.writeText(report)
            println("Wrote ${catalog.objects.size} objects to ${CatalogPaths.catalog.path}; see ${CatalogPaths.report.path}")
        }
        "fetch" -> runBlocking { fetch() }
        else -> {
            System.err.println("usage: build | fetch")
            exitProcess(2)
        }
    }
}

/** The catalog and its report, from the committed inputs and caches only. */
fun buildCatalog(): Pair<CatalogFile, String> {
    val builder = CatalogBuilder(OpenNgcData.bundled(), VizierTables(CatalogPaths.vizier))
    builder.addPicks(Inputs.picks(CatalogPaths.picks), Inputs.splits(File(CatalogPaths.data, "picks-split.csv")))
    builder.addList(Inputs.numbered(File(CatalogPaths.data, "messier.csv"), "messier", "M"))
    builder.addList(Inputs.numbered(File(CatalogPaths.data, "caldwell.csv"), "caldwell", "C"))
    builder.addList(Inputs.selections(File(CatalogPaths.data, "selections.csv")))
    return builder.build(CREDITS)
}

private suspend fun fetch() {
    val client = HttpClient(CIO) {
        install(HttpTimeout) { requestTimeoutMillis = 120_000 }
        defaultRequest { header(HttpHeaders.UserAgent, USER_AGENT) }
    }
    CatalogPaths.vizier.mkdirs()
    var failed = false
    for (table in VizierTables.Table.entries) {
        val body = VizierTables.MIRRORS.firstNotNullOfOrNull { mirror ->
            runCatching { client.get(table.url(mirror)).takeIf { it.status.isSuccess() }?.bodyAsText() }.getOrNull()
                ?.takeIf { it.contains("_RAJ2000") }
                ?.also { println("${table.file}: from $mirror") }
        }
        if (body == null) {
            System.err.println("${table.file}: no mirror answered; the cached copy is kept")
            failed = true
        } else {
            File(CatalogPaths.vizier, table.file).writeText(body)
        }
    }
    val picks = runCatching { client.get(PICKS_URL).bodyAsText() }.getOrNull()
    if (picks != null && picks.trimStart().startsWith("[")) {
        CatalogPaths.picks.writeText(picks)
        println("picks-dso.json: from $PICKS_URL")
    } else {
        System.err.println("picks-dso.json: not fetched; the cached copy is kept")
        failed = true
    }
    client.close()
    if (failed) exitProcess(1)
}
