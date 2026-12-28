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

/** Paths, relative to the `catalog/` module. */
object CatalogPaths {
    val data = File("data")
    val cache = File("cache")
    val vizier = File(cache, "vizier")
    val out = File("out")
    val catalog = File(out, "catalog.json")
    val report = File(out, "report.md")
    val sample = File(out, "sample.json")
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
    Credit("Lynds (1965), Catalogue of Bright Nebulae (VII/9)", "https://cdsarc.cds.unistra.fr/viz-bin/cat/VII/9"),
    Credit("van der Hucht (2001), 7th Catalogue of Galactic Wolf-Rayet Stars (III/215)", "https://cdsarc.cds.unistra.fr/viz-bin/cat/III/215"),
)

private val json = Json { prettyPrint = true; encodeDefaults = false; explicitNulls = false }

/**
 * `build` rebuilds `out/catalog.json` and `out/report.md` from `data/` and `cache/`, offline.
 * `fetch` refreshes `cache/`: the VizieR tables.
 */
fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        "build" -> {
            val (catalog, report) = buildCatalog()
            CatalogPaths.out.mkdirs()
            CatalogPaths.catalog.writeText(json.encodeToString(CatalogFile.serializer(), catalog) + "\n")
            CatalogPaths.report.writeText(report)
            CatalogPaths.sample.writeText(json.encodeToString(CatalogFile.serializer(), sampleOf(catalog)) + "\n")
            println("Wrote ${catalog.objects.size} objects to ${CatalogPaths.catalog.path}; see ${CatalogPaths.report.path}")
        }
        "fetch" -> runBlocking { fetch() }
        else -> {
            System.err.println("usage: build | fetch")
            exitProcess(2)
        }
    }
}

/** The objects listed in `data/sample.csv`, in that order, for trying the sky-image job. */
fun sampleOf(catalog: CatalogFile): CatalogFile {
    val byId = catalog.objects.associateBy { it.id }
    val ids = File(CatalogPaths.data, "sample.csv").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.substringBefore(';').trim() }
    val missing = ids.filter { it !in byId }
    require(missing.isEmpty()) { "sample.csv names ids not in the catalog: ${missing.joinToString()}" }
    return catalog.copy(objects = ids.map(byId::getValue))
}

/** The catalog and its report, from the committed inputs and caches only. */
fun buildCatalog(): Pair<CatalogFile, String> {
    val builder = CatalogBuilder(OpenNgcData.bundled(), VizierTables(CatalogPaths.vizier))
    builder.addList(Inputs.numbered(File(CatalogPaths.data, "messier.csv"), "messier", "M"))
    builder.addList(Inputs.numbered(File(CatalogPaths.data, "caldwell.csv"), "caldwell", "C"))
    builder.addList(Inputs.selections(File(CatalogPaths.data, "selections.csv")))
    builder.applyNames(Inputs.names(File(CatalogPaths.data, "names.csv")))
    builder.applySizes(Inputs.sizes(File(CatalogPaths.data, "sizes.csv")))
    builder.applyFrames(Inputs.frames(File(CatalogPaths.data, "frames.csv")))
    builder.applyTypes(Inputs.types(File(CatalogPaths.data, "types.csv")))
    builder.addGroups(Inputs.groups(File(CatalogPaths.data, "groups.csv")))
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
    client.close()
    if (failed) exitProcess(1)
}
