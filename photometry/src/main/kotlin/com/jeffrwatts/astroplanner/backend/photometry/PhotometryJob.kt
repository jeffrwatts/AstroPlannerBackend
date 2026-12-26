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
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.seconds

/** Paths, relative to the `photometry/` module. */
object PhotometryPaths {
    val targets = File("data/targets.csv")
    val cache = File("cache")
    val out = File("out")
    val file = File(out, "targets.json")
    val report = File(out, "report.md")
    /** The VizieR extract the variable list is built from: only the rows kept (ADR 0008). */
    val variableCache = File("cache/vsx-list/variables.tsv")
    val variables = File(out, "variables.json")
    val variablesReport = File(out, "variables-report.md")
    /** The catalog's ids, which photometry ids must not repeat. */
    val catalog = File("../catalog/out/catalog.json")
}

val CREDITS = listOf(
    Credit("AAVSO Variable Star Plotter (VSP): comparison stars and chart ids", "https://apps.aavso.org/vsp/"),
    Credit("AAVSO International Variable Star Index (VSX), Watson et al. (2006), through VizieR (B/vsx)", "https://www.aavso.org/vsx/"),
    Credit("Landolt (1992, 2009), UBVRI photometric standard stars, as served by AAVSO VSP", "https://www.aavso.org/aavso-standard-fields"),
    Credit("VizieR catalogue service, CDS, Strasbourg", "https://vizier.cds.unistra.fr"),
)

/** The variable list's sources: VSX through VizieR. */
val VARIABLE_CREDITS = CREDITS.filter { "VSX" in it.source || "VizieR" in it.source }

/** AAVSO rate-limits quick requests; the job waits this long between them. */
val AAVSO_SPACING = 20.seconds

private val json = Json { prettyPrint = true; encodeDefaults = false; explicitNulls = false }

/**
 * `fetch` fetches what `cache/` lacks: each variable's VSX row and each target's VSP chart.
 * `refresh <id>` drops one target's cached files and fetches them again.
 * `fetch-variables` asks VizieR for VSX once and keeps the variable list's rows in `cache/vsx-list/`.
 * `build` rebuilds `out/` (targets, the variable list and their reports) from `data/` and `cache/`, offline.
 */
fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        "build" -> {
            val (file, report) = buildPhotometry()
            PhotometryPaths.out.mkdirs()
            PhotometryPaths.file.writeText(json.encodeToString(PhotometryFile.serializer(), file) + "\n")
            PhotometryPaths.report.writeText(report)
            println("Wrote ${file.objects.size} targets to ${PhotometryPaths.file.path}; see ${PhotometryPaths.report.path}")
            val (variables, variablesReport) = buildVariables()
            PhotometryPaths.variables.writeText(json.encodeToString(VariableFile.serializer(), variables) + "\n")
            PhotometryPaths.variablesReport.writeText(variablesReport)
            println("Wrote ${variables.variables.size} variables to ${PhotometryPaths.variables.path}; see ${PhotometryPaths.variablesReport.path}")
        }
        "fetch-variables" -> runBlocking { fetchVariables() }
        "fetch" -> runBlocking { fetch(TargetInput.read(PhotometryPaths.targets)) }
        "refresh" -> {
            val id = args.getOrNull(1) ?: usage()
            val target = TargetInput.read(PhotometryPaths.targets).singleOrNull { it.id == id } ?: error("No target '$id' in targets.csv")
            val cache = PhotometryCache(PhotometryPaths.cache)
            cache.vsxFile(id).delete()
            cache.vspFile(id).delete()
            runBlocking { fetch(listOf(target)) }
        }
        else -> usage()
    }
}

private fun usage(): Nothing {
    System.err.println("usage: build | fetch | refresh <id> | fetch-variables")
    exitProcess(2)
}

fun buildPhotometry(): Pair<PhotometryFile, String> =
    PhotometryBuilder(PhotometryCache(PhotometryPaths.cache), catalogIds()).build(TargetInput.read(PhotometryPaths.targets), CREDITS)

fun buildVariables(): Pair<VariableFile, String> = VariableList.build(PhotometryPaths.variableCache, VARIABLE_CREDITS)

private fun catalogIds(): Set<String> =
    Json.parseToJsonElement(PhotometryPaths.catalog.readText()).jsonObject.getValue("objects").jsonArray
        .map { it.jsonObject.getValue("id").jsonPrimitive.content }.toSet()

/** A request the cache lacks. */
sealed interface Fetch {
    val target: TargetInput

    data class Vsx(override val target: TargetInput) : Fetch
    data class Vsp(override val target: TargetInput) : Fetch
}

/** What `fetch` would request: only files the cache doesn't have, so a rerun asks AAVSO nothing. */
fun plannedFetches(targets: List<TargetInput>, cache: PhotometryCache): List<Fetch> = targets.flatMap { t ->
    listOfNotNull(
        Fetch.Vsx(t).takeIf { t.kind == TargetKind.VARIABLE && !cache.vsxFile(t.id).exists() },
        Fetch.Vsp(t).takeIf { !cache.vspFile(t.id).exists() },
    )
}

private val VIZIER_MIRRORS = listOf("https://vizier.cfa.harvard.edu", "https://vizier.idia.ac.za", "https://vizier.cds.unistra.fr")

private suspend fun fetch(targets: List<TargetInput>) {
    val cache = PhotometryCache(PhotometryPaths.cache)
    val planned = plannedFetches(targets, cache)
    if (planned.isEmpty()) {
        println("The cache has everything; nothing fetched.")
        return
    }
    val client = HttpClient(CIO) {
        install(HttpTimeout) { requestTimeoutMillis = 120_000 }
        defaultRequest { header(HttpHeaders.UserAgent, USER_AGENT) }
    }
    var failed = false
    var askedAavso = false
    for (fetch in planned) {
        val id = fetch.target.id
        when (fetch) {
            is Fetch.Vsx -> {
                val body = VIZIER_MIRRORS.firstNotNullOfOrNull { mirror ->
                    runCatching { client.get(VsxRow.query(mirror, fetch.target.vsxName!!)).takeIf { it.status.isSuccess() }?.bodyAsText() }.getOrNull()
                        ?.takeIf { runCatching { VsxRow.parse(it, mirror) }.isSuccess }
                }
                if (body == null) {
                    System.err.println("$id: no VizieR mirror returned one VSX row for '${fetch.target.vsxName}'")
                    failed = true
                } else {
                    cache.vsxFile(id).apply { parentFile.mkdirs() }.writeText(body)
                    println("$id: VSX row cached")
                }
            }
            is Fetch.Vsp -> {
                if (askedAavso) delay(AAVSO_SPACING)
                askedAavso = true
                val response = runCatching { client.get(VspChart.url(fetch.target)) }.getOrNull()
                val body = response?.takeIf { it.status.isSuccess() }?.bodyAsText()?.takeIf { runCatching { VspChart.parse(it) }.isSuccess }
                if (body == null) {
                    System.err.println("$id: VSP answered ${response?.status ?: "nothing"}; nothing cached")
                    failed = true
                } else {
                    cache.vspFile(id).apply { parentFile.mkdirs() }.writeText(body)
                    println("$id: VSP chart ${VspChart.parse(body).chartid} cached")
                }
            }
        }
    }
    client.close()
    if (failed) exitProcess(1)
}

/** One VizieR query for the whole VSX candidate set; the rows kept are cached. VizieR, not AAVSO, so no spacing is needed. */
private suspend fun fetchVariables() {
    val client = HttpClient(CIO) {
        install(HttpTimeout) { requestTimeoutMillis = 600_000 }
        defaultRequest { header(HttpHeaders.UserAgent, USER_AGENT) }
    }
    val answer = VIZIER_MIRRORS.firstNotNullOfOrNull { mirror ->
        runCatching { client.get(VariableList.query(mirror)).takeIf { it.status.isSuccess() }?.bodyAsText() }.getOrNull()
            ?.takeIf { runCatching { VariableList.vsxVersionOf(it); VariableList.parseRows(it, mirror) }.isSuccess }
    }
    client.close()
    if (answer == null) {
        System.err.println("No VizieR mirror answered the VSX query")
        exitProcess(1)
    }
    val rows = VariableList.parseRows(answer, "VizieR")
    val passing = rows.filter(VariableList::passes).groupingBy { VariableList.groupOf(it.type)!! }.eachCount()
    val kept = VariableList.select(rows)
    PhotometryPaths.variableCache.apply { parentFile.mkdirs() }.writeText(VariableList.cacheText(answer, kept, passing))
    println("VSX ${VariableList.vsxVersionOf(answer)}: ${rows.size} rows, ${passing.values.sum()} passing, ${kept.size} kept in ${PhotometryPaths.variableCache.path}")
}
