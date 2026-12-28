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
    /** The standard fields of the index (specs/photometry-index-v1.md). */
    val fields = File("data/fields.csv")
    val cache = File("cache")
    val out = File("out")
    /** The VizieR extract the variable list is built from: only the rows kept (ADR 0008). */
    val variableCache = File("cache/vsx-list/variables.tsv")
    val variablesReport = File(out, "variables-report.md")
    val fieldsReport = File(out, "fields-report.md")
    val index = File(out, "index.json")
    /** One file per standard field, published at `photometry/v1/fields/<id>.json`. */
    val fieldFiles = File(out, "fields")
    /** The standard fields in the catalog's shape, for the Sky images workflow. */
    val fieldList = File(out, "fields.json")
    /** The daily campaigns file and its report (ADR 0010): published by a workflow, not committed. */
    val campaignsOut = File("build/campaigns")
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

/** A standard field's sources: its chart and Landolt's standards. */
val FIELD_CREDITS = CREDITS.filter { "VSP" in it.source || "Landolt" in it.source }

/** The index's sources: the variable list's and the fields'. */
val INDEX_CREDITS = CREDITS

/** AAVSO rate-limits quick requests; the job waits this long between them. */
val AAVSO_SPACING = 20.seconds

private val json = Json { prettyPrint = true; encodeDefaults = false; explicitNulls = false }

/**
 * `fetch` fetches the VSP chart of each standard field `cache/` lacks.
 * `refresh <id>` drops one field's chart and fetches it again.
 * `fetch-variables` asks VizieR for VSX once and keeps the variable list's rows in `cache/vsx-list/`.
 * `build` rebuilds `out/` (the index, field files, the Sky images list and reports) from `data/` and `cache/`, offline.
 * `campaigns [previous.json]` writes AAVSO's current photometry campaigns, every target resolved, to `build/campaigns/`.
 */
fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        "build" -> {
            PhotometryPaths.out.mkdirs()
            val (variables, variablesReport) = buildVariables()
            PhotometryPaths.variablesReport.writeText(variablesReport)
            val (index, fieldFiles, fieldsReport) = buildIndex(variables)
            PhotometryPaths.index.writeText(index.toText())
            PhotometryPaths.fieldsReport.writeText(fieldsReport)
            PhotometryPaths.fieldFiles.deleteRecursively()
            PhotometryPaths.fieldFiles.mkdirs()
            fieldFiles.forEach { f -> File(PhotometryPaths.fieldFiles, "${f.star.id}.json").writeText(json.encodeToString(TargetFile.serializer(), f) + "\n") }
            PhotometryPaths.fieldList.writeText(index.fieldList())
            println("Wrote ${index.targets.size} index entries to ${PhotometryPaths.index.path} and ${fieldFiles.size} field files to ${PhotometryPaths.fieldFiles.path}")
        }
        "fetch-variables" -> runBlocking { fetchVariables() }
        "campaigns" -> {
            val index = Json { ignoreUnknownKeys = true }.decodeFromString(IndexFile.serializer(), PhotometryPaths.index.readText())
            val previous = args.getOrNull(1)?.let(::File)?.takeIf { it.exists() }?.let { runCatching { Campaigns.parse(it.readText()) }.getOrNull() }
            runBlocking { fetchCampaigns(index, previous, PhotometryPaths.campaignsOut) }
        }
        "fetch" -> runBlocking { fetch(fieldInputs()) }
        "refresh" -> {
            val id = args.getOrNull(1) ?: usage()
            val field = fieldInputs().firstOrNull { it.id == id } ?: error("No field '$id' in fields.csv")
            val cache = PhotometryCache(PhotometryPaths.cache)
            cache.vspFile(id).delete()
            cache.fetchedFile(id).delete()
            runBlocking { fetch(listOf(field)) }
        }
        else -> usage()
    }
}

private fun usage(): Nothing {
    System.err.println("usage: build | fetch | refresh <id> | fetch-variables | campaigns [previous.json]")
    exitProcess(2)
}

fun buildVariables(): Pair<VariableFile, String> = VariableList.build(PhotometryPaths.variableCache, VARIABLE_CREDITS)

fun fieldInputs(): List<FieldInput> = FieldInput.read(PhotometryPaths.fields)

/** The index, one file per standard field and the fields' report, from the variable list and the cached field charts. */
fun buildIndex(variables: VariableFile): Triple<IndexFile, List<TargetFile>, String> {
    val cache = PhotometryCache(PhotometryPaths.cache)
    val (fields, report) = FieldBuilder(cache, catalogIds()).build(fieldInputs())
    val files = fields.map { TargetFile(fetchedAt = cache.fetchedAt(it.id), credits = FIELD_CREDITS, star = it) }
    return Triple(PhotometryIndex.build(variables, fields, INDEX_CREDITS), files, report)
}

private fun catalogIds(): Set<String> =
    Json.parseToJsonElement(PhotometryPaths.catalog.readText()).jsonObject.getValue("objects").jsonArray
        .map { it.jsonObject.getValue("id").jsonPrimitive.content }.toSet()

/** The fields whose chart the cache lacks: a rerun asks AAVSO nothing. */
fun plannedFetches(fields: List<FieldInput>, cache: PhotometryCache): List<FieldInput> = fields.filter { !cache.vspFile(it.id).exists() }

private val VIZIER_MIRRORS = listOf("https://vizier.cfa.harvard.edu", "https://vizier.idia.ac.za", "https://vizier.cds.unistra.fr")

private suspend fun fetch(fields: List<FieldInput>) {
    val cache = PhotometryCache(PhotometryPaths.cache)
    val planned = plannedFetches(fields, cache)
    if (planned.isEmpty()) {
        println("The cache has every chart; nothing fetched.")
        return
    }
    val client = HttpClient(CIO) {
        install(HttpTimeout) { requestTimeoutMillis = 120_000 }
        defaultRequest { header(HttpHeaders.UserAgent, USER_AGENT) }
    }
    var failed = false
    planned.forEachIndexed { i, field ->
        if (i > 0) delay(AAVSO_SPACING)
        val response = runCatching { client.get(VspChart.url(field)) }.getOrNull()
        val body = response?.takeIf { it.status.isSuccess() }?.bodyAsText()?.takeIf { runCatching { VspChart.parse(it) }.isSuccess }
        if (body == null) {
            System.err.println("${field.id}: VSP answered ${response?.status ?: "nothing"}; nothing cached")
            failed = true
        } else {
            cache.vspFile(field.id).apply { parentFile.mkdirs() }.writeText(body)
            cache.fetchedFile(field.id).writeText(java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString() + "\n")
            println("${field.id}: VSP chart ${VspChart.parse(body).chartid} cached")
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
